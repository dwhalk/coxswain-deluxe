import copy
import json

import main
from conftest import FIXED_NOW, FakeBigQuery


def post(client, body, headers):
    return client.post("/v1/batch", data=json.dumps(body), headers=headers,
                       content_type="application/json")


def test_healthz_needs_no_auth(make_client):
    r = make_client(token="").get("/healthz")
    assert r.status_code == 200
    assert r.data == b"ok"


def test_samples_accepted_and_counted(make_client, fake_bq, samples, auth):
    r = post(make_client(fake_bq), samples, auth)
    assert r.status_code == 200, r.get_json()
    assert r.get_json() == {"accepted": {"events": 40, "workouts": 3, "strokes": 1431}}
    assert len(fake_bq.rows("events")) == 40
    assert len(fake_bq.rows("workouts")) == 3
    assert len(fake_bq.rows("strokes")) == 1431
    assert {c["table"] for c in fake_bq.calls} == {
        "test-project.coxswain_raw.events",
        "test-project.coxswain_raw.workouts",
        "test-project.coxswain_raw.strokes",
    }
    # Chunked to at most 500 rows per insertAll call.
    assert max(len(c["rows"]) for c in fake_bq.calls) <= main.INSERT_CHUNK_ROWS


def test_row_ids(make_client, fake_bq, samples, auth):
    post(make_client(fake_bq), samples, auth)
    assert fake_bq.row_ids("events") == [e["event_id"] for e in samples["events"]]
    assert fake_bq.row_ids("workouts") == [w["workout_id"] for w in samples["workouts"]]
    assert fake_bq.row_ids("strokes")[:2] == [
        f"{samples['strokes'][0]['workout_id']}:1", f"{samples['strokes'][1]['workout_id']}:2"]
    assert len(set(fake_bq.row_ids("strokes"))) == 1431


def test_received_ts_overwritten(make_client, fake_bq, samples, auth):
    assert samples["events"][0]["received_ts"] != FIXED_NOW
    post(make_client(fake_bq), samples, auth)
    for table in ("events", "workouts", "strokes"):
        assert {r["received_ts"] for r in fake_bq.rows(table)} == {FIXED_NOW}


def test_received_ts_set_when_missing(make_client, fake_bq, samples, auth):
    event = dict(samples["events"][0])
    del event["received_ts"]
    assert post(make_client(fake_bq), {"events": [event]}, auth).status_code == 200
    assert fake_bq.rows("events")[0]["received_ts"] == FIXED_NOW


def test_properties_sent_as_json_string(make_client, fake_bq, samples, auth):
    post(make_client(fake_bq), {"events": samples["events"][:1]}, auth)
    sent = fake_bq.rows("events")[0]["properties"]
    assert isinstance(sent, str)
    assert json.loads(sent) == samples["events"][0]["properties"]


def test_empty_and_partial_batches(make_client, fake_bq, samples, auth):
    client = make_client(fake_bq)
    r = post(client, {}, auth)
    assert r.get_json() == {"accepted": {"events": 0, "workouts": 0, "strokes": 0}}
    r = post(client, {"workouts": samples["workouts"], "events": []}, auth)
    assert r.get_json() == {"accepted": {"events": 0, "workouts": 3, "strokes": 0}}
    assert [c["table"].split(".")[-1] for c in fake_bq.calls] == ["workouts"]


def test_bad_token_401(make_client, fake_bq, samples):
    client = make_client(fake_bq)
    for headers in ({}, {"Authorization": "Bearer wrong"}, {"Authorization": "Basic x"},
                    {"Authorization": "Bearer"}):
        r = post(client, samples, headers)
        assert r.status_code == 401, headers
    assert fake_bq.calls == []


def test_unset_token_refuses_everything(make_client, fake_bq, samples):
    client = make_client(fake_bq, token="")
    for headers in ({}, {"Authorization": "Bearer "}, {"Authorization": "Bearer anything"}):
        assert post(client, samples, headers).status_code == 503
    assert fake_bq.calls == []


def test_unknown_event_400(make_client, fake_bq, samples, auth):
    events = copy.deepcopy(samples["events"])
    events[5]["event_name"] = "Rower Exploded"
    r = post(make_client(fake_bq), {"events": events, "strokes": samples["strokes"]}, auth)
    assert r.status_code == 400
    body = r.get_json()
    assert body["rows"][0]["table"] == "events"
    assert body["rows"][0]["index"] == 5
    assert "unknown event_name" in body["rows"][0]["errors"][0]
    assert fake_bq.calls == []  # all or nothing


