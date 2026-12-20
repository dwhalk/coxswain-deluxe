-- Day grain time spine required by MetricFlow (dbt 1.9+ `time_spine` model config).
-- 2024-01-01 until two years from today: covers every workout and leaves room for joins
-- to the time spine (cumulative metrics, fill_nulls_with).
select date_day
from unnest(
    generate_date_array(date '2024-01-01', date_add(current_date(), interval 2 year), interval 1 day)
) as date_day
