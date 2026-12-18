-- One row per program name: what kind of program it is and how often it was used.
with events as (

    select * from {{ ref('stg_events') }}
    where program_name is not null

),

workouts as (

    select * from {{ ref('stg_workouts') }}
    where program_name is not null

),

event_stats as (

    select
        program_name,
        countif(event_name = 'Program Viewed')   as times_viewed,
        countif(event_name = 'Program Selected') as times_selected,
        array_agg(program_type ignore nulls order by event_ts desc limit 1)[safe_offset(0)]   as program_type,
        array_agg(program_preset ignore nulls order by event_ts desc limit 1)[safe_offset(0)] as event_program_preset,
        array_agg(segment_count ignore nulls order by event_ts desc limit 1)[safe_offset(0)]  as event_segment_count
    from events
    group by program_name

),

workout_stats as (

    select
        program_name,
        count(*)            as times_used,
        countif(completed)  as times_completed,
        min(started_at)     as first_used_at,
        max(started_at)     as last_used_at,
        sum(distance_m)     as total_meters,
        array_agg(workout_type ignore nulls order by started_at desc limit 1)[safe_offset(0)]   as workout_type,
        array_agg(program_preset ignore nulls order by started_at desc limit 1)[safe_offset(0)] as workout_program_preset,
        array_agg(segment_count ignore nulls order by started_at desc limit 1)[safe_offset(0)]  as workout_segment_count
    from workouts
    group by program_name

)

select
    program_name,
    -- preset | custom | claude from the program events, else the kind of workout it ran as.
    coalesce(event_stats.program_type, workout_stats.workout_type)               as program_type,
    workout_stats.workout_type                                                   as last_workout_type,
    coalesce(workout_stats.workout_program_preset, event_stats.event_program_preset) as program_preset,
    coalesce(workout_stats.workout_segment_count, event_stats.event_segment_count)   as segment_count,
    coalesce(event_stats.times_viewed, 0)                                        as times_viewed,
    coalesce(event_stats.times_selected, 0)                                      as times_selected,
    coalesce(workout_stats.times_used, 0)                                        as times_used,
    coalesce(workout_stats.times_completed, 0)                                   as times_completed,
    coalesce(workout_stats.total_meters, 0)                                      as total_meters,
    workout_stats.first_used_at,
    workout_stats.last_used_at
from event_stats
full outer join workout_stats using (program_name)
