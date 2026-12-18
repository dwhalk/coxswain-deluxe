-- One row per app session (session_id): when it started and ended, and how far down the
-- funnel it got (rower connected -> workout started -> workout completed).
with events as (

    select * from {{ ref('stg_events') }}

)

select
    session_id,
    min(anonymous_id)                                                        as anonymous_id,
    min(event_ts)                                                            as started_at,
    max(event_ts)                                                            as ended_at,
    timestamp_diff(max(event_ts), min(event_ts), second)                     as duration_s,
    count(*)                                                                 as event_count,

    logical_or(event_name = 'Rower Connected')                               as rower_connected,
    logical_or(event_name = 'Heart Rate Connected')                          as heart_connected,
    logical_or(event_name = 'Workout Started')                               as workout_started,
    logical_or(event_name = 'Workout Completed')                             as workout_completed,

    count(distinct workout_id)                                               as rowing_sessions,
    count(distinct if(event_name = 'Workout Started', workout_id, null))     as workouts_started,
    count(distinct if(event_name = 'Workout Completed', workout_id, null))   as workouts_completed,
    count(distinct if(event_name = 'Workout Stopped', workout_id, null))     as workouts_stopped,

    countif(event_name = 'Rower Connected')                                  as rower_connections,
    countif(event_name = 'Rower Connection Failed')                          as rower_connection_failures,
    countif(event_name = 'Rower Connection Lost')                            as rower_connection_losses,
    countif(event_name = 'Heart Rate Connected')                             as heart_connections,
    countif(event_name = 'Heart Rate Connection Lost')                       as heart_connection_losses,

    array_agg(screen ignore nulls order by event_ts limit 1)[safe_offset(0)] as first_screen,
    array_agg(launch ignore nulls order by event_ts limit 1)[safe_offset(0)] as launch,
    array_agg(app_version ignore nulls order by event_ts limit 1)[safe_offset(0)] as app_version

from events
group by session_id