def test_missing_required_column_400(make_client, fake_bq, samples, auth):
    strokes = copy.deepcopy(samples["strokes"][:3])
    del strokes[1]["stroke_number"]
    strokes[2]["anonymous_id"] = None
    r = post(make_client(fake_bq), {"strokes": strokes}, auth)
    assert r.status_code == 400
    rows = r.get_json()["rows"]
    assert [(e["index"], e["errors"]) for e in rows] == [
        (1, ["'stroke_number' is required"]), (2, ["'anonymous_id' is required"])]
    assert fake_bq.calls == []


def test_unknown_column_400(make_client, fake_bq, samples, auth):
    workout = dict(samples["workouts"][0], weight_kg=80)
    r = post(make_client(fake_bq), {"workouts": [workout]}, auth)
    assert r.status_code == 400
    assert r.get_json()["rows"][0]["errors"] == ["unknown column 'weight_kg'"]
    assert fake_bq.calls == []


def test_wrong_types_400(make_client, fake_bq, samples, auth):
    event = dict(samples["events"][0], properties=["not", "an", "object"], app_build="117",
                 event_ts="yesterday")
    stroke = dict(samples["strokes"][0], power_w=True, force_curve=[1.0, None],
                  stroke_ts="2026-12-10T18:01:04")
    workout = dict(samples["workouts"][0], completed="yes", avg_power_w="148.9")
    r = post(make_client(fake_bq),
             {"events": [event], "strokes": [stroke], "workouts": [workout]}, auth)
    assert r.status_code == 400
    errors = {e["table"]: e["errors"] for e in r.get_json()["rows"]}
    assert len(errors["events"]) == 3
    assert len(errors["strokes"]) == 3
    assert len(errors["workouts"]) == 2
    assert fake_bq.calls == []


def test_bad_body_shapes_400(make_client, auth):
    client = make_client()
    assert client.post("/v1/batch", data="not json", headers=auth).status_code == 400
    assert post(client, [1, 2], auth).status_code == 400
    assert post(client, {"events": {"a": 1}}, auth).status_code == 400
    assert post(client, {"pageviews": []}, auth).status_code == 400
    assert post(client, {"events": ["row"]}, auth).status_code == 400


def test_too_many_rows_413(make_client, fake_bq, samples, auth):
    strokes = [samples["strokes"][0]] * (main.MAX_ROWS_PER_TABLE + 1)
    r = post(make_client(fake_bq), {"strokes": strokes}, auth)
    assert r.status_code == 413
    assert fake_bq.calls == []


def test_body_too_large_413(make_client, fake_bq, auth):
    big = b'{"events": [], "pad": "' + b"x" * main.MAX_BODY_BYTES + b'"}'
    r = make_client(fake_bq).post("/v1/batch", data=big, headers=auth,
                                  content_type="application/json")
    assert r.status_code == 413
    assert fake_bq.calls == []


def test_bigquery_row_errors_502(make_client, samples, auth):
    bq = FakeBigQuery(errors=[{"index": 0, "errors": [{"reason": "invalid", "message": "x"}]}])
    r = post(make_client(bq), {"workouts": samples["workouts"]}, auth)
    assert r.status_code == 502
    assert r.get_json()["table"] == "workouts"


def test_bigquery_exception_502(make_client, samples, auth):
    bq = FakeBigQuery(exc=RuntimeError("table not found"))
    r = post(make_client(bq), {"events": samples["events"]}, auth)
    assert r.status_code == 502
    assert "table not found" in r.get_json()["details"]


def test_logs_never_contain_token_or_rows(make_client, samples, auth, capsys):
    client = make_client()
    post(client, samples, auth)
    post(client, samples, {"Authorization": "Bearer wrong-token-value"})
    out = capsys.readouterr().out
    lines = [json.loads(line) for line in out.splitlines() if line.strip()]
    assert any(line.get("status") == 200 for line in lines)
    assert any(line.get("status") == 401 for line in lines)
    assert auth["Authorization"].split()[1] not in out
    assert "wrong-token-value" not in out
    assert samples["events"][0]["event_id"] not in out


def test_client_creation_failure_502(samples, auth):
    def no_credentials():
        raise RuntimeError("default credentials were not found")

    app = main.create_app(bq_client=None, token="t", now=lambda: FIXED_NOW)
    # Simulate google.cloud.bigquery.Client() failing, as it does without credentials.
    import google.cloud.bigquery as bigquery
    original = bigquery.Client
    bigquery.Client = no_credentials
    try:
        r = post(app.test_client(), {"workouts": samples["workouts"]},
                 {"Authorization": "Bearer t"})
    finally:
        bigquery.Client = original
    assert r.status_code == 502
