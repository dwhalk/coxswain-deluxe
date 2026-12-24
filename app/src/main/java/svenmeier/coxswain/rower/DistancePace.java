package svenmeier.coxswain.rower;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * The current pace from the rower's own distance counter in tenths of a meter: the distance covered
 * over the last whole strokes, catch to catch, divided by their time. So the split always agrees with
 * how fast the distance on the monitor goes up. When strokes stop the window slides on with the
 * clock, so the pace drops while the distance stands still.
 */
public class DistancePace {

	/**
	 * Milliseconds the pace is taken over at least, i.e. one or two strokes.
	 */
	static final long WINDOW = 3000;

	/**
	 * Catches closer than this are movements of the paddle, not strokes.
	 */
	static final long MIN_CYCLE = 800;

	/**
	 * Milliseconds after the last distance that it still counts as current.
	 */
	private static final long STALE = 1500;

	/**
	 * Milliseconds of distances kept.
	 */
	private static final long HISTORY = 20000;

	/**
	 * Times and distances in decimeters.
	 */
	private final ArrayDeque<long[]> samples = new ArrayDeque<>();

	private final List<Long> catches = new ArrayList<>();

	/**
	 * The distance in decimeters at a time.
	 */
	public synchronized void onDistance(long time, int decimeters) {
		if (!samples.isEmpty() && decimeters < samples.peekLast()[1]) {
			// the rower was reset
			reset();
		}

		samples.addLast(new long[]{time, decimeters});
		while (samples.size() > 2 && time - samples.peekFirst()[0] > HISTORY) {
			samples.removeFirst();
		}
	}

	/**
	 * A stroke's drive starts.
	 */
	public synchronized void onCatch(long time) {
		if (!catches.isEmpty() && time - catches.get(catches.size() - 1) < MIN_CYCLE) {
			return;
		}
		catches.add(time);
		while (catches.size() > 12) {
			catches.remove(0);
		}
	}

	public synchronized void reset() {
		samples.clear();
		catches.clear();
	}

	/**
	 * The speed in cm per second, {@code -1} if there are not enough distances yet.
	 */
	public synchronized int getSpeed(long now) {
		if (samples.size() < 2) {
			return -1;
		}
		long first = samples.peekFirst()[0];
		long last = samples.peekLast()[0];

		// the latest catch with a distance after it
		int end = catches.size() - 1;
		while (end >= 0 && catches.get(end) > last) {
			end--;
		}
		if (end >= 1) {
			long to = catches.get(end);
			long cycle = to - catches.get(end - 1);
			if (now - to <= Math.max(cycle * 2, 3000)) {
				for (int start = end - 1; start >= 0; start--) {
					long from = catches.get(start);
					if (from < first) {
						break;
					}
					if (to - from >= WINDOW) {
						return speed(from, to);
					}
				}
			}
		}

		// no strokes to go by: over the last seconds up to now
		// up to the last distance while it is recent, so time past it does not count as standing still
		long to = now - last <= STALE ? last : now;
		long from = to - WINDOW;
		if (from < first) {
			if (to - first < WINDOW / 2) {
				return -1;
			}
			from = first;
		}
		return speed(from, to);
	}

	/**
	 * What the pace goes by, for the diagnostic log.
	 */
	public synchronized String describe() {
		long[] last = samples.peekLast();
		return String.format(java.util.Locale.US, "%d distances (last %s dm), %d catches",
				samples.size(), last == null ? "-" : Long.toString(last[1]), catches.size());
	}

	private int speed(long from, long to) {
		float meters = (distance(to) - distance(from)) / 10f;
		return Math.max(0, Math.round(meters * 100 * 1000 / (to - from)));
	}

	/**
	 * The distance in decimeters at a time, between the distances read before and after it.
	 */
	private float distance(long time) {
		long[] before = null;
		Iterator<long[]> iterator = samples.iterator();
		while (iterator.hasNext()) {
			long[] sample = iterator.next();
			if (sample[0] >= time) {
				if (before == null || sample[0] == time) {
					return sample[1];
				}
				return before[1] + (sample[1] - before[1]) * (float) (time - before[0]) / (sample[0] - before[0]);
			}
			before = sample;
		}
		return before[1];
	}
}
