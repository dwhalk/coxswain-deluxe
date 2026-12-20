-- One row per app session (each app open), with the meters and minutes rowed in it.
with sessions as (

    select * from {{ ref('int_app_sessions') }}

),

rowing as (

    select
        session_id,
        sum(distance_m)        as meters_rowed,
        sum(duration_s) / 60.0 as minutes_rowed
    from {{ ref('stg_workouts') }}
    group by session_id

)

select
    sessions.session_id,
    sessions.anonymous_id,
    sessions.started_at,
    sessions.ended_at,
    date(sessions.started_at, '{{ var("reporting_timezone") }}') as session_date,
    sessions.duration_s,
    sessions.event_count,
    sessions.rower_connected,
    sessions.heart_connected,
    sessions.workout_started,
    sessions.workout_completed,
    sessions.rowing_sessions,
    sessions.workouts_started,
    sessions.workouts_completed,
    sessions.workouts_stopped,
    sessions.rower_connections,
    sessions.rower_connection_failures,
    sessions.rower_connection_losses,
    sessions.heart_connections,
    sessions.heart_connection_losses,
    sessions.first_screen,
    sessions.launch,
    sessions.app_version,
    coalesce(rowing.meters_rowed, 0)  as meters_rowed,
    coalesce(rowing.minutes_rowed, 0) as minutes_rowed
from sessions
left join rowing using (session_id)
