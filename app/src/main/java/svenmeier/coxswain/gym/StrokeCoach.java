package svenmeier.coxswain.gym;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Stroke coach: finds the rower's ideal stroke, then scores every stroke against it, in blocks of strokes.
 * <p>
 * The ideal is calibrated at the start: the first {@link #WARMUP} strokes are skipped, of the next
 * {@link #CALIBRATION} the stronger half makes the ideal - a strong stroke that the rower can repeat.
 * <p>
 * It is calibrated again when needed:
 * <ul>
 * <li>a block clearly stronger and as long as the ideal raises it to that block's stronger half,</li>
 * <li>{@link #MISSES} blocks in a row far off mean the ideal does not fit today, it is calibrated afresh.</li>
 * </ul>
 */
public class StrokeCoach {

	public static final int[] BLOCKS = {10, 20, 30, 40, 50};

	public static final int DEFAULT_BLOCK = 20;

	/**
	 * Strokes to get going, not used for the ideal.
	 */
	public static final int WARMUP = 5;

	/**
	 * Strokes the ideal is calibrated from.
	 */
	public static final int CALIBRATION = 15;

	/**
	 * Block score below which a block missed the ideal.
	 */
	public static final int MISS = 50;

	/**
	 * Missed blocks in a row before calibrating afresh.
	 */
	public static final int MISSES = 3;

	/**
	 * Power above the ideal of a whole block that raises the ideal.
	 */
	public static final float RAISE = 1.08f;

	private static volatile StrokeCoach current;

	public static StrokeCoach get() {
		return current;
	}

	public static void set(StrokeCoach coach) {
		current = coach;
	}

	public enum Event {
		/**
		 * Nothing to tell.
		 */
		NONE,
		/**
		 * The ideal is calibrated.
		 */
		CALIBRATED,
		/**
		 * A block of strokes is done, see {@link #getLastBlock()}.
		 */
		BLOCK,
		/**
		 * A block was stronger than the ideal: the ideal is raised.
		 */
		RAISED,
		/**
		 * Too far off for too long: calibrating afresh.
		 */
		RECALIBRATING
	}

	/**
	 * Stages of the drive, as parts of the force curve.
	 */
	public enum Stage {
		CATCH(0f, 0.15f),
		LEGS(0.15f, 0.5f),
		BODY(0.5f, 0.75f),
		FINISH(0.75f, 1f);

		public final float from;

		public final float to;

		Stage(float from, float to) {
			this.from = from;
			this.to = to;
		}

		/**
		 * The average force of this stage.
		 */
		public float force(float[] curve) {
			int first = Math.round(from * (curve.length - 1));
			int last = Math.round(to * (curve.length - 1));
			float sum = 0;
			for (int p = first; p <= last; p++) {
				sum += curve[p];
			}
			return sum / (last - first + 1);
		}
	}

	/**
	 * What to work on.
	 */
	public enum Tip {
		CATCH, LEGS, BODY, FINISH, LATE_PEAK, RUSHING, SHORT, POWER
	}

	/**
	 * A stage below this part of the ideal is worth a tip.
	 */
	public static final float WEAK_STAGE = 0.9f;

	/**
	 * A block scoring at least this needs no tip.
	 */
	public static final int NO_TIP = 90;

	/**
	 * One stroke.
	 */
	public static class Stroke {
		/**
		 * watts
		 */
		public final float power;
		/**
		 * strokes per minute
		 */
		public final float rate;
		/**
		 * meters per stroke
		 */
		public final float length;
		/**
		 * force over the drive or {@code null}
		 */
		public final float[] curve;

		public Stroke(float power, float rate, float length, float[] curve) {
			this.power = power;
			this.rate = rate;
			this.length = length;
			this.curve = curve;
		}
	}

	private final int block;

	private final List<Stroke> calibrating = new ArrayList<>();

	private int warmup = WARMUP;

	private Stroke ideal;

	private final List<Stroke> blockStrokes = new ArrayList<>();

	private int blockSum;

	private int blocks;

	private int lastBlock = -1;

	private int bestBlock = -1;

	private int misses;

	private int lastScore = -1;

	private float[] lastStages;

	private Tip lastTip;

	private Stroke lastStroke;

	private int count;

	private Event pending = Event.NONE;

	// following measurements
	private int strokes = -1;

	private float[] latestCurve;

	private int curveCount = -1;

	private boolean curveUsed;

	public StrokeCoach(int block) {
		this.block = Math.max(1, block);
	}

	public int getBlock() {
		return block;
	}

	public boolean isCalibrating() {
		return ideal == null;
	}

	/**
	 * Strokes counted towards the calibration, including the warmup.
	 */
	public int getCalibrated() {
		return (WARMUP - warmup) + calibrating.size();
	}

	public int getCalibrationTotal() {
		return WARMUP + CALIBRATION;
	}

	public Stroke getIdeal() {
		return ideal;
	}

	public Stroke getLastStroke() {
		return lastStroke;
	}

	/**
	 * Score of the last stroke against the ideal, 0 to 100, or -1.
	 */
	public int getLastScore() {
		return lastScore;
	}

	/**
	 * Force of each {@link Stage} of the last stroke against the ideal, 1 for equal, or {@code null}.
	 */
	public float[] getLastStages() {
		return lastStages;
	}

	/**
	 * What to work on after the last block, or {@code null}.
	 */
	public Tip getLastTip() {
		return lastTip;
	}

	/**
	 * Strokes done in the current block.
	 */
	public int getInBlock() {
		return blockStrokes.size();
	}

	/**
	 * Average score of the current block so far, or -1.
	 */
	public int getBlockAverage() {
		return blockStrokes.isEmpty() ? -1 : Math.round(blockSum / (float) blockStrokes.size());
	}

	/**
	 * Blocks done.
	 */
	public int getBlocks() {
		return blocks;
	}

	public int getLastBlock() {
		return lastBlock;
	}

	public int getBestBlock() {
		return bestBlock;
	}

	/**
	 * Changes with every stroke, for views to notice.
	 */
	public int getCount() {
		return count;
	}

	/**
	 * Take the latest event, once.
	 */
	public synchronized Event take() {
		Event event = pending;
		pending = Event.NONE;
		return event;
	}

	/**
	 * Follow measurements: each new stroke is scored.
	 */
	public synchronized void onMeasured(Measurement measurement, float[] curve, int curves) {
		if (curves != curveCount) {
			curveCount = curves;
			latestCurve = curve;
			curveUsed = false;
		}

		int now = measurement.getStrokes();
		if (strokes < 0 || now < strokes) {
			strokes = now;
			return;
		}
		if (now == strokes) {
			return;
		}
		strokes = now;

		int rate = measurement.getStrokeRate();
		int speed = measurement.getSpeed();
		if (rate <= 0 || speed <= 0) {
			return;
		}

		float[] shape = null;
		if (latestCurve != null && curveUsed == false) {
			shape = latestCurve;
			curveUsed = true;
		}

		Event event = onStroke(new Stroke(measurement.getPower(), rate, (speed / 100f) * 60f / rate, shape));
		if (event != Event.NONE) {
			pending = event;
		}
	}

	/**
	 * A new stroke.
	 */
	public synchronized Event onStroke(Stroke stroke) {
		count++;
		lastStroke = stroke;

		if (ideal == null) {
			lastScore = -1;
			if (warmup > 0) {
				warmup--;
				return Event.NONE;
			}

			calibrating.add(stroke);
			if (calibrating.size() < CALIBRATION) {
				return Event.NONE;
			}

			ideal = stronger(calibrating);
			calibrating.clear();
			startBlock();
			return Event.CALIBRATED;
		}

		int score = score(stroke, ideal);
		lastScore = score;
		lastStages = stages(stroke, ideal);
		blockStrokes.add(stroke);
		blockSum += score;

		if (blockStrokes.size() < block) {
			return Event.NONE;
		}

		blocks++;
		lastBlock = getBlockAverage();
		bestBlock = Math.max(bestBlock, lastBlock);
		lastTip = lastBlock >= NO_TIP ? null : tip(blockStrokes, ideal);

		Event event = Event.BLOCK;
		if (average(blockStrokes, false) > ideal.power * RAISE && average(blockStrokes, true) >= ideal.length * 0.98f) {
			Stroke stronger = stronger(blockStrokes);
			if (stronger.power > ideal.power) {
				ideal = stronger;
				event = Event.RAISED;
			}
			misses = 0;
		} else if (lastBlock < MISS) {
			misses++;
			if (misses >= MISSES) {
				misses = 0;
				ideal = null;
				warmup = 0;
				event = Event.RECALIBRATING;
			}
		} else {
			misses = 0;
		}

		startBlock();
		return event;
	}

	private void startBlock() {
		blockStrokes.clear();
		blockSum = 0;
	}

	private static float average(List<Stroke> strokes, boolean length) {
		float sum = 0;
		for (Stroke stroke : strokes) {
			sum += length ? stroke.length : stroke.power;
		}
		return sum / strokes.size();
	}

	/**
	 * The stronger half of the strokes, averaged.
	 */
	static Stroke stronger(List<Stroke> strokes) {
		List<Stroke> sorted = new ArrayList<>(strokes);
		Collections.sort(sorted, new Comparator<Stroke>() {
			@Override
			public int compare(Stroke a, Stroke b) {
				return Float.compare(b.power, a.power);
			}
		});

		int n = Math.max(1, (sorted.size() + 1) / 2);
		float power = 0, rate = 0, length = 0;
		float[] curve = null;
		int curves = 0;
		for (int s = 0; s < n; s++) {
			Stroke stroke = sorted.get(s);
			power += stroke.power;
			rate += stroke.rate;
			length += stroke.length;
			if (stroke.curve != null) {
				if (curve == null) {
					curve = new float[stroke.curve.length];
				}
				if (stroke.curve.length == curve.length) {
					for (int p = 0; p < curve.length; p++) {
						curve[p] += stroke.curve[p];
					}
					curves++;
				}
			}
		}
		if (curve != null) {
			for (int p = 0; p < curve.length; p++) {
				curve[p] /= curves;
			}
		}
		return new Stroke(power / n, rate / n, length / n, curve);
	}

	/**
	 * Force of each stage against the ideal, or {@code null} without curves.
	 */
	public static float[] stages(Stroke stroke, Stroke ideal) {
		if (stroke.curve == null || ideal.curve == null || stroke.curve.length != ideal.curve.length) {
			return null;
		}

		Stage[] stages = Stage.values();
		float[] ratios = new float[stages.length];
		for (int s = 0; s < stages.length; s++) {
			float wanted = stages[s].force(ideal.curve);
			ratios[s] = wanted > 0 ? stages[s].force(stroke.curve) / wanted : 1;
		}
		return ratios;
	}

	private static int peak(float[] curve) {
		int peak = 0;
		for (int p = 1; p < curve.length; p++) {
			if (curve[p] > curve[peak]) {
				peak = p;
			}
		}
		return peak;
	}

	/**
	 * What a block of strokes should work on most, or {@code null}.
	 */
	public static Tip tip(List<Stroke> strokes, Stroke ideal) {
		if (strokes.isEmpty()) {
			return null;
		}

		float rate = 0, length = 0, power = 0;
		Stage[] stages = Stage.values();
		float[] ratios = new float[stages.length];
		int curves = 0;
		float late = 0;
		for (Stroke stroke : strokes) {
			rate += stroke.rate;
			length += stroke.length;
			power += stroke.power;

			float[] stage = stages(stroke, ideal);
			if (stage != null) {
				for (int s = 0; s < ratios.length; s++) {
					ratios[s] += stage[s];
				}
				late += (peak(stroke.curve) - peak(ideal.curve)) / (float) (ideal.curve.length - 1);
				curves++;
			}
		}
		rate /= strokes.size();
		length /= strokes.size();
		power /= strokes.size();

		if (rate > ideal.rate + 2 && length < ideal.length * 0.95f) {
			return Tip.RUSHING;
		}

		if (curves > 0) {
			int weakest = 0;
			for (int s = 0; s < ratios.length; s++) {
				ratios[s] /= curves;
				if (ratios[s] < ratios[weakest]) {
					weakest = s;
				}
			}
			if (ratios[weakest] < WEAK_STAGE) {
				return Tip.values()[weakest];
			}
			if (late / curves > 0.1f) {
				return Tip.LATE_PEAK;
			}
		}

		if (length < ideal.length * 0.93f) {
			return Tip.SHORT;
		}
		if (power < ideal.power * 0.9f) {
			return Tip.POWER;
		}
		return null;
	}

	/**
	 * How close a stroke is to the ideal, 0 to 100.
	 */
	public static int score(Stroke stroke, Stroke ideal) {
		float sum = 0;
		float weights = 0;

		sum += 0.40f * close(stroke.power, ideal.power, 0.25f);
		weights += 0.40f;

		sum += 0.25f * close(stroke.length, ideal.length, 0.15f);
		weights += 0.25f;

		sum += 0.15f * Math.max(0, 1 - Math.abs(stroke.rate - ideal.rate) / 4f);
		weights += 0.15f;

		if (stroke.curve != null && ideal.curve != null && stroke.curve.length == ideal.curve.length) {
			float r = correlation(stroke.curve, ideal.curve);
			sum += 0.20f * Math.max(0, Math.min(1, (r - 0.5f) / 0.45f));
			weights += 0.20f;
		}

		return Math.round(100 * sum / weights);
	}

	/**
	 * 1 for the ideal, 0 at the tolerance (relative to the ideal) or beyond.
	 */
	private static float close(float value, float ideal, float tolerance) {
		if (ideal <= 0) {
			return 0;
		}
		return Math.max(0, 1 - Math.abs(value - ideal) / (ideal * tolerance));
	}

	static float correlation(float[] a, float[] b) {
		int n = a.length;
		float ma = 0, mb = 0;
		for (int i = 0; i < n; i++) {
			ma += a[i];
			mb += b[i];
		}
		ma /= n;
		mb /= n;
		float ab = 0, aa = 0, bb = 0;
		for (int i = 0; i < n; i++) {
			ab += (a[i] - ma) * (b[i] - mb);
			aa += (a[i] - ma) * (a[i] - ma);
			bb += (b[i] - mb) * (b[i] - mb);
		}
		if (aa <= 0 || bb <= 0) {
			return 0;
		}
		return (float) (ab / Math.sqrt(aa * bb));
	}
}
