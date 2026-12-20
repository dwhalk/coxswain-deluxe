{{ config(
    partition_by={'field': 'stroke_date', 'data_type': 'date', 'granularity': 'day'},
    cluster_by=['workout_id']
) }}
-- One row per stroke, with the workout's type and program for slicing.
with strokes as (

    select * from {{ ref('stg_strokes') }}

),

workouts as (

    select workout_id, workout_type, program_name, started_at as workout_started_at
    from {{ ref('stg_workouts') }}

)

select
    strokes.stroke_id,
    strokes.workout_id,
    strokes.stroke_number,
    strokes.stroke_ts,
    date(strokes.stroke_ts, '{{ var("reporting_timezone") }}') as stroke_date,
    strokes.anonymous_id,
    strokes.session_id,
    workouts.workout_type,
    workouts.program_name,
    strokes.elapsed_s,
    cast(floor(strokes.elapsed_s / 60) as int64)   as workout_minute,
    strokes.distance_m,
    strokes.power_w,
    strokes.stroke_rate_spm,
    strokes.split_500m_s,
    strokes.speed_mps,
    strokes.pulse_bpm,
    strokes.stroke_ratio,
    strokes.drive_ms,
    strokes.recovery_ms,
    strokes.segment_index,
    strokes.target_stroke_rate,
    strokes.target_split_500m_s,
    strokes.target_power_w,
    strokes.on_target,
    strokes.stroke_coach_score,
    strokes.peak_force,
    strokes.force_curve,
    strokes.force_curve_samples,
    strokes.force_curve_peak,
    strokes.force_curve_peak_position
from strokes
left join workouts using (workout_id)
