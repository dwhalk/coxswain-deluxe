-- One row per event_id (client retries removed), common properties as typed columns.
with source as (

    select * from {{ source('coxswain_raw', 'events') }}

),

deduped as (

    select *
    from source
    where true
    qualify row_number() over (
        partition by event_id
        order by received_ts asc nulls last, event_ts asc
    ) = 1

)

select
    event_id,
    event_name,
    event_ts,
    received_ts,
    anonymous_id,
    session_id,
    workout_id,

    -- Common properties, typed. Everything else stays in `properties`.
    json_value(properties, '$.workout_type')                              as workout_type,
    json_value(properties, '$.program_name')                              as program_name,
    json_value(properties, '$.program_type')                              as program_type,
    json_value(properties, '$.program_preset')                            as program_preset,
    safe_cast(json_value(properties, '$.segment_count') as int64)         as segment_count,
    json_value(properties, '$.connection')                                as connection,
    json_value(properties, '$.sensor')                                    as sensor,
    json_value(properties, '$.device')                                    as device,
    json_value(properties, '$.reason')                                    as failure_reason,
    safe_cast(json_value(properties, '$.seconds_to_connect') as float64)  as seconds_to_connect,
    safe_cast(json_value(properties, '$.during_workout') as bool)         as during_workout,
    safe_cast(json_value(properties, '$.reconnected') as bool)            as reconnected,
    json_value(properties, '$.screen')                                    as screen,
    json_value(properties, '$.launch')                                    as launch,
    safe_cast(json_value(properties, '$.score') as float64)               as score,
    safe_cast(json_value(properties, '$.block_number') as int64)          as block_number,
    safe_cast(json_value(properties, '$.block_strokes') as int64)         as block_strokes,
    safe_cast(json_value(properties, '$.segment_index') as int64)         as segment_index,
    safe_cast(json_value(properties, '$.duration_s') as int64)            as duration_s,
    safe_cast(json_value(properties, '$.distance_m') as int64)            as distance_m,
    safe_cast(json_value(properties, '$.avg_power_w') as float64)         as avg_power_w,
    safe_cast(json_value(properties, '$.personal_best') as bool)          as personal_best,
    json_value(properties, '$.setting')                                   as setting,

    properties,
    app_version,
    app_build,
    os_version,
    device_model,
    schema_version

from deduped
