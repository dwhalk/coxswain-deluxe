# Collector: API contract

A small Cloud Run service that takes batches from the app and streams them into the raw
BigQuery tables (`coxswain_raw.events`, `workouts`, `strokes`). Deploy it with
[`../setup.sh`](../setup.sh). It runs as its own service account, so no Google credentials
are ever in the app.

## Endpoints

### `POST /v1/batch`

Headers:

| Header | Value |
|---|---|
| `Authorization` | `Bearer <ingest token>` (the token from `setup.sh`, 64 hex characters) |
| `Content-Type` | `application/json` |

Body: one JSON object with up to three arrays. Any of them may be missing, `null` or empty.

```json
{
  "events":   [ {row}, ... ],
  "workouts": [ {row}, ... ],
  "strokes":  [ {row}, ... ]
}
```

Each row has exactly the shape of one line in [`../samples/`](../samples): keys are the
column names of [`../bigquery/001_raw_tables.sql`](../bigquery/001_raw_tables.sql).

Row rules:

1. **No unknown keys**, in the body or in a row.
2. **Required** (`NOT NULL` in the DDL) columns must be present and not `null`:
   - events: `event_id`, `event_name`, `event_ts`, `anonymous_id`, `session_id`
   - workouts: `workout_id`, `anonymous_id`, `session_id`, `start_ts`
   - strokes: `workout_id`, `stroke_number`, `stroke_ts`, `anonymous_id`, `session_id`
3. Other columns may be left out or sent as `null`.
4. **Types:** `STRING` → string; `INT64` → integer (not `true`/`false`, not `"117"`);
   `FLOAT64` → number, finite; `BOOL` → `true`/`false`; `TIMESTAMP` → ISO 8601 string
   **with a time zone**, e.g. `"2026-12-10T18:00:00.000Z"`; `force_curve` → array of numbers
   (no `null` inside).
5. `event_name` must be one of the 29 events in [`../tracking-plan.yaml`](../tracking-plan.yaml).
6. `properties` must be a JSON object (or left out / `null`).
7. `received_ts` is set by the server; any value the app sends is overwritten.

Limits:

| Limit | Value | Status |
|---|---|---|
| Body size | 5 MB (5,242,880 bytes), uncompressed | 413 |
| Rows per table per batch | 5,000 | 413 |

A 30-minute row is about 700 strokes and 0.5 MB, so one workout fits in one batch. Send
longer queues in several batches.

Responses and what the app should do:

| Status | Body | Meaning | App does |
|---|---|---|---|
| 200 | `{"accepted": {"events": n, "workouts": n, "strokes": n}}` | All rows written | Delete the sent rows from the queue |
| 400 | `{"error": ..., "rows": [{"table", "index", "errors": [...]}], "invalid_rows": n}` | Bad JSON or invalid rows. **Nothing** from this batch was written | Log the errors and drop the batch (a resend fails the same way). Better: drop only the rows listed in `rows` and resend the rest |
| 401 | `{"error": "bad or missing token"}` | Token wrong or missing | Stop uploading, keep the queue, show "check the token" in Settings |
| 413 | `{"error": ...}` | Body or row count over the limit | Split the batch in half and resend |
| 502 | `{"error": ..., "table": ..., "details": ...}` | BigQuery failed | Retry with backoff |
| 503 | `{"error": "collector not configured"}` | `INGEST_TOKEN` not set on the server | Retry with backoff |
| other 5xx, timeout, no network | | | Retry with backoff |

Retry with backoff: 30 s, 1 min, 2 min ... up to 1 hour, plus random jitter, and always on the
next app start or workout end. Retries are safe: BigQuery drops duplicates for about a minute
using these insert IDs, and dbt drops the rest:

| Table | Insert ID |
|---|---|
| events | `event_id` |
| workouts | `workout_id` |
| strokes | `workout_id:stroke_number` |

`index` in a 400 is the row's position in its array (from 0). Up to 100 row errors are
returned; `invalid_rows` is the total.

All or nothing applies to **validation**. The three tables are written one after the other
(events, workouts, strokes), so on a 502 some tables may already be written. Resending the
whole batch is still correct because of the insert IDs.

### `GET /healthz`

No auth. Returns `200` and `ok`.

## Example

```bash
URL=https://coxswain-collector-xxxxx-uc.a.run.app   # printed by setup.sh
TOKEN=...                                           # printed by setup.sh

curl -sS -X POST "$URL/v1/batch" \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"events": [{
        "event_id": "0b6f3c1e-6f0e-4a57-9a35-0b1d5c7c2f11",
        "event_name": "Rower Connected",
        "event_ts": "2026-12-10T18:00:05.000Z",
        "anonymous_id": "6513270e-269e-0d37-f2a7-4de452e6b438",
        "session_id": "d23f0824-128b-2f33-0c5c-7fd0a6a3a450",
        "workout_id": null,
        "properties": {"connection": "usb", "device": "WaterRower S4", "seconds_to_connect": 1.4},
        "schema_version": 1,
        "app_version": "9.26", "app_build": 117,
        "os_version": "Android 16", "device_model": "Pixel 9"
      }]}'
# {"accepted":{"events":1,"strokes":0,"workouts":0}}
```

## Server configuration

| Env var | Default | |
|---|---|---|
| `INGEST_TOKEN` | none | Shared token. From Secret Manager (`coxswain-ingest-token`). If unset, every batch gets 503 |
| `DATASET` | `coxswain_raw` | BigQuery dataset |
| `PORT` | `8080` | Set by Cloud Run |

The project comes from the service account's default credentials. The service account needs
only `roles/bigquery.dataEditor` on the dataset: streaming inserts run no BigQuery jobs, so
`roles/bigquery.jobUser` is not needed.

Logs are JSON lines on stdout (Cloud Logging reads `severity` and `message`). They hold status,
row counts and error messages, never the token or row contents.

## Build and deploy

`gcloud run deploy --source warehouse/collector` uploads this folder (minus `.gcloudignore`),
and Cloud Build builds the `Dockerfile` (Python 3.12, gunicorn). `../setup.sh` does this for you.

## Tests

```bash
cd warehouse/collector
python3 -m venv .venv && . .venv/bin/activate
pip install -r requirements-dev.txt
python -m pytest tests -q
```

The tests use a fake BigQuery client, so they need no network or credentials. `tests/test_contract.py`
checks that `schema.py` matches the DDL and the tracking plan; update `schema.py` when either changes.
