"""
Make fake but realistic sample data for the raw tables, so the warehouse can be tried
before the app sends anything.

    python3 warehouse/samples/generate_samples.py

Writes events.ndjson, workouts.ndjson and strokes.ndjson next to this file.
"""
import json
import math
import os
import random
import uuid
from datetime import datetime, timedelta, timezone

random.seed(7)
HERE = os.path.dirname(os.path.abspath(__file__))
APP = {"app_version": "9.26-diag", "app_build": 117, "os_version": "Android 16", "device_model": "Pixel 9"}
INSTALL = str(uuid.UUID(int=random.getrandbits(128)))


def uid():
    return str(uuid.UUID(int=random.getrandbits(128)))


def ts(t):
    return t.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.%f")[:-3] + "Z"


events, workouts, strokes = [], [], []


def track(session, name, t, props=None, workout_id=None):
    events.append(dict(
        event_id=uid(), event_name=name, event_ts=ts(t), received_ts=ts(t + timedelta(seconds=2)),
        visitor_id=session["visitor_id"], session_id=session["session_id"], install_id=INSTALL,
        workout_id=workout_id, properties=props or {}, schema_version=1, **APP))


def curve(peak):
    # a drive of 0.8 s sampled every 25 ms, peak a third of the way in
    n = 32
    return [round(peak * math.sin(math.pi * (i / (n - 1))) ** 1.6 * (1.15 - 0.3 * i / n), 2) for i in range(n)]


