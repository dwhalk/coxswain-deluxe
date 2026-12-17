-- Coxswain Deluxe: raw landing tables.
-- Append-only. Nothing here is ever updated in place: dbt cleans, dedupes and models.
--
-- Run once, after `bq --location=US mk --dataset coxswain_raw`:
--   bq query --use_legacy_sql=false < warehouse/bigquery/001_raw_tables.sql

-- 1. Every tracked action (Segment-style "track" calls).
CREATE TABLE IF NOT EXISTS coxswain_raw.events (
  event_id      STRING    NOT NULL OPTIONS(description = "UUID made on the phone; used to drop duplicates"),
  event_name    STRING    NOT NULL OPTIONS(description = "Object Action, Title Case, e.g. 'Rower Connected'"),
  event_ts      TIMESTAMP NOT NULL OPTIONS(description = "When it happened, phone clock, UTC"),
  received_ts   TIMESTAMP          OPTIONS(description = "When the warehouse got it (collector or load time)"),
  visitor_id    STRING    NOT NULL OPTIONS(description = "Demo rule: a new UUID every session"),
  session_id    STRING    NOT NULL OPTIONS(description = "UUID per app session (30 min idle ends a session)"),
  install_id    STRING             OPTIONS(description = "Stable per install, for stitching visitors later"),
  workout_id    STRING             OPTIONS(description = "Set on events that happen during a workout"),
  properties    JSON               OPTIONS(description = "Event specific properties, see tracking-plan.yaml"),
  app_version   STRING,
  app_build     INT64,
  os_version    STRING,
  device_model  STRING,
  schema_version INT64             OPTIONS(description = "Version of tracking-plan.yaml the app used")
)
PARTITION BY DATE(event_ts)
CLUSTER BY event_name, session_id
OPTIONS(description = "Raw tracked events from the Coxswain Deluxe app");

-- 2. One row per finished workout: the high level stats.
CREATE TABLE IF NOT EXISTS coxswain_raw.workouts (
  workout_id        STRING    NOT NULL,
  visitor_id        STRING    NOT NULL,
  session_id        STRING    NOT NULL,
  install_id        STRING,
  start_ts          TIMESTAMP NOT NULL,
  end_ts            TIMESTAMP,
  workout_type      STRING    OPTIONS(description = "just_row | preset | custom | claude | stroke_coach | manual | repeat | challenge"),
  program_name      STRING,
  program_preset    STRING    OPTIONS(description = "Preset key, null for own programs"),
  segment_count     INT64,
  completed         BOOL      OPTIONS(description = "All segments done, false when stopped early"),
  source            STRING    OPTIONS(description = "s4_usb | bluetooth | manual | import"),
  duration_s        INT64,
  distance_m        INT64,
  strokes           INT64,
  energy_kcal       INT64,
  avg_power_w       FLOAT64,
  max_power_w       INT64,
  avg_split_500m_s  FLOAT64,
  best_split_500m_s FLOAT64,
  avg_stroke_rate   FLOAT64,
  avg_pulse_bpm     FLOAT64,
  max_pulse_bpm     INT64,
  heart_source      STRING    OPTIONS(description = "none | rower | bluetooth"),
  stroke_coach_avg_score FLOAT64,
  app_version       STRING,
  received_ts       TIMESTAMP
)
PARTITION BY DATE(start_ts)
CLUSTER BY workout_type
OPTIONS(description = "Raw workout summaries");

-- 3. One row per stroke: the in-app stroke by stroke power data.
CREATE TABLE IF NOT EXISTS coxswain_raw.strokes (
  workout_id        STRING    NOT NULL,
  stroke_number     INT64     NOT NULL OPTIONS(description = "1, 2, 3 ... within the workout"),
  stroke_ts         TIMESTAMP NOT NULL,
  visitor_id        STRING    NOT NULL,
  session_id        STRING    NOT NULL,
  elapsed_s         FLOAT64,
  distance_m        FLOAT64   OPTIONS(description = "Total distance when the stroke ended"),
  power_w           INT64,
  stroke_rate_spm   INT64,
  split_500m_s      FLOAT64   OPTIONS(description = "Current pace from this stroke, not the average"),
  speed_mps         FLOAT64,
  pulse_bpm         INT64,
  stroke_ratio      FLOAT64   OPTIONS(description = "Drive to recovery, as the S4 reports it"),
  drive_ms          INT64,
  recovery_ms       INT64,
  segment_index     INT64,
  target_stroke_rate INT64,
  target_split_500m_s FLOAT64,
  target_power_w    INT64,
  on_target         STRING    OPTIONS(description = "low | ok | high, same colours as the tiles"),
  stroke_coach_score FLOAT64,
  peak_force        FLOAT64,
  force_curve       ARRAY<FLOAT64> OPTIONS(description = "Force samples across the drive, 25 ms apart"),
  received_ts       TIMESTAMP
)
PARTITION BY DATE(stroke_ts)
CLUSTER BY workout_id
OPTIONS(description = "Raw stroke by stroke data");
