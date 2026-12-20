"""Coxswain Deluxe collector: receives batches from the app and streams them into BigQuery.

POST /v1/batch   Authorization: Bearer <INGEST_TOKEN>
                 {"events": [...], "workouts": [...], "strokes": [...]}
GET  /healthz    "ok"

See README.md for the full API contract.
"""

import datetime
import hmac
import json
import logging
import math
import os
import sys
import time

from flask import Flask, Response, jsonify, request

from schema import EVENT_NAMES, TABLES

MAX_BODY_BYTES = 5 * 1024 * 1024
MAX_ROWS_PER_TABLE = 5000
INSERT_CHUNK_ROWS = 500  # BigQuery recommends at most 500 rows per insertAll request
MAX_ERRORS_RETURNED = 100
INSERT_TIMEOUT_S = 30
INT64_MIN, INT64_MAX = -(2**63), 2**63 - 1


# --- Logging ------------------------------------------------------------------------------

class JsonFormatter(logging.Formatter):
    """One JSON object per line; Cloud Logging reads `severity` and `message`."""

    def format(self, record):
        entry = {
            "severity": record.levelname,
            "message": record.getMessage(),
            "logger": record.name,
        }
        entry.update(getattr(record, "fields", {}))
        if record.exc_info:
            entry["exception"] = self.formatException(record.exc_info)
        return json.dumps(entry, default=str)


class StdoutHandler(logging.StreamHandler):
    """Writes to whatever sys.stdout is at the time (gunicorn and pytest both swap it)."""

    @property
    def stream(self):
        return sys.stdout

    @stream.setter
    def stream(self, _):
        pass


def _logger():
    log = logging.getLogger("collector")
    if not log.handlers:
        handler = StdoutHandler()
        handler.setFormatter(JsonFormatter())
        log.addHandler(handler)
        log.setLevel(logging.INFO)
        log.propagate = False
    return log


log = _logger()


def _log(level, message, **fields):
    # Never pass the token, headers or row contents in here.
    log.log(level, message, extra={"fields": fields})


# --- Validation ---------------------------------------------------------------------------

def _is_number(value):
    return isinstance(value, (int, float)) and not isinstance(value, bool)


def _check_value(bq_type, value):
    """Returns an error message, or None if the value fits the column type."""
    if bq_type == "STRING":
        return None if isinstance(value, str) else "must be a string"
    if bq_type == "INT64":
        if isinstance(value, bool) or not isinstance(value, int):
            return "must be an integer"
        return None if INT64_MIN <= value <= INT64_MAX else "out of INT64 range"
    if bq_type == "FLOAT64":
        if not _is_number(value):
            return "must be a number"
        return None if math.isfinite(value) else "must be finite"
    if bq_type == "BOOL":
        return None if isinstance(value, bool) else "must be true or false"
    if bq_type == "TIMESTAMP":
        if not isinstance(value, str):
            return "must be an ISO 8601 timestamp string"
        try:
            parsed = datetime.datetime.fromisoformat(value)
        except ValueError:
            return "must be an ISO 8601 timestamp, e.g. 2026-12-10T18:00:00.000Z"
        if parsed.tzinfo is None:
            return "must include a time zone, e.g. a trailing Z for UTC"
        return None
    if bq_type == "JSON":
        return None if isinstance(value, dict) else "must be a JSON object"
    if bq_type == "ARRAY<FLOAT64>":
        if not isinstance(value, list):
            return "must be an array of numbers"
        if not all(_is_number(v) and math.isfinite(v) for v in value):
            return "must contain only finite numbers"
        return None
    raise AssertionError(f"unhandled type {bq_type}")


def validate_row(table, row):
    """Returns a list of error messages for one row (empty when valid)."""
    if not isinstance(row, dict):
        return ["row must be a JSON object"]
    columns = TABLES[table]
    errors = [f"unknown column '{name}'" for name in row if name not in columns]
    for name, (bq_type, required) in columns.items():
        if name == "received_ts":
            continue  # set by the server
        value = row.get(name)
        if value is None:
            if required:
                errors.append(f"'{name}' is required")
            continue
        problem = _check_value(bq_type, value)
        if problem:
            errors.append(f"'{name}' {problem}")
    if table == "events" and isinstance(row.get("event_name"), str):
        if row["event_name"] not in EVENT_NAMES:
            errors.append(f"unknown event_name '{row['event_name']}', see tracking-plan.yaml")
    return errors


def prepare_row(table, row, received_ts):
    """Copy of a valid row, ready for insert_rows_json."""
    out = {k: v for k, v in row.items() if v is not None}
    out["received_ts"] = received_ts
    if table == "events" and "properties" in out:
        # The legacy streaming API (tabledata.insertAll, which insert_rows_json calls) takes a
        # JSON column's value as a JSON-encoded string and parses it into the JSON column.
        # A nested object would be read as a STRUCT and rejected for a JSON column.
        out["properties"] = json.dumps(out["properties"], separators=(",", ":"))
    return out


