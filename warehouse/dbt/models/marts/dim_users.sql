-- One row per user (anonymous device ID).
with sessions as (

    select
        anonymous_id,
        min(started_at)  as first_seen_at,
        max(ended_at)    as last_seen_at,
        count(*)         as app_sessions
    from {{ ref('int_app_sessions') }}
    group by anonymous_id

),

workouts as (

    select
        anonymous_id,
        min(started_at)         as first_workout_at,
        max(coalesce(ended_at, started_at)) as last_workout_at,
        count(*)                as rowing_sessions,
        sum(distance_m)         as total_meters,
        sum(duration_s) / 60.0  as total_minutes
    from {{ ref('stg_workouts') }}
    group by anonymous_id

)

select
    anonymous_id,
    least(
        coalesce(sessions.first_seen_at, workouts.first_workout_at),
        coalesce(workouts.first_workout_at, sessions.first_seen_at)
    )                                       as first_seen_at,
    greatest(
        coalesce(sessions.last_seen_at, workouts.last_workout_at),
        coalesce(workouts.last_workout_at, sessions.last_seen_at)
    )                                       as last_seen_at,
    coalesce(sessions.app_sessions, 0)      as app_sessions,
    coalesce(workouts.rowing_sessions, 0)   as rowing_sessions,
    coalesce(workouts.total_meters, 0)      as total_meters,
    coalesce(workouts.total_minutes, 0)     as total_minutes,
    workouts.first_workout_at,
    workouts.last_workout_at
from sessions
full outer join workouts using (anonymous_id)
