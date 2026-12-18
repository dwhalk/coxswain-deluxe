import json
import pathlib
import sys

import pytest

COLLECTOR = pathlib.Path(__file__).resolve().parents[1]
WAREHOUSE = COLLECTOR.parent
sys.path.insert(0, str(COLLECTOR))

import main  # noqa: E402

TOKEN = "test-token-0123456789"
FIXED_NOW = "2030-01-01T00:00:00.000000Z"


def load_samples(name):
    path = WAREHOUSE / "samples" / f"{name}.ndjson"
    return [json.loads(line) for line in path.read_text().splitlines() if line.strip()]


class FakeBigQuery:
    """Stands in for google.cloud.bigquery.Client: records insert_rows_json calls."""

    project = "test-project"

    def __init__(self, errors=None, exc=None):
        self.calls = []
        self.errors = errors or []
        self.exc = exc

    def insert_rows_json(self, table, rows, row_ids=None, timeout=None):
        if self.exc:
            raise self.exc
        self.calls.append({"table": table, "rows": list(rows), "row_ids": list(row_ids)})
        return self.errors

    def rows(self, table):
        return [r for c in self.calls if c["table"].endswith("." + table) for r in c["rows"]]

    def row_ids(self, table):
        return [i for c in self.calls if c["table"].endswith("." + table) for i in c["row_ids"]]


@pytest.fixture
def samples():
    return {t: load_samples(t) for t in ("events", "workouts", "strokes")}


@pytest.fixture
def fake_bq():
    return FakeBigQuery()


@pytest.fixture
def make_client():
    def make(bq=None, token=TOKEN):
        app = main.create_app(bq_client=bq or FakeBigQuery(), token=token,
                              dataset="coxswain_raw", now=lambda: FIXED_NOW)
        return app.test_client()
    return make


@pytest.fixture
def auth():
    return {"Authorization": f"Bearer {TOKEN}"}