def row_id(table, row):
    """insertId for BigQuery's best-effort dedupe (about a minute); dbt dedupes for real."""
    if table == "events":
        return row["event_id"]
    if table == "workouts":
        return row["workout_id"]
    return f"{row['workout_id']}:{row['stroke_number']}"


# --- App ----------------------------------------------------------------------------------

def _now_ts():
    now = datetime.datetime.now(datetime.timezone.utc)
    return now.isoformat(timespec="microseconds").replace("+00:00", "Z")


def create_app(bq_client=None, token=None, dataset=None, now=_now_ts):
    """bq_client and token default to a real BigQuery client and $INGEST_TOKEN; tests pass fakes."""
    app = Flask(__name__)
    app.config["MAX_CONTENT_LENGTH"] = MAX_BODY_BYTES
    token = os.environ.get("INGEST_TOKEN", "") if token is None else token
    dataset = dataset or os.environ.get("DATASET", "coxswain_raw")
    state = {"client": bq_client}

    def client():
        if state["client"] is None:
            from google.cloud import bigquery  # imported late so tests never need credentials
            state["client"] = bigquery.Client()  # project and credentials from the environment
        return state["client"]

    def error(status, message, **extra):
        body = {"error": message}
        body.update(extra)
        return jsonify(body), status

    @app.get("/healthz")
    def healthz():
        return Response("ok", mimetype="text/plain")

    @app.errorhandler(413)
    def too_large(_):
        _log(logging.WARNING, "batch rejected", status=413, reason="body too large")
        return error(413, f"body larger than {MAX_BODY_BYTES} bytes")

    @app.post("/v1/batch")
    def batch():
        started = time.monotonic()
        if not token:
            _log(logging.ERROR, "batch refused: INGEST_TOKEN is not set", status=503)
            return error(503, "collector not configured")

        header = request.headers.get("Authorization", "")
        scheme, _, given = header.partition(" ")
        if scheme.lower() != "bearer" or not hmac.compare_digest(
                given.strip().encode(), token.encode()):
            _log(logging.WARNING, "batch rejected", status=401, reason="bad or missing token")
            return error(401, "bad or missing token")

        body = request.get_json(force=True, silent=True)  # reading the body enforces 413
        if not isinstance(body, dict):
            _log(logging.WARNING, "batch rejected", status=400, reason="body not a JSON object")
            return error(400, "body must be a JSON object")
        unknown = sorted(set(body) - set(TABLES))
        if unknown:
            return error(400, f"unknown keys {unknown}, expected events, workouts, strokes")

        tables = {}
        for table in TABLES:
            rows = body.get(table) or []
            if not isinstance(rows, list):
                return error(400, f"'{table}' must be an array")
            if len(rows) > MAX_ROWS_PER_TABLE:
                _log(logging.WARNING, "batch rejected", status=413, reason="too many rows",
                     table=table, rows=len(rows))
                return error(413, f"more than {MAX_ROWS_PER_TABLE} {table} rows in one batch")
            tables[table] = rows

        row_errors = []
        for table, rows in tables.items():
            for index, row in enumerate(rows):
                problems = validate_row(table, row)
                if problems:
                    row_errors.append({"table": table, "index": index, "errors": problems})
        if row_errors:
            _log(logging.WARNING, "batch rejected", status=400, reason="invalid rows",
                 invalid_rows=len(row_errors))
            return error(400, "invalid rows, nothing was written",
                         rows=row_errors[:MAX_ERRORS_RETURNED],
                         invalid_rows=len(row_errors))

        received_ts = now()
        accepted = {}
        for table, rows in tables.items():
            accepted[table] = len(rows)
            if not rows:
                continue
            for start in range(0, len(rows), INSERT_CHUNK_ROWS):
                chunk = rows[start:start + INSERT_CHUNK_ROWS]
                try:
                    bq = client()  # inside the try: missing credentials are a 502 too
                    insert_errors = bq.insert_rows_json(
                        f"{bq.project}.{dataset}.{table}",
                        [prepare_row(table, r, received_ts) for r in chunk],
                        row_ids=[row_id(table, r) for r in chunk],
                        timeout=INSERT_TIMEOUT_S,
                    )
                except Exception as exc:  # network, auth, missing table ...
                    _log(logging.ERROR, "bigquery insert failed", status=502, table=table,
                         error=f"{type(exc).__name__}: {exc}"[:2000])
                    return error(502, "bigquery insert failed", table=table,
                                 details=f"{type(exc).__name__}: {exc}"[:2000])
                if insert_errors:
                    for e in insert_errors:
                        e["index"] = e.get("index", 0) + start
                    _log(logging.ERROR, "bigquery rejected rows", status=502, table=table,
                         errors=insert_errors[:10])
                    return error(502, "bigquery rejected rows", table=table,
                                 details=insert_errors[:MAX_ERRORS_RETURNED])

        _log(logging.INFO, "batch accepted", status=200, accepted=accepted,
             ms=round((time.monotonic() - started) * 1000))
        return jsonify({"accepted": accepted})

    return app


app = create_app()
