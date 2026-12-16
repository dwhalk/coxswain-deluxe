package svenmeier.coxswain.rower;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The force on the handle during each drive, estimated from the flywheel.
 * <p>
 * The S4 reports the flywheel's pulses every 25 ms, i.e. its speed, and the start and end of each drive.
 * The paddle is slowed by the water with a drag growing with the square of its speed:
 * <pre>
 *   acceleration = force - drag * speed²
 * </pre>
 * During the recovery nothing pulls, so the drag is measured from how the flywheel slows down. During the
 * drive the force is then {@code acceleration + drag * speed²}. Units are those of the pulses, so a
 * curve tells its shape, not newtons.
 */
public class ForceCurve {

	/**
	 * Milliseconds per pulse count from the S4.
	 */
	public static final long SAMPLE = 25;

	/**
	 * Points of each curve, evenly over the drive.
	 */
	public static final int POINTS = 32;

	/**
	 * Drives longer than this are not strokes.
	 */
	private static final long MAX_DRIVE = 3000;

	/**
	 * Drag assumed until measured: a typical value for pulses per sample.
	 */
	private static final float DEFAULT_DRAG = 0.0007f;

	/**
	 * Centimeters per pulse: the S4 counts 35 cm per 32 pulses.
	 */
	public static final float CM_PER_PULSE = 35f / 32f;

	/**
	 * Milliseconds without pulses after which the stream counts as interrupted.
	 */
	private static final long GAP = 400;

	/**
	 * Milliseconds of pulses for the speed when strokes stop.
	 */
	private static final long WINDOW = 2000;

	/**
	 * Pulses within {@link #WINDOW} to trust them for the speed.
	 */
	private static final int STREAMING = 20;

	private static volatile ForceCurve current;

	/**
	 * Time of the pulses as sent by the S4: every {@link #SAMPLE} ms, while messages may arrive in bursts.
	 */
	private long clock;

	private long lastArrival;

	/**
	 * The pulses of the last seconds, for the speed.
	 */
	private final java.util.ArrayDeque<long[]> recent = new java.util.ArrayDeque<>();

	private long cyclePulses;

	private long cycleStart;

	private int strokeSpeed = -1;

	private long strokeCycle;

	private final List<long[]> samples = new ArrayList<>();

	private boolean driving;

	private long driveStart;

	private long driveEnd;

	private float drag = DEFAULT_DRAG;

	private boolean dragMeasured;

	private volatile float[][] curves = new float[0][];

	private volatile int count;

	/**
	 * The curves of the rower currently connected, if any.
	 */
	public static ForceCurve get() {
		return current;
	}

	public static void set(ForceCurve curve) {
		current = curve;
	}

	/**
	 * Flywheel pulses counted in the last {@link #SAMPLE} milliseconds.
	 */
	public synchronized void onPulses(int pulses, long arrival) {
		long time;
		if (lastArrival == 0 || arrival - lastArrival > GAP) {
			time = arrival;
		} else {
			// the S4 sends every 25 ms, follow the arrival only slowly, it may be delayed in bursts
			time = clock + SAMPLE;
			time += (arrival - time) / 50;
			time = Math.max(time, clock + 1);
		}
		clock = time;
		lastArrival = arrival;

		recent.addLast(new long[]{time, pulses});
		while (recent.size() > 1 && time - recent.peekFirst()[0] > WINDOW) {
			recent.removeFirst();
		}
		cyclePulses += pulses;

		samples.add(new long[]{time, pulses});

		if (driving && time - driveStart > MAX_DRIVE) {
			driving = false;
			samples.clear();
		}

		// keep the last recovery and the current drive only
		while (samples.size() > 400) {
			samples.remove(0);
		}
	}

	/**
	 * The drive starts.
	 */
	public synchronized void onStrokeStart(long arrival) {
		long time = streamTime(arrival);

		if (cycleStart > 0) {
			long cycle = time - cycleStart;
			if (cycle >= 1000 && cycle <= 10000) {
				strokeSpeed = Math.round(cyclePulses * CM_PER_PULSE * 1000 / cycle);
				strokeCycle = cycle;
			}
		}
		cycleStart = time;
		cyclePulses = 0;

		if (driveEnd > 0) {
			measureDrag(driveEnd, time);
		}

		driving = true;
		driveStart = time;

		// keep what is needed to smooth the start
		while (samples.size() > 3) {
			samples.remove(0);
		}
	}

	/**
	 * The drive ends, the recovery starts.
	 */
	public synchronized void onStrokeEnd(long arrival) {
		long time = streamTime(arrival);
		driveEnd = time;
		if (!driving) {
			return;
		}
		driving = false;

		float[] curve = curve(driveStart, time);
		if (curve != null) {
			float[][] all = curves;
			float[][] next = new float[Math.min(all.length + 1, 3)][];
			next[0] = curve;
			System.arraycopy(all, 0, next, 1, next.length - 1);
			curves = next;
			count++;
		}
	}

	/**
	 * The time of an event in the stream of pulses: right after the last pulses.
	 */
	private long streamTime(long arrival) {
		if (lastArrival > 0 && arrival - lastArrival <= GAP) {
			return clock;
		}
		return arrival;
	}