def row(session, t, workout_type, name, preset, minutes, spm, watts, segments=1, coach=False, completed=True):
    workout_id = uid()
    track(session, "Workout Started", t, dict(workout_type=workout_type, program_name=name, program_preset=preset,
                                              segment_count=segments), workout_id)
    elapsed, distance, number, rows = 0.0, 0.0, 0, []
    while elapsed < minutes * 60:
        segment = int(elapsed / (minutes * 60) * segments)
        hard = segments > 1 and segment % 2 == 0
        rate = spm + (4 if hard else 0) + random.randint(-1, 1)
        power = int(watts * (1.25 if hard else 1.0) * random.uniform(0.9, 1.1))
        speed = (power / 2.8) ** (1 / 3)  # Concept-style watts to m/s
        period = 60.0 / rate
        elapsed += period
        distance += speed * period
        number += 1
        target_rate = spm + (4 if hard else 0) if segments > 1 else None
        on_target = None
        if target_rate:
            on_target = "low" if rate < target_rate - 1 else "high" if rate > target_rate + 1 else "ok"
        pulse = int(min(178, 95 + elapsed / 20 + (10 if hard else 0)))
        force = curve(power / 2.2)
        rows.append(dict(
            workout_id=workout_id, stroke_number=number, stroke_ts=ts(t + timedelta(seconds=elapsed)),
            visitor_id=session["visitor_id"], session_id=session["session_id"],
            elapsed_s=round(elapsed, 2), distance_m=round(distance, 1), power_w=power, stroke_rate_spm=rate,
            split_500m_s=round(500 / speed, 1), speed_mps=round(speed, 2), pulse_bpm=pulse,
            stroke_ratio=round(random.uniform(1.8, 2.4), 2), drive_ms=int(period * 1000 / 3),
            recovery_ms=int(period * 1000 * 2 / 3), segment_index=segment, target_stroke_rate=target_rate,
            target_split_500m_s=None, target_power_w=None, on_target=on_target,
            stroke_coach_score=round(random.uniform(55, 95), 1) if coach and number > 20 else None,
            peak_force=max(force), force_curve=force, received_ts=ts(t + timedelta(seconds=elapsed + 60))))
        if coach and number % 20 == 0 and number > 20:
            track(session, "Stroke Coach Block Completed", t + timedelta(seconds=elapsed),
                  dict(block_number=number // 20 - 1, block_strokes=20, score=rows[-1]["stroke_coach_score"]), workout_id)
    strokes.extend(rows)
    end = t + timedelta(seconds=elapsed)
    summary = dict(
        workout_id=workout_id, visitor_id=session["visitor_id"], session_id=session["session_id"], install_id=INSTALL,
        start_ts=ts(t), end_ts=ts(end), workout_type=workout_type, program_name=name, program_preset=preset,
        segment_count=segments, completed=completed, source="s4_usb", duration_s=int(elapsed),
        distance_m=int(distance), strokes=number, energy_kcal=int(sum(r["power_w"] for r in rows) * 60 / spm / 1000 / 4.184 * 4),
        avg_power_w=round(sum(r["power_w"] for r in rows) / number, 1), max_power_w=max(r["power_w"] for r in rows),
        avg_split_500m_s=round(500 * elapsed / distance, 1), best_split_500m_s=min(r["split_500m_s"] for r in rows),
        avg_stroke_rate=round(sum(r["stroke_rate_spm"] for r in rows) / number, 1),
        avg_pulse_bpm=round(sum(r["pulse_bpm"] for r in rows) / number, 1), max_pulse_bpm=max(r["pulse_bpm"] for r in rows),
        heart_source="bluetooth",
        stroke_coach_avg_score=round(sum(r["stroke_coach_score"] or 0 for r in rows) / max(1, sum(1 for r in rows if r["stroke_coach_score"])), 1) if coach else None,
        app_version=APP["app_version"], received_ts=ts(end + timedelta(seconds=60)))
    workouts.append(summary)
    track(session, "Workout Completed" if completed else "Workout Stopped", end,
          dict(workout_type=workout_type, program_name=name, duration_s=summary["duration_s"],
               distance_m=summary["distance_m"], strokes=number, avg_power_w=summary["avg_power_w"]), workout_id)
    return end


def session(start):
    s = dict(visitor_id=uid(), session_id=uid())
    track(s, "Session Started", start, dict(launch="cold"))
    track(s, "Screen Viewed", start + timedelta(seconds=1), dict(screen="home"))
    return s


day = datetime(2026, 12, 10, 18, 0, tzinfo=timezone.utc)

# 1. Just Row with a heart rate monitor
s = session(day)
track(s, "Rower Connected", day + timedelta(seconds=20), dict(connection="usb", device="WaterRower S4"))
track(s, "Heart Rate Connected", day + timedelta(seconds=35), dict(sensor="bluetooth", device="Polar H10"))
track(s, "Just Row Started", day + timedelta(seconds=60))
end = row(s, day + timedelta(seconds=62), "just_row", "Just Row", "free_row", 20, 22, 150)
track(s, "Session Ended", end + timedelta(minutes=2), dict(duration_s=int((end - day).total_seconds()) + 120))

# 2. A program from Claude
day2 = day + timedelta(days=2)
s = session(day2)
track(s, "Claude Program Imported", day2 + timedelta(seconds=30), dict(programs=1, segments=8))
track(s, "Program Viewed", day2 + timedelta(seconds=45), dict(program_name="Claude: 4x4 min", program_type="claude"))
track(s, "Rower Connected", day2 + timedelta(seconds=80), dict(connection="usb", device="WaterRower S4"))
track(s, "Program Selected", day2 + timedelta(seconds=90), dict(program_name="Claude: 4x4 min", program_type="claude", segment_count=8))
end = row(s, day2 + timedelta(seconds=95), "claude", "Claude: 4x4 min", None, 32, 20, 140, segments=8)
track(s, "Session Ended", end + timedelta(minutes=1), dict(duration_s=int((end - day2).total_seconds()) + 60))

# 3. Top rows, then stroke coach, stopped early
day3 = day + timedelta(days=4)
s = session(day3)
track(s, "Top Rows Viewed", day3 + timedelta(seconds=10), dict(rows_shown=10))
track(s, "Rower Connected", day3 + timedelta(seconds=40), dict(connection="usb", device="WaterRower S4"))
track(s, "Rower Connection Lost", day3 + timedelta(seconds=55), dict(connection="usb"))
track(s, "Rower Connected", day3 + timedelta(seconds=70), dict(connection="usb", device="WaterRower S4"))
track(s, "Stroke Coach Started", day3 + timedelta(seconds=80), dict(block_strokes=20))
end = row(s, day3 + timedelta(seconds=82), "stroke_coach", "Stroke Coach", "stroke_coach", 12, 24, 160, coach=True, completed=False)
track(s, "Session Ended", end + timedelta(minutes=1), dict(duration_s=int((end - day3).total_seconds()) + 60))

for name, rows in (("events", events), ("workouts", workouts), ("strokes", strokes)):
    with open(os.path.join(HERE, name + ".ndjson"), "w") as f:
        for r in rows:
            f.write(json.dumps(r, separators=(",", ":")) + "\n")
    print(name, len(rows))
