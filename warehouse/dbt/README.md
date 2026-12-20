# Coxswain Deluxe dbt project

dbt Core + dbt-bigquery models and the MetricFlow semantic layer for the Coxswain Deluxe
warehouse. The data plan is in [`../README.md`](../README.md); the raw tables it reads are in
[`../bigquery/001_raw_tables.sql`](../bigquery/001_raw_tables.sql).

Built and checked with dbt Core 1.12, dbt-bigquery 1.12 and dbt-metricflow 0.16
(MetricFlow 0.214). Semantic models use the dbt 1.12 semantic YAML: a semantic model is
declared on the model itself (`semantic_model: true`, `entity:` / `dimension:` on columns,
simple metrics with `agg`), and there are no measures.

## Layout

```
models/
  staging/       stg_events, stg_workouts, stg_strokes          views  in coxswain_staging
  intermediate/  int_app_sessions                               view   in coxswain_staging
  marts/         dim_users, dim_programs, fct_app_sessions,     tables in coxswain_marts
                 fct_workouts, fct_strokes, fct_events, fct_daily_rowing
  semantic/      semantic models on fct_workouts, fct_strokes, fct_app_sessions,
                 ratio metrics (_metrics.yml), metricflow_time_spine (table in coxswain_marts)
tests/           assert_stroke_rows_match_workout_strokes.sql
macros/          generate_schema_name.sql (dataset names exactly as configured, no prefix)
```

Identity: `anonymous_id` is the user (device), `session_id` an app session (each app open),
`workout_id` a rowing session. Raw tables are append-only and can hold duplicates from client
retries: staging keeps the first received copy of each `event_id`, `workout_id` and
`workout_id + stroke_number`.

## Setup (once, about 10 minutes)

Needs Python 3.10+ and the `gcloud` CLI, and Phase 1 of the data plan done (dataset
`coxswain_raw` with tables and sample data).

1. Install dbt in a virtual environment:
   ```
   python3 -m venv ~/.venvs/dbt
   source ~/.venvs/dbt/bin/activate
   pip install "dbt-core>=1.12,<1.13" "dbt-bigquery>=1.12,<1.13" "dbt-metricflow[dbt-bigquery]>=0.16"
   ```
2. Log in to Google Cloud for dbt (oauth, no key file):
   ```
   gcloud auth application-default login
   export COXSWAIN_GCP_PROJECT=your-project-id
   ```
3. Create the profile: copy `profiles.yml.example` to `~/.dbt/profiles.yml` (or to
   `warehouse/dbt/profiles.yml`, which is git-ignored).
4. Check it:
   ```
   cd warehouse/dbt
   dbt debug
   ```

The marts dataset is created by dbt on the first run. `maximum_bytes_billed` in the profile
stops any single query from billing more than 1 GB.

## Run

```
cd warehouse/dbt
dbt parse                       # validates the project and the semantic manifest
dbt source freshness            # raw data newer than 7 days (warn) / 30 days (error)?
dbt build                       # all models and tests, in dependency order
dbt build --select fct_workouts+   # one model and everything downstream
dbt docs generate && dbt docs serve
```

With the sample data, `dbt build` should end with every test passing and `fct_app_sessions`
showing 3 app sessions, 3 with the rower connected, 3 with a workout started and 2 with a
workout completed.

## Nightly job in Google Cloud

`../dbt_job.sh` deploys this folder as the Cloud Run job `coxswain-dbt` (`Dockerfile`,
`run_job.sh`, `requirements.txt`) and schedules it once a day. The job runs
`dbt source freshness` (warnings only) and `dbt build`, with `profiles.yml.example` as its
profile and the job's service account as its login. MetricFlow is not in the job: metric
definitions are checked by `dbt build`, and `mf query` is for asking questions by hand.

## Metrics (MetricFlow)

```
mf validate-configs                         # semantic checks plus warehouse checks
mf list metrics
mf query --metrics meters_rowed,minutes_rowed,workouts --group-by metric_time__week,workout__workout_type
mf query --metrics avg_watts_per_stroke,on_target_share --group-by workout__workout_type,stroke__workout_minute
mf query --metrics app_sessions,workout_start_rate,workout_completion_rate --group-by metric_time__day
mf query --metrics rower_connection_success_rate,heart_rate_dropouts_per_workout --group-by metric_time__month
mf query --metrics meters_rowed --group-by metric_time__day --explain   # show the SQL only
```

| Group | Metrics | Semantic model |
|---|---|---|
| 1. Volume | `meters_rowed`, `workouts`, `minutes_rowed` | fct_workouts |
| 2. Intensity | `avg_watts_per_stroke` | fct_strokes |
| | `avg_watts_per_workout`, `avg_split_500m_s`, `avg_stroke_rate` | fct_workouts |
| 3. Quality | `on_target_share` (ratio of `strokes_on_target` / `strokes_with_target`) | fct_strokes |
| | `avg_stroke_coach_score` | fct_workouts |
| 4. Funnel | `app_sessions`, `sessions_with_rower_connected`, `sessions_with_workout_started`, `sessions_with_workout_completed` | fct_app_sessions |
| | `workout_start_rate`, `workout_completion_rate`, `rower_connect_rate` (ratios) | fct_app_sessions |
| 5. Reliability | `rower_connection_success_rate` (ratio of `rower_connection_successes` / `rower_connection_attempts`) | fct_app_sessions |
| | `heart_rate_dropouts_per_workout` (ratio of `heart_rate_dropouts` / `workouts`) | fct_workouts |

Also: `stroke_count` (fct_strokes) and `workouts_completed` (fct_workouts).

Entities: `user` (anonymous_id), `app_session` (session_id), `workout` (workout_id), `stroke`.
Stroke metrics can be grouped by workout dimensions (`workout__workout_type`), workout
metrics by `user`. App session metrics cannot be grouped by workout dimensions: one app
session can hold several workouts, and MetricFlow does not fan out.

Notes on definitions:
- Days are UTC. Set `vars: reporting_timezone` in `dbt_project.yml` (for example
  `Europe/Berlin`) to cut days in local time.
- `fct_workouts` holds finished workouts (completed or stopped). A workout that started but
  never sent its summary (app killed) only shows up in the events and app session flags.
- `avg_watts_per_workout`, `avg_split_500m_s` and `avg_stroke_rate` average the workout
  summaries, so every workout counts once. `avg_watts_per_stroke` averages strokes, so long
  workouts weigh more.
- Serving metrics to BI tools through the dbt Semantic Layer API needs a paid dbt plan.
  For the demo, point Looker Studio at the `coxswain_marts` tables.

## Tests

- `unique` + `not_null` on every key (event_id, workout_id, stroke_id, session_id,
  anonymous_id, program_name, daily_rowing_id, date_day).
- `accepted_values`: `event_name` (the 29 events of the tracking plan), `workout_type`,
  `on_target` (low, ok, high).
- `relationships`: fct_app_sessions, fct_workouts and fct_events to dim_users;
  fct_events to fct_app_sessions; fct_strokes to fct_workouts (severity warn: strokes can land
  before the workout summary, or without one if the app is killed mid-row).
- Singular: the stroke rows of a workout match its summary's stroke count within 2%, for
  workouts that have stroke rows.