	/**
	 * The speed in cm per second: over the last whole stroke, from catch to catch, or over the last
	 * seconds when strokes stopped; {@code -1} if the S4 sends no pulses.
	 *
	 * @param arrival now
	 */
	public synchronized int getSpeed(long arrival) {
		if (lastArrival == 0 || arrival - lastArrival > GAP || recent.size() < STREAMING) {
			// not streaming pulses (or the flywheel stopped): leave the speed to the S4
			return -1;
		}

		if (strokeSpeed >= 0 && clock - cycleStart <= Math.max(strokeCycle * 3 / 2, 2500)) {
			return strokeSpeed;
		}

		// no stroke for a while, how fast the flywheel still goes
		if (recent.size() < 2) {
			return 0;
		}
		long pulses = 0;
		for (long[] sample : recent) {
			pulses += sample[1];
		}
		long span = recent.peekLast()[0] - recent.peekFirst()[0] + SAMPLE;
		return Math.round(pulses * CM_PER_PULSE * 1000 / span);
	}

	public synchronized void reset() {
		strokeSpeed = -1;
		cycleStart = 0;
		cyclePulses = 0;
		recent.clear();
		samples.clear();
		driving = false;
		driveEnd = 0;
		curves = new float[0][];
		count++;
	}

	/**
	 * How many curves were made so far, to notice a new one.
	 */
	public int getCount() {
		return count;
	}

	/**
	 * The latest curves, newest first: {@link #POINTS} values each, the force over the drive.
	 */
	public float[][] getCurves() {
		return curves;
	}

	/**
	 * The drag in use, measured from the recoveries.
	 */
	public synchronized float getDrag() {
		return drag;
	}

	/**
	 * Flywheel speeds in pulses per sample between two times, smoothed, with their times.
	 */
	private List<float[]> speeds(long from, long to) {
		List<float[]> speeds = new ArrayList<>();
		for (int s = 0; s < samples.size(); s++) {
			long time = samples.get(s)[0];
			if (time < from - 3 * SAMPLE || time > to + 3 * SAMPLE) {
				continue;
			}
			// average with the neighbours, against the counting steps
			float sum = 0;
			int n = 0;
			for (int d = -1; d <= 1; d++) {
				int i = s + d;
				if (i >= 0 && i < samples.size() && Math.abs(samples.get(i)[0] - time) <= 2 * SAMPLE) {
					sum += samples.get(i)[1];
					n++;
				}
			}
			speeds.add(new float[]{time, sum / n});
		}
		return speeds;
	}

	/**
	 * Acceleration in pulses per sample per sample at a speed: the slope of the speeds around it.
	 */
	private static float acceleration(List<float[]> speeds, int s) {
		int from = Math.max(s - 2, 0);
		int to = Math.min(s + 2, speeds.size() - 1);

		// least squares slope
		float mt = 0, mv = 0;
		for (int i = from; i <= to; i++) {
			mt += speeds.get(i)[0] / SAMPLE;
			mv += speeds.get(i)[1];
		}
		int n = to - from + 1;
		mt /= n;
		mv /= n;
		float tv = 0, tt = 0;
		for (int i = from; i <= to; i++) {
			float t = speeds.get(i)[0] / SAMPLE - mt;
			tv += t * (speeds.get(i)[1] - mv);
			tt += t * t;
		}
		return tt == 0 ? 0 : tv / tt;
	}

	private void measureDrag(long from, long to) {
		List<float[]> speeds = speeds(from, to);

		List<Float> drags = new ArrayList<>();
		for (int s = 1; s < speeds.size() - 1; s++) {
			float speed = speeds.get(s)[1];
			if (speed < 4) {
				// too slow, too coarse
				continue;
			}
			float deceleration = -acceleration(speeds, s);
			if (deceleration > 0) {
				drags.add(deceleration / (speed * speed));
			}
		}
		if (drags.size() < 4) {
			return;
		}

		float[] sorted = new float[drags.size()];
		for (int d = 0; d < sorted.length; d++) {
			sorted[d] = drags.get(d);
		}
		Arrays.sort(sorted);
		float median = sorted[sorted.length / 2];

		drag = dragMeasured ? drag * 0.7f + median * 0.3f : median;
		dragMeasured = true;
	}

	private float[] curve(long from, long to) {
		if (to - from < 4 * SAMPLE) {
			return null;
		}

		List<float[]> speeds = speeds(from, to);
		if (speeds.size() < 4) {
			return null;
		}

		// force at each sample
		float[] times = new float[speeds.size()];
		float[] forces = new float[speeds.size()];
		for (int s = 0; s < speeds.size(); s++) {
			float speed = speeds.get(s)[1];
			times[s] = speeds.get(s)[0];
			forces[s] = Math.max(0, acceleration(speeds, s) + drag * speed * speed);
		}

		// evenly over the drive, starting and ending at nothing
		float[] curve = new float[POINTS];
		for (int p = 1; p < POINTS - 1; p++) {
			float time = from + (to - from) * p / (float) (POINTS - 1);
			curve[p] = interpolate(times, forces, time);
		}

		// soften the counting noise of single pulses
		for (int pass = 0; pass < 2; pass++) {
			float[] soft = new float[POINTS];
			for (int p = 1; p < POINTS - 1; p++) {
				soft[p] = (curve[p - 1] + 2 * curve[p] + curve[p + 1]) / 4;
			}
			curve = soft;
		}
		return curve;
	}

	private static float interpolate(float[] times, float[] values, float time) {
		if (time <= times[0]) {
			return values[0];
		}
		for (int i = 1; i < times.length; i++) {
			if (time <= times[i]) {
				float f = (time - times[i - 1]) / (times[i] - times[i - 1]);
				return values[i - 1] + (values[i] - values[i - 1]) * f;
			}
		}
		return values[values.length - 1];
	}
}
