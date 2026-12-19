package svenmeier.coxswain.analytics;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import svenmeier.coxswain.Diagnostics;
import svenmeier.coxswain.gym.Measurement;
import svenmeier.coxswain.gym.Segment;
import svenmeier.coxswain.gym.StrokeCoach;
import svenmeier.coxswain.gym.Workout;
import svenmeier.coxswain.view.BindingView;

/**
 * Records one rowing session: its events, a row per stroke and the summary at the end.
 */
public class RowRecorder {

	/**
	 * Strokes recorded at most for one measurement, e.g. after a jump of the stroke count.
	 */
	static final int MAX_STROKES_PER_MEASUREMENT = 5;

	public static class Info {

		/**
		 * just_row | preset | custom | claude | stroke_coach | repeat | challenge
		 */
		public String workoutType;

		public String programName;

		public String programPreset;

		public int segmentCount;

		/**
		 * No target to reach, stopping is the normal end.
		 */
		public boolean openEnded;

		public String source = "s4_usb";
	}

	private final Analytics analytics;

	public final String workoutId;

	private final Info info;

	private final long start;

	private final String sessionId;

	private boolean stopped;

	private int lastStrokes;

	private int lastCurveCount = -1;

	private int lastCoachCount = -1;

	private boolean coachCalibrating = true;

	private int coachBlocks;

	// totals of the workout
	private int strokes;
	private long powerSum;
	private int powerMax;
	private float splitBest = Float.MAX_VALUE;
	private long rateSum;
	private long pulseSum;
	private int pulseCount;
	private int pulseMax;
	private float coachScoreSum;
	private int coachScoreCount;

	// totals of the segment
	private int segmentIndex;
	private long segmentStart;
	private int segmentStartDistance;
	private int segmentStrokes;
	private long segmentPowerSum;
	private int segmentJudged;
	private int segmentOk;

	RowRecorder(Analytics analytics, String workoutId, Info info, long start) {
		this.analytics = analytics;
		this.workoutId = workoutId;
		this.info = info;
		this.start = start;
		this.sessionId = analytics.getSessionId();

		this.segmentStart = start;

		analytics.track("Workout Started", Analytics.props(
				"workout_type", info.workoutType,
				"program_name", info.programName,
				"program_preset", info.programPreset,
				"segment_count", info.segmentCount));
	}

	/**
	 * A segment starts.
	 */
	public synchronized void segmentStarted(int index, Segment segment, Measurement measurement) {
		if (stopped) {
			return;
		}
		segmentIndex = index;
		segmentStart = Analytics.clock.now();
		segmentStartDistance = measurement == null ? 0 : measurement.getDistance();
		segmentStrokes = 0;
		segmentPowerSum = 0;
		segmentJudged = 0;
		segmentOk = 0;

		analytics.track("Segment Started", Analytics.props(
				"segment_index", index,
				"target", target(segment),
				"limit", limit(segment),
				"difficulty", segment.difficulty.get() == null ? null : segment.difficulty.get().name().toLowerCase()));
	}

	/**
	 * The current segment is done.
	 */
	public synchronized void segmentCompleted(Measurement measurement) {
		if (stopped) {
			return;
		}
		long now = Analytics.clock.now();
		analytics.track("Segment Completed", Analytics.props(
				"segment_index", segmentIndex,
				"duration_s", (now - segmentStart) / 1000,
				"distance_m", measurement.getDistance() - segmentStartDistance,
				"avg_power_w", segmentStrokes == 0 ? null : Double.valueOf(round1(segmentPowerSum / (double) segmentStrokes)),
				"on_target_share", segmentJudged == 0 ? null : Double.valueOf(round2(segmentOk / (double) segmentJudged))));
	}

	/**
	 * A new measurement: record a row for each new stroke.
	 */
	public synchronized void onMeasured(Measurement measurement, Segment segment, StrokeCoach coach, float[] curve, int curveCount) {
		if (stopped) {
			return;
		}

		coach(coach);

		int count = measurement.getStrokes();
		if (count < lastStrokes) {
			// the rower was reset
			lastStrokes = count;
			return;
		}
		if (count == lastStrokes) {
			return;
		}

		int from = Math.max(lastStrokes + 1, count - MAX_STROKES_PER_MEASUREMENT + 1);
		lastStrokes = count;

		boolean newCurve = curve != null && curveCount != lastCurveCount;
		lastCurveCount = curveCount;

		Integer coachScore = null;
		if (coach != null && coach.getCount() != lastCoachCount) {
			lastCoachCount = coach.getCount();
			if (!coach.isCalibrating() && coach.getLastScore() >= 0) {
				coachScore = coach.getLastScore();
			}
		}

		for (int number = from; number <= count; number++) {
			stroke(number, measurement, segment, newCurve && number == count ? curve : null, number == count ? coachScore : null);
		}
	}

