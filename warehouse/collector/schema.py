"""The three raw tables and the tracking plan's event names, as Python data.

Kept in sync with ../bigquery/001_raw_tables.sql and ../tracking-plan.yaml by
tests/test_contract.py. The collector is deployed from this folder alone, so it
cannot read those files at run time.
"""

SCHEMA_VERSION = 1

# column -> (BigQuery type, required). Required = NOT NULL in the DDL.
TABLES = {
    "events": {
        "event_id": ("STRING", True),
        "event_name": ("STRING", True),
        "event_ts": ("TIMESTAMP", True),
        "received_ts": ("TIMESTAMP", False),
        "anonymous_id": ("STRING", True),
        "session_id": ("STRING", True),
        "workout_id": ("STRING", False),
        "properties": ("JSON", False),
        "app_version": ("STRING", False),
        "app_build": ("INT64", False),
        "os_version": ("STRING", False),
        "device_model": ("STRING", False),
        "schema_version": ("INT64", False),
    },
    "workouts": {
        "workout_id": ("STRING", True),
        "anonymous_id": ("STRING", True),
        "session_id": ("STRING", True),
        "start_ts": ("TIMESTAMP", True),
        "end_ts": ("TIMESTAMP", False),
        "workout_type": ("STRING", False),
        "program_name": ("STRING", False),
        "program_preset": ("STRING", False),
        "segment_count": ("INT64", False),
        "completed": ("BOOL", False),
        "source": ("STRING", False),
        "duration_s": ("INT64", False),
        "distance_m": ("INT64", False),
        "strokes": ("INT64", False),
        "energy_kcal": ("INT64", False),
        "avg_power_w": ("FLOAT64", False),
        "max_power_w": ("INT64", False),
        "avg_split_500m_s": ("FLOAT64", False),
        "best_split_500m_s": ("FLOAT64", False),
        "avg_stroke_rate": ("FLOAT64", False),
        "avg_pulse_bpm": ("FLOAT64", False),
        "max_pulse_bpm": ("INT64", False),
        "heart_source": ("STRING", False),
        "stroke_coach_avg_score": ("FLOAT64", False),
        "app_version": ("STRING", False),
        "received_ts": ("TIMESTAMP", False),
    },
    "strokes": {
        "workout_id": ("STRING", True),
        "stroke_number": ("INT64", True),
        "stroke_ts": ("TIMESTAMP", True),
        "anonymous_id": ("STRING", True),
        "session_id": ("STRING", True),
        "elapsed_s": ("FLOAT64", False),
        "distance_m": ("FLOAT64", False),
        "power_w": ("INT64", False),
        "stroke_rate_spm": ("INT64", False),
        "split_500m_s": ("FLOAT64", False),
        "speed_mps": ("FLOAT64", False),
        "pulse_bpm": ("INT64", False),
        "stroke_ratio": ("FLOAT64", False),
        "drive_ms": ("INT64", False),
        "recovery_ms": ("INT64", False),
        "segment_index": ("INT64", False),
        "target_stroke_rate": ("INT64", False),
        "target_split_500m_s": ("FLOAT64", False),
        "target_power_w": ("INT64", False),
        "on_target": ("STRING", False),
        "stroke_coach_score": ("FLOAT64", False),
        "peak_force": ("FLOAT64", False),
        "force_curve": ("ARRAY<FLOAT64>", False),
        "received_ts": ("TIMESTAMP", False),
    },
}

EVENT_NAMES = frozenset({
    # Sessions and screens
    "Session Started",
    "Session Ended",
    "Screen Viewed",
    "Top Rows Viewed",
    "Workout History Viewed",
    # Hardware
    "Rower Connected",
    "Rower Connection Failed",
    "Rower Connection Lost",
    "Heart Rate Connected",
    "Heart Rate Connection Lost",
    # Choosing what to row
    "Just Row Started",
    "Program Viewed",
    "Program Selected",
    "Claude Program Imported",
    "Program Created",
    "Stroke Coach Started",
    "Manual Row Logged",
    "Workout Repeated",
    # Rowing
    "Workout Started",
    "Segment Started",
    "Segment Completed",
    "Stroke Coach Calibrated",
    "Stroke Coach Block Completed",
    "Workout Completed",
    "Workout Stopped",
    # Data
    "Workout Exported",
    "Backup Created",
    "Backup Restored",
    "Setting Changed",
})
