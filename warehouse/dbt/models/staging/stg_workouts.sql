-- One row per workout_id (client retries removed).
with source as (

    select * from {{ source('coxswain_raw', 'workouts') }}

),

deduped as (

    select *
    from source
    where true
    qualify row_number() over (
        partition by workout_id
        order by received_ts asc nulls last
    ) = 1

)

select
    workout_id,
    anonymous_id,
    session_id,
    start_ts                                        as started_at,
    end_ts                                          as ended_at,
    date(start_ts, '{{ var("reporting_timezone") }}') as workout_date,
    workout_type,
    program_name,
    program_preset,
    segment_count,
    completed,
    source,
    duration_s,
    distance_m,
    strokes,
    energy_kcal,
    avg_power_w,
    max_power_w,
    avg_split_500m_s,
    best_split_500m_s,
    avg_stroke_rate,
    avg_pulse_bpm,
    max_pulse_bpm,
    heart_source,
    stroke_coach_avg_score,
    app_version,
    received_ts
from deduped