	private void stroke(int number, Measurement measurement, Segment segment, float[] curve, Integer coachScore) {
		long now = Analytics.clock.now();

		int power = measurement.getPower();
		int rate = measurement.getStrokeRate();
		int speed = measurement.getSpeed();
		int pulse = measurement.getPulse();
		Float split = speed > 0 ? 50000f / speed : null;

		Integer targetRate = positive(segment == null ? null : segment.strokeRate.get());
		Integer targetSpeed = positive(segment == null ? null : segment.speed.get());
		Integer targetPower = positive(segment == null ? null : segment.power.get());
		Float targetSplit = targetSpeed == null ? null : 50000f / targetSpeed;

		String onTarget = null;
		if (targetRate != null) {
			onTarget = judge(rate, targetRate, BindingView.STROKE_RATE_TOLERANCE);
		} else if (targetSplit != null) {
			// a slower split is a higher number of seconds, so compare reversed
			onTarget = split == null ? "low" : judge(Math.round(targetSplit), Math.round(split), BindingView.SPLIT_TOLERANCE);
		} else if (targetPower != null) {
			onTarget = judge(power, targetPower, Math.max(1, targetPower * BindingView.POWER_TOLERANCE_PERCENT / 100));
		}

		strokes++;
		powerSum += power;
		powerMax = Math.max(powerMax, power);
		if (split != null) {
			splitBest = Math.min(splitBest, split);
		}
		rateSum += rate;
		if (pulse > 0) {
			pulseSum += pulse;
			pulseCount++;
			pulseMax = Math.max(pulseMax, pulse);
		}
		if (coachScore != null) {
			coachScoreSum += coachScore;
			coachScoreCount++;
		}
		segmentStrokes++;
		segmentPowerSum += power;
		if (onTarget != null) {
			segmentJudged++;
			if ("ok".equals(onTarget)) {
				segmentOk++;
			}
		}

		try {
			JSONObject row = new JSONObject();
			row.put("workout_id", workoutId);
			row.put("stroke_number", number);
			row.put("stroke_ts", Analytics.timestamp(now));
			row.put("anonymous_id", analytics.getAnonymousId());
			row.put("session_id", sessionId);
			row.put("elapsed_s", round2((now - start) / 1000f));
			row.put("distance_m", measurement.getDistance());
			row.put("power_w", power);
			row.put("stroke_rate_spm", rate);
			row.put("split_500m_s", split == null ? JSONObject.NULL : round1(split));
			row.put("speed_mps", round2(speed / 100f));
			row.put("pulse_bpm", pulse > 0 ? pulse : JSONObject.NULL);
			row.put("stroke_ratio", measurement.getStrokeRatio() > 0 ? round2(measurement.getStrokeRatio() / 10f) : JSONObject.NULL);
			row.put("drive_ms", JSONObject.NULL);
			row.put("recovery_ms", JSONObject.NULL);
			row.put("segment_index", segmentIndex);
			row.put("target_stroke_rate", targetRate == null ? JSONObject.NULL : targetRate);
			row.put("target_split_500m_s", targetSplit == null ? JSONObject.NULL : round1(targetSplit));
			row.put("target_power_w", targetPower == null ? JSONObject.NULL : targetPower);
			row.put("on_target", onTarget == null ? JSONObject.NULL : onTarget);
			row.put("stroke_coach_score", coachScore == null ? JSONObject.NULL : coachScore);
			if (curve != null && curve.length > 0) {
				JSONArray samples = new JSONArray();
				double peak = 0;
				for (float sample : curve) {
					samples.put(round2(sample));
					peak = Math.max(peak, sample);
				}
				row.put("peak_force", round2(peak));
				row.put("force_curve", samples);
			} else {
				row.put("peak_force", JSONObject.NULL);
				row.put("force_curve", new JSONArray());
			}

			analytics.enqueue(AnalyticsQueue.STROKES, row, now);
		} catch (JSONException ex) {
			Diagnostics.log("analytics stroke failed", ex);
		}
	}

	private void coach(StrokeCoach coach) {
		if (coach == null) {
			return;
		}

		if (coachCalibrating && !coach.isCalibrating()) {
			coachCalibrating = false;
			StrokeCoach.Stroke ideal = coach.getIdeal();
			if (ideal != null) {
				analytics.track("Stroke Coach Calibrated", Analytics.props(
						"ideal_power_w", Math.round(ideal.power),
						"ideal_rate_spm", Math.round(ideal.rate),
						"ideal_length_m", round2(ideal.length)));
			}
		}

		if (coach.getBlocks() > coachBlocks) {
			coachBlocks = coach.getBlocks();

			String weakest = null;
			float[] stages = coach.getLastStages();
			if (stages != null && stages.length == StrokeCoach.Stage.values().length) {
				int min = 0;
				for (int s = 1; s < stages.length; s++) {
					if (stages[s] < stages[min]) {
						min = s;
					}
				}
				weakest = StrokeCoach.Stage.values()[min].name().toLowerCase();
			}

			analytics.track("Stroke Coach Block Completed", Analytics.props(
					"block_number", coachBlocks,
					"block_strokes", coach.getBlock(),
					"score", coach.getLastBlock(),
					"weakest_stage", weakest,
					"tip", coach.getLastTip() == null ? null : coach.getLastTip().name().toLowerCase()));
		}
	}

