-- One row per day and workout type: volume and intensity.
select
    workout_date,
    workout_type,
    concat(cast(workout_date as string), '|', coalesce(workout_type, 'unknown')) as daily_rowing_id,
    count(*)                                        as workouts,
    sum(distance_m)                                 as meters_rowed,
    sum(duration_s) / 60.0                          as minutes_rowed,
    sum(strokes)                                    as strokes,
    -- Weighted by duration, so a long row counts more than a short one.
    safe_divide(sum(avg_power_w * duration_s), sum(if(avg_power_w is not null, duration_s, 0))) as avg_watts,
    countif(completed)                              as workouts_completed
from {{ ref('stg_workouts') }}
group by workout_date, workout_type
