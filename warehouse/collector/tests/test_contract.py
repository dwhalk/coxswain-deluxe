"""Keeps schema.py in sync with ../bigquery/001_raw_tables.sql and ../tracking-plan.yaml."""
import re

import yaml

from conftest import WAREHOUSE
from schema import EVENT_NAMES, SCHEMA_VERSION, TABLES


def ddl_tables():
    sql = (WAREHOUSE / "bigquery" / "001_raw_tables.sql").read_text()
    tables = {}
    for name, body in re.findall(
            r"CREATE TABLE IF NOT EXISTS coxswain_raw\.(\w+) \((.*?)\n\)\nPARTITION", sql, re.S):
        columns = {}
        for line in body.splitlines():
            m = re.match(r"\s+(\w+)\s+(ARRAY<\w+>|\w+)(.*)", line)
            if m:
                columns[m.group(1)] = (m.group(2), "NOT NULL" in m.group(3))
        tables[name] = columns
    return tables


def test_tables_match_ddl():
    assert ddl_tables() == TABLES


def test_event_names_match_tracking_plan():
    plan = yaml.safe_load((WAREHOUSE / "tracking-plan.yaml").read_text())
    assert set(plan["events"]) == EVENT_NAMES
    assert len(EVENT_NAMES) == 29
    assert plan["schema_version"] == SCHEMA_VERSION


def test_every_sample_row_is_valid(samples):
    import main
    for table, rows in samples.items():
        for i, row in enumerate(rows):
            assert main.validate_row(table, row) == [], (table, i)
