-- First queries to check the data end to end. Run each in the BigQuery console.

-- Events per day and name
SELECT DATE(event_ts) AS day, event_name, COUNT(*) AS events
FROM coxswain_raw.events
GROUP BY day, event_name
ORDER BY day DESC, events DESC;

-- Funnel per app session: opened -> rower connected -> workout started -> completed
SELECT
  COUNT(DISTINCT anonymous_id) AS users,
  COUNT(DISTINCT session_id) AS sessions,
  COUNT(DISTINCT IF(event_name = 'Rower Connected', session_id, NULL)) AS rower_connected,
  COUNT(DISTINCT IF(event_name = 'Workout Started', session_id, NULL)) AS workout_started,
  COUNT(DISTINCT IF(event_name = 'Workout Completed', session_id, NULL)) AS workout_completed
FROM coxswain_raw.events;

-- High level stats per workout type
SELECT workout_type, COUNT(*) AS workouts, SUM(distance_m) AS meters,
  ROUND(AVG(avg_power_w), 1) AS avg_watts, ROUND(AVG(avg_split_500m_s), 1) AS avg_split_s
FROM coxswain_raw.workouts
GROUP BY workout_type
ORDER BY meters DESC;

-- Stroke by stroke power, first vs last 5 minutes of each workout
SELECT workout_id,
  ROUND(AVG(IF(elapsed_s < 300, power_w, NULL)), 1) AS first_5_min_watts,
  ROUND(AVG(IF(elapsed_s >= max_elapsed - 300, power_w, NULL)), 1) AS last_5_min_watts
FROM (
  SELECT *, MAX(elapsed_s) OVER (PARTITION BY workout_id) AS max_elapsed
  FROM coxswain_raw.strokes
)
GROUP BY workout_id;

-- Average force curve shape of one workout (sample index -> mean force)
SELECT i AS sample, ROUND(AVG(f), 2) AS mean_force
FROM coxswain_raw.strokes, UNNEST(force_curve) AS f WITH OFFSET i
WHERE workout_id = (SELECT workout_id FROM coxswain_raw.workouts ORDER BY start_ts DESC LIMIT 1)
GROUP BY sample
ORDER BY sample;

-- Users, app sessions and rowing sessions per day
SELECT DATE(event_ts) AS day,
  COUNT(DISTINCT anonymous_id) AS users,
  COUNT(DISTINCT session_id) AS app_sessions,
  COUNT(DISTINCT workout_id) AS rowing_sessions
FROM coxswain_raw.events
GROUP BY day
ORDER BY day DESC;
