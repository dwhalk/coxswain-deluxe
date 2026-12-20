package svenmeier.coxswain.gym;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits of a workout, computed from its snapshots (one snapshot per second).
 * <p>
 * Rest seconds are skipped, so the splits of an interval workout show the rowing only.
 * The time of each split is interpolated to the second where its distance was crossed.
 */
public class Splits {

	public static class Split {

		/**
		 * meters at the end of this split
		 */
		public int distance;

		/**
		 * meters of this split, less than the split distance for a last partial split
		 */
		public int length;

		/**
		 * tenths of seconds spent on this split
		 */
		public int tenths;

		/**
		 * average strokes per minute, 0 if unknown
		 */
		public int strokeRate;

		/**
		 * average beats per minute, 0 if unknown
		 */
		public int pulse;

		/**
		 * maximum beats per minute, 0 if unknown
		 */
		public int maxPulse;

		/**
		 * tenths of seconds per split distance, for comparing a partial split
		 */
		public int pace(int splitDistance) {
			if (length == 0) {
				return 0;
			}
			return Math.round(1f * tenths * splitDistance / length);
		}
	}

	public static List<Split> of(List<Snapshot> snapshots, int splitDistance) {
		List<Split> splits = new ArrayList<>();
		if (splitDistance <= 0) {
			return splits;
		}

		int previousDistance = 0;
		// rowing meters and seconds so far
		int meters = 0;
		float seconds = 0;
		float splitStart = 0;

		int strokeRateSum = 0, strokeRateCount = 0;
		int pulseSum = 0, pulseCount = 0, pulseMax = 0;

		for (Snapshot snapshot : snapshots) {
			int distance = snapshot.distance.get();
			int delta = Math.max(0, distance - previousDistance);
			previousDistance = distance;

			if (snapshot.difficulty.get() == Difficulty.REST) {
				continue;
			}

			int strokeRate = snapshot.strokeRate.get();
			if (strokeRate > 0) {
				strokeRateSum += strokeRate;
				strokeRateCount++;
			}
			int pulse = snapshot.pulse.get();
			if (pulse > 0) {
				pulseSum += pulse;
				pulseCount++;
				pulseMax = Math.max(pulseMax, pulse);
			}

			int end = meters + delta;
			int boundary = (splits.size() + 1) * splitDistance;
			while (delta > 0 && end >= boundary) {
				float crossed = seconds + 1f * (boundary - meters) / delta;

				Split split = new Split();
				split.distance = boundary;
				split.length = splitDistance;
				split.tenths = Math.round((crossed - splitStart) * 10);
				split.strokeRate = average(strokeRateSum, strokeRateCount);
				split.pulse = average(pulseSum, pulseCount);
				split.maxPulse = pulseMax;
				splits.add(split);

				splitStart = crossed;
				strokeRateSum = 0; strokeRateCount = 0;
				pulseSum = 0; pulseCount = 0; pulseMax = 0;

				boundary += splitDistance;
			}

			meters = end;
			seconds += 1;
		}

		int rest = meters - splits.size() * splitDistance;
		if (rest > 0) {
			Split split = new Split();
			split.distance = meters;
			split.length = rest;
			split.tenths = Math.round((seconds - splitStart) * 10);
			split.strokeRate = average(strokeRateSum, strokeRateCount);
			split.pulse = average(pulseSum, pulseCount);
			split.maxPulse = pulseMax;
			splits.add(split);
		}

		return splits;
	}

	private static int average(int sum, int count) {
		return count == 0 ? 0 : Math.round(1f * sum / count);
	}

	/**
	 * Format tenths of seconds as m:ss.t
	 */
	public static String format(int tenths) {
		int seconds = tenths / 10;
		return String.format("%d:%02d.%d", seconds / 60, seconds % 60, tenths % 10);
	}
}
