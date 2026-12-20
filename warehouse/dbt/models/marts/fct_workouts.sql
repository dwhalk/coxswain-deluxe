{{ config(
    partition_by={'field': 'workout_date', 'data_type': 'date', 'granularity': 'day'},
    cluster_by=['workout_type']
) }}
-- One row per rowing session (finished workout), with stroke by stroke aggregates and
-- connection problems during the workout.
with workouts as (

    select * from {{ ref('stg_workouts') }}

),

strokes as (

    select
        *,
        max(elapsed_s) over (partition by workout_id) as workout_max_elapsed_s
    from {{ ref('stg_strokes') }}

),

stroke_stats as (

    select
        workout_id,
        count(*)                                                        as stroke_rows,
        countif(on_target is not null)                                  as strokes_with_target,
        countif(on_target = 'ok')                                       as strokes_on_target,
        safe_divide(countif(on_target = 'ok'), countif(on_target is not null)) as on_target_share,
        avg(power_w)                                                    as avg_watts_per_stroke,
        avg(if(elapsed_s < 300, power_w, null))                         as watts_first_5_min,
        avg(if(elapsed_s >= workout_max_elapsed_s - 300, power_w, null)) as watts_last_5_min,
        avg(coalesce(peak_force, force_curve_peak))                     as avg_force_curve_peak,
        avg(force_curve_peak_position)                                  as avg_force_curve_peak_position,
        avg(stroke_rate_spm)                                            as avg_stroke_rate_per_stroke
    from strokes
    group by workout_id

),

event_stats as (

    select
        workout_id,
        countif(event_name = 'Heart Rate Connection Lost') as heart_rate_dropouts,
        countif(event_name = 'Rower Connection Lost')      as rower_dropouts,
        countif(event_name = 'Segment Completed')          as segments_completed,
        countif(event_name = 'Stroke Coach Block Completed') as stroke_coach_blocks,
        logical_or(event_name = 'Workout Completed' and personal_best) as personal_best
    from {{ ref('stg_events') }}
    where workout_id is not null
    group by workout_id

)

select
    workouts.workout_id,
    workouts.anonymous_id,
    workouts.session_id,
    workouts.started_at,
    workouts.ended_at,
    workouts.workout_date,
    workouts.workout_type,
    workouts.program_name,
    workouts.program_preset,
    workouts.segment_count,
    workouts.completed,
    workouts.source,
    workouts.duration_s,
    workouts.duration_s / 60.0                       as minutes_rowed,
    workouts.distance_m,
    workouts.strokes,
    workouts.energy_kcal,
    workouts.avg_power_w,
    workouts.max_power_w,
    workouts.avg_split_500m_s,
    workouts.best_split_500m_s,
    workouts.avg_stroke_rate,
    workouts.avg_pulse_bpm,
    workouts.max_pulse_bpm,
    workouts.heart_source,
    workouts.stroke_coach_avg_score,
    workouts.app_version,

    coalesce(stroke_stats.stroke_rows, 0)            as stroke_rows,
    coalesce(stroke_stats.strokes_with_target, 0)    as strokes_with_target,
    coalesce(stroke_stats.strokes_on_target, 0)      as strokes_on_target,
    stroke_stats.on_target_share,
    stroke_stats.avg_watts_per_stroke,
    stroke_stats.watts_first_5_min,
    stroke_stats.watts_last_5_min,
    stroke_stats.avg_force_curve_peak,
    stroke_stats.avg_force_curve_peak_position,
    stroke_stats.avg_stroke_rate_per_stroke,

    coalesce(event_stats.heart_rate_dropouts, 0)     as heart_rate_dropouts,
    coalesce(event_stats.rower_dropouts, 0)          as rower_dropouts,
    coalesce(event_stats.segments_completed, 0)      as segments_completed,
    coalesce(event_stats.stroke_coach_blocks, 0)     as stroke_coach_blocks,
    coalesce(event_stats.personal_best, false)       as personal_best

from workouts
left join stroke_stats using (workout_id)
left join event_stats using (workout_id)
