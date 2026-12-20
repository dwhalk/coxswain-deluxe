{#
  Use the configured +schema as the exact BigQuery dataset name
  (coxswain_staging, coxswain_marts) instead of dbt's default
  "<target dataset>_<custom schema>" prefixing.
#}
{% macro generate_schema_name(custom_schema_name, node) -%}
    {%- if custom_schema_name is none -%}
        {{ target.schema }}
    {%- else -%}
        {{ custom_schema_name | trim }}
    {%- endif -%}
{%- endmacro %}