	/**
	 * The workout ended.
	 *
	 * @param workout   the workout, {@code null} if it was never stored
	 * @param completed all segments done
	 */
	public void stop(Workout workout, boolean completed) {
		stop(workout, completed, 0);
	}

	public synchronized void stop(Workout workout, boolean completed, int averagePower) {
		if (stopped) {
			return;
		}
		stopped = true;

		long now = Analytics.clock.now();
		boolean done = completed || info.openEnded;

		int duration = workout == null ? (int) ((now - start) / 1000) : workout.duration.get();
		int distance = workout == null ? 0 : workout.distance.get();
		int workoutStrokes = workout == null ? strokes : workout.strokes.get();
		int energy = workout == null ? 0 : workout.energy.get();
		Double avgPower = averagePower > 0 ? Double.valueOf(averagePower) : (strokes == 0 ? null : Double.valueOf(round1(powerSum / (double) strokes)));

		analytics.track(done ? "Workout Completed" : "Workout Stopped", Analytics.props(
				"workout_type", info.workoutType,
				"program_name", info.programName,
				"duration_s", duration,
				"distance_m", distance,
				"strokes", workoutStrokes,
				"avg_power_w", avgPower));

		if (workout != null && (duration > 0 || distance > 0)) {
			try {
				JSONObject row = new JSONObject();
				row.put("workout_id", workoutId);
				row.put("anonymous_id", analytics.getAnonymousId());
				row.put("session_id", sessionId);
				row.put("start_ts", Analytics.timestamp(start));
				row.put("end_ts", Analytics.timestamp(now));
				row.put("workout_type", info.workoutType);
				row.put("program_name", info.programName == null ? JSONObject.NULL : info.programName);
				row.put("program_preset", info.programPreset == null ? JSONObject.NULL : info.programPreset);
				row.put("segment_count", info.segmentCount);
				row.put("completed", done);
				row.put("source", info.source);
				row.put("duration_s", duration);
				row.put("distance_m", distance);
				row.put("strokes", workoutStrokes);
				row.put("energy_kcal", energy);
				row.put("avg_power_w", avgPower == null ? JSONObject.NULL : avgPower);
				row.put("max_power_w", strokes == 0 ? JSONObject.NULL : powerMax);
				row.put("avg_split_500m_s", distance > 0 ? round1(500f * duration / distance) : JSONObject.NULL);
				row.put("best_split_500m_s", splitBest == Float.MAX_VALUE ? JSONObject.NULL : round1(splitBest));
				row.put("avg_stroke_rate", strokes == 0 ? JSONObject.NULL : round1(rateSum / (float) strokes));
				row.put("avg_pulse_bpm", pulseCount == 0 ? JSONObject.NULL : round1(pulseSum / (float) pulseCount));
				row.put("max_pulse_bpm", pulseCount == 0 ? JSONObject.NULL : pulseMax);
				String heart = analytics.getPulseSource();
				row.put("heart_source", pulseCount == 0 ? "none" : (heart == null ? "rower" : ("rower".equals(heart) ? "rower" : "bluetooth")));
				row.put("stroke_coach_avg_score", coachScoreCount == 0 ? JSONObject.NULL : round1(coachScoreSum / coachScoreCount));
				row.put("app_version", svenmeier.coxswain.BuildConfig.VERSION_NAME);

				analytics.enqueue(AnalyticsQueue.WORKOUTS, row, now);
			} catch (JSONException ex) {
				Diagnostics.log("analytics workout failed", ex);
			}
		}

		analytics.endWorkout(this);
		analytics.workoutEnded();
	}

	public synchronized int getStrokes() {
		return strokes;
	}

	static String judge(int value, int target, int tolerance) {
		if (value < target - tolerance) {
			return "low";
		} else if (value > target + tolerance) {
			return "high";
		}
		return "ok";
	}

	static String target(Segment segment) {
		if (positive(segment.distance.get()) != null) {
			return segment.distance.get() + " m";
		} else if (positive(segment.duration.get()) != null) {
			return segment.duration.get() + " s";
		} else if (positive(segment.strokes.get()) != null) {
			return segment.strokes.get() + " strokes";
		} else if (positive(segment.energy.get()) != null) {
			return segment.energy.get() + " kcal";
		}
		return null;
	}

	static String limit(Segment segment) {
		if (positive(segment.strokeRate.get()) != null) {
			return segment.strokeRate.get() + " spm";
		} else if (positive(segment.speed.get()) != null) {
			int seconds = Math.round(50000f / segment.speed.get());
			return String.format(java.util.Locale.US, "%d:%02d /500m", seconds / 60, seconds % 60);
		} else if (positive(segment.power.get()) != null) {
			return segment.power.get() + " W";
		} else if (positive(segment.pulse.get()) != null) {
			return segment.pulse.get() + " bpm";
		}
		return null;
	}

	private static Integer positive(Integer value) {
		return value != null && value > 0 ? value : null;
	}

	static double round1(double value) {
		return Math.round(value * 10) / 10d;
	}

	static double round2(double value) {
		return Math.round(value * 100) / 100d;
	}
}
