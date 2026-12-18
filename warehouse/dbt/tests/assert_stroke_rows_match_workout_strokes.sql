-- The stroke rows of a workout must add up to the stroke count in its summary, within 2%.
-- Only workouts that have stroke rows (manual rows and imports have none).
-- Returns the failing workouts.
select
    workout_id,
    strokes      as summary_strokes,
    stroke_rows,
    stroke_rows - strokes as difference
from {{ ref('fct_workouts') }}
where stroke_rows > 0
  and strokes is not null
  and abs(stroke_rows - strokes) > 0.02 * strokes
