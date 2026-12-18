-- One row per workout_id + stroke_number (client retries removed).
with source as (

    select * from {{ source('coxswain_raw', 'strokes') }}

),

deduped as (

    select *
    from source
    where true
    qualify row_number() over (
        partition by workout_id, stroke_number
        order by received_ts asc nulls last
    ) = 1

)

select
    concat(workout_id, '-', cast(stroke_number as string)) as stroke_id,
    workout_id,
    stroke_number,
    stroke_ts,
    anonymous_id,
    session_id,
    elapsed_s,
    distance_m,
    power_w,
    stroke_rate_spm,
    split_500m_s,
    speed_mps,
    pulse_bpm,
    stroke_ratio,
    drive_ms,
    recovery_ms,
    segment_index,
    target_stroke_rate,
    target_split_500m_s,
    target_power_w,
    on_target,
    stroke_coach_score,
    peak_force,
    force_curve,
    array_length(force_curve)                                   as force_curve_samples,
    (select max(f) from unnest(force_curve) as f)               as force_curve_peak,
    -- Where in the drive the peak comes: 0 = at the catch, 1 = at the finish.
    safe_divide(
        (select i from unnest(force_curve) as f with offset as i order by f desc, i limit 1),
        array_length(force_curve) - 1
    )                                                           as force_curve_peak_position,
    received_ts
from deduped
