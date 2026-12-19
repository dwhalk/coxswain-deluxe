# Coxswain Deluxe data plan: BigQuery warehouse

Internal demo, one rower. Goal: high level stats per workout, stroke by stroke power, and key
product events (rower connected, heart rate connected, Just Row, programs, Claude programs,
top rows ...), modelled later with dbt and its semantic layer.

**Start here:** [Phase 1](#phase-1-warehouse-with-sample-data-you-15-minutes) loads sample data
into BigQuery in about 15 minutes, before the app sends anything.

---

## 1. Event collection: the options

The app is native Android (Java). That rules some tools out: Google Tag Manager is made for
websites, and on Android it only works on top of Firebase Analytics.

| Option | Free limit | BigQuery | Stroke data | Verdict |
|---|---|---|---|---|
| **A. Own tracker in the app + own collector** | Cloud Run and BigQuery free tiers | Direct, your schema | Easy, typed table | **Recommended** |
| B. RudderStack Cloud Free | 250K events/month | Batch sync, every 3 h on Free | Possible as events | Best "real CDP" option |
| C. PostHog Free | 1M events/month, 1M exported rows/month | Batch export | Possible as events | Choose it if you also want an Amplitude-like UI |
| D. Segment Free | 1,000 visitors/month | 1 warehouse, 1 sync/day | Possible as events | Fine for one device, but only one sync a day |
| E. Firebase Analytics (GA4) + BigQuery export | Free | Daily export, GA4's nested schema | Poor fit: 25 parameters per event | Not recommended |

Why **A**:

1. **Stroke data fits.** About 700 strokes per 30-minute row, each with a force curve. That's a
   typed table, not an event stream.
2. **You own the schema.** Raw tables are shaped for dbt from day one, with no vendor's
   nested format to unpack.
3. **Nothing is locked in.** The app sends the Segment event format (`event`, `properties`,
   `anonymousId` ...), so switching to RudderStack or Segment later means changing the sink,
   not the tracking calls.
4. **Free.** One user stays far inside the Cloud Run and BigQuery free tiers.
5. **No credentials in the app.** The repo and the signing key are public, so a Google Cloud
   key must never be in the APK. The collector holds the credentials.

The costs of A: about a day of app work (my part) and a small collector to deploy (yours, about
20 minutes).

Notes:
- **Free tier without billing:** BigQuery's sandbox works for loading files, but its tables
  expire after 60 days and it does not allow streaming. Enable billing on the project to keep
  history. One user stays within the free tier.
- **Network access:** the app has no internet permission today, which was a plus in the
  security review. Phases 1 and 2 keep it that way. Phase 3 adds it, behind an opt-in setting
  that is off by default.

---

## 2. Architecture

```mermaid
flowchart LR
  subgraph Phone["Coxswain Deluxe app"]
    T["Analytics.track()"] --> Q[("local queue<br/>analytics.db")]
    S["StrokeRecorder"] --> Q
  end
  Q -- "Phase 2: export NDJSON file" --> F["Drive / Downloads"] -- "bq load" --> R
  Q -- "Phase 3: HTTPS batch" --> C["Cloud Run collector"] --> R
  subgraph BQ["BigQuery"]
    R[("coxswain_raw<br/>events, workouts, strokes")] --> D["dbt staging + marts"] --> M["MetricFlow metrics"]
  end
  M --> L["Looker Studio / mf query"]
```

Rules for the queue:
- **Offline first.** Events wait on the phone until they are sent (the rower may be where the
  Wi-Fi is weak).
- **Never on the main thread.** Tracking must not slow rowing or the S4 connection.
- **Safe to resend.** Every row has an `event_id` (events) or `workout_id + stroke_number`
  (strokes). dbt drops duplicates, so a resend after a timeout is harmless.

---

## 3. Identity: users and sessions

No login. The user is the device.

| Level | Field | Rule |
|---|---|---|
| User | `anonymous_id` | Anonymous device ID: a random UUID made at the first app start and kept in the app's settings. Not the Android ID or any hardware ID |
| App session | `session_id` | New UUID on every app open. Coming back within 30 minutes (e.g. after switching to music during a row) counts as the same open |
| Rowing session | `workout_id` | New UUID per workout, on every event during it and on every stroke |

So: one user → many app sessions → zero or more rowing sessions per app session.

- **Reinstall:** a reinstall makes a new user, unless you restore a backup, which brings the
  same `anonymous_id` back.
- **Login later:** add `user_id` to events, and dbt maps `anonymous_id` to `user_id`. Nothing
  already collected changes.

---

## 4. What is collected

### 4.1 Raw tables (dataset `coxswain_raw`)

DDL: [`bigquery/001_raw_tables.sql`](bigquery/001_raw_tables.sql)

| Table | Grain | Partition / cluster | Size per 30-min row |
|---|---|---|---|
| `events` | one tracked action | day of `event_ts` / `event_name`, `anonymous_id` | ~30 rows |
| `workouts` | one finished workout | day of `start_ts` / `workout_type` | 1 row |
| `strokes` | one stroke | day of `stroke_ts` / `workout_id` | ~700 rows, ~0.5 MB |

### 4.2 Events

Full list with properties: [`tracking-plan.yaml`](tracking-plan.yaml) (29 events). Groups:

1. **Sessions and screens:** Session Started, Screen Viewed, Top Rows Viewed ...
2. **Hardware:** Rower Connected, Rower Connection Lost, Heart Rate Connected ...
3. **Choosing what to row:** Just Row Started, Program Selected, Claude Program Imported,
   Stroke Coach Started, Manual Row Logged ...
4. **Rowing:** Workout Started, Segment Completed, Stroke Coach Block Completed,
   Workout Completed / Stopped
5. **Data:** Workout Exported, Backup Created, Setting Changed (allow-listed settings only)

### 4.3 Never collected

GPS location, weight, sex, age, Bluetooth addresses and file names. These stay on the phone. The
calorie calculation uses weight, but only the result (`energy_kcal`) is sent.

---

## 5. dbt and the semantic layer

Built: [`dbt/`](dbt/) (dbt Core 1.12 + dbt-bigquery, setup and commands in
[`dbt/README.md`](dbt/README.md)).

```
warehouse/dbt/
  models/staging/      stg_events (deduped by event_id), stg_workouts, stg_strokes   -> coxswain_staging (views)
  models/intermediate/ int_app_sessions (one row per app open: connected? rowed?)    -> coxswain_staging (views)
  models/marts/        dim_users, dim_programs, fct_app_sessions, fct_workouts,
                       fct_strokes, fct_events, fct_daily_rowing                     -> coxswain_marts (tables)
  models/semantic/     semantic models + metrics (MetricFlow), metricflow_time_spine
```

Metrics (defined in `dbt/models/semantic/`):

1. **Volume:** meters rowed, workouts, minutes rowed (per day, week, workout type)
2. **Intensity:** average watts (per stroke and per workout), average split, average stroke rate
3. **Quality:** on-target share (strokes in the green), stroke coach score
4. **Product funnel:** app sessions → rower connected → rowing session started → completed
5. **Reliability:** connection success rate, heart rate drop-outs per workout

Cost: MetricFlow is open source. `mf query` runs locally with dbt Core for free. Serving metrics to
BI tools through the dbt Semantic Layer API needs a paid dbt plan (Starter or higher). For the
demo, Looker Studio (free) can read the dbt marts directly.

---

## 6. Implementation walkthrough

### Phase 1: warehouse with sample data (you, 15 minutes)

Needs: a Google account and the `gcloud`/`bq` CLI (or Cloud Shell in the browser, which has
both).

**Quick way:** create the project, enable billing, then in Cloud Shell run
`bash warehouse/setup.sh coxswain-demo --samples`. It does steps 2 to 5 below, plus all of
Phase 3's Google Cloud steps, and is safe to run again. Then go on with step 6.

The same by hand:

1. Create a project, e.g. `coxswain-demo`, at console.cloud.google.com
2. Point the CLI at it: `gcloud config set project coxswain-demo`
3. Create the dataset: `bq --location=US mk --dataset coxswain_raw`
4. Create the tables: `bq query --use_legacy_sql=false < warehouse/bigquery/001_raw_tables.sql`
5. Load the samples (3 sessions, 3 workouts, 1,431 strokes):
   ```
   bq load --source_format=NEWLINE_DELIMITED_JSON coxswain_raw.events   warehouse/samples/events.ndjson
   bq load --source_format=NEWLINE_DELIMITED_JSON coxswain_raw.workouts warehouse/samples/workouts.ndjson
   bq load --source_format=NEWLINE_DELIMITED_JSON coxswain_raw.strokes  warehouse/samples/strokes.ndjson
   ```
6. Run the queries in [`bigquery/002_first_queries.sql`](bigquery/002_first_queries.sql):
   funnel, stats per workout type, watts per stroke, average force curve.

Done when: the funnel query returns 1 user, 3 app sessions, 3 connected, 3 started and 2 completed.

### Phase 2: tracker in the app, file export (built in 9.27; you, 10 minutes per test)

Built: `app/src/main/java/svenmeier/coxswain/analytics/`. `Analytics` handles the user, app
session and rowing session IDs and queues rows in a local `analytics.db`. The 29 events are
tracked where they happen, and `RowRecorder` writes one row per stroke plus one workout summary.
Tests (`AnalyticsTest`) check every row against `tracking-plan.yaml` and
`001_raw_tables.sql`. A real export from the test also passes the collector's validation.

To load a row from your S4:

1. Row, then open Settings → Data → **Export analytics data** and save the zip to Drive.
2. In Cloud Shell, upload the zip (⋮ menu → Upload), then:
   ```
   unzip -o coxswain-analytics-*.zip -d export
   for t in events workouts strokes; do
     bq load --source_format=NEWLINE_DELIMITED_JSON coxswain_raw.$t export/$t.ndjson
   done
   ```
3. Each export holds only rows not exported before, so loading every zip once never doubles
   anything. dbt drops duplicates anyway.

Done when: a real row on your S4 shows up in BigQuery with every stroke.

### Phase 3: automatic upload (built in 9.28; you, 20 minutes)

1. Collector on Cloud Run ([`collector/`](collector), API contract in its README): checks a
   shared ingest token and the schema, then streams rows into BigQuery. It runs as its own
   service account. Needs billing enabled; usage stays in the free tier.
2. App (built: `AnalyticsUpload`, `AnalyticsUploader`): internet permission (HTTPS only,
   cleartext is off), Settings → Data → **Send usage data** (off by default), **Collector URL**,
   **Ingest token** and **Send now**, which shows the state of the last upload. Uploads in
   batches at app start, after each workout (also a manual row) and when these settings
   change. Rows are marked as sent only after a 200. On no network, 5xx or a timeout it
   retries with backoff (30 s doubling up to 1 hour, plus jitter). A 400 drops only the rows
   the collector names, a 413 halves the batch, a 401 or 404 stops until the settings change.
   The token is never shown in Settings, never logged and never written into a backup.
   Exporting the zip still works alongside; dbt drops rows that arrive both ways.
3. You run `bash warehouse/setup.sh <PROJECT_ID>` in Cloud Shell. It creates the service
   account (write access to `coxswain_raw` only), the token in Secret Manager, deploys the
   collector, and prints the URL and token to enter in the app. By hand instead: the steps
   are numbered in [`setup.sh`](setup.sh), the core one is
   `gcloud run deploy coxswain-collector --source warehouse/collector --region us-central1
   --service-account coxswain-collector@<PROJECT_ID>.iam.gserviceaccount.com
   --set-secrets INGEST_TOKEN=coxswain-ingest-token:latest --allow-unauthenticated`.
4. On the phone: Settings → Data → turn on **Send usage data**, enter the URL and token, tap
   **Send now**. It should read "Up to date". Everything queued since 9.27 goes up too.

Done when: a workout appears in BigQuery within a minute of finishing, with no file to share.

### Phase 4: dbt models (built; you, about 15 minutes)

`dbt-bigquery` with dbt Core, models as in section 5, and tests (`unique`, `not_null`,
`accepted_values`, `relationships`, and stroke totals that match the workout totals).

1. Install and set up the profile: [`dbt/README.md`](dbt/README.md#setup-once-about-10-minutes)
2. `cd warehouse/dbt && dbt build`

Done when: `dbt build` passes and `coxswain_marts.fct_app_sessions` shows the same funnel as
Phase 1 (3 sessions, 3 connected, 3 started, 2 completed).

**Every night in Google Cloud (Cloud Run job).** Once that works by hand, in Cloud Shell:
```
bash warehouse/dbt_job.sh <PROJECT_ID> --time 03:17 --time-zone America/New_York --run-now
```
It builds `warehouse/dbt` into a Cloud Run job, `coxswain-dbt`, that runs `dbt build`. Cloud
Scheduler starts it once a day. The job runs as the service account `coxswain-dbt`, which can
read `coxswain_raw`, write `coxswain_staging` and `coxswain_marts`, and run queries. It has no
other access and uses no key file. Cost at this size: cents a month, mostly inside the free tier.
Run the script again after changing the models; it rebuilds the job.

### Phase 5: semantic layer and dashboard (semantic layer built; dashboard next)

MetricFlow semantic models on fct_workouts, fct_strokes and fct_app_sessions with the five
metric groups above (list and `mf query` examples in [`dbt/README.md`](dbt/README.md#metrics-metricflow)).
Still to do: one Looker Studio dashboard on the marts.

Done when: `mf validate-configs` passes and
`mf query --metrics meters_rowed,workouts --group-by metric_time__week` returns rows.
