package svenmeier.coxswain.gym;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static junit.framework.Assert.assertEquals;

/**
 * Test for {@link Splits}.
 */
public class SplitsTest {

	private static Snapshot snapshot(Difficulty difficulty, int distance, int strokeRate, int pulse) {
		Snapshot snapshot = new Snapshot();
		snapshot.difficulty.set(difficulty);
		snapshot.distance.set(distance);
		snapshot.strokeRate.set(strokeRate);
		snapshot.pulse.set(pulse);
		return snapshot;
	}

	@Test
	public void steady() {
		// 4 m/s for 300 seconds = 1200 m
		List<Snapshot> snapshots = new ArrayList<>();
		for (int second = 1; second <= 300; second++) {
			snapshots.add(snapshot(Difficulty.NONE, second * 4, second <= 125 ? 24 : 30, second <= 125 ? 140 : 160));
		}

		List<Splits.Split> splits = Splits.of(snapshots, 500);
		assertEquals(3, splits.size());

		assertEquals(500, splits.get(0).distance);
		assertEquals(1250, splits.get(0).tenths);
		assertEquals(24, splits.get(0).strokeRate);
		assertEquals(140, splits.get(0).pulse);

		assertEquals(1000, splits.get(1).distance);
		assertEquals(1250, splits.get(1).tenths);
		assertEquals(30, splits.get(1).strokeRate);
		assertEquals(160, splits.get(1).pulse);

		assertEquals(1200, splits.get(2).distance);
		assertEquals(200, splits.get(2).length);
		assertEquals(500, splits.get(2).tenths);
		assertEquals(1250, splits.get(2).pace(500));
	}

	@Test
	public void interpolated() {
		// 3 m/s: 500 m is crossed after 166.67 seconds
		List<Snapshot> snapshots = new ArrayList<>();
		for (int second = 1; second <= 200; second++) {
			snapshots.add(snapshot(Difficulty.NONE, second * 3, 0, 0));
		}

		List<Splits.Split> splits = Splits.of(snapshots, 500);
		assertEquals(2, splits.size());
		assertEquals(1667, splits.get(0).tenths);
		assertEquals(0, splits.get(0).strokeRate);
		assertEquals(0, splits.get(0).pulse);
		assertEquals(100, splits.get(1).length);
		assertEquals(333, splits.get(1).tenths);
	}

	@Test
	public void restsAreSkipped() {
		List<Snapshot> snapshots = new ArrayList<>();
		int distance = 0;
		for (int second = 0; second < 100; second++) {
			distance += 5;
			snapshots.add(snapshot(Difficulty.HARD, distance, 30, 170));
		}
		for (int second = 0; second < 60; second++) {
			distance += 1;
			snapshots.add(snapshot(Difficulty.REST, distance, 10, 120));
		}
		for (int second = 0; second < 100; second++) {
			distance += 5;
			snapshots.add(snapshot(Difficulty.HARD, distance, 32, 175));
		}

		List<Splits.Split> splits = Splits.of(snapshots, 500);
		assertEquals(2, splits.size());
		assertEquals(1000, splits.get(0).tenths);
		assertEquals(30, splits.get(0).strokeRate);
		assertEquals(170, splits.get(0).pulse);
		assertEquals(1000, splits.get(1).distance);
		assertEquals(1000, splits.get(1).tenths);
		assertEquals(32, splits.get(1).strokeRate);
	}

	@Test
	public void format() {
		assertEquals("1:52.3", Splits.format(1123));
		assertEquals("0:05.0", Splits.format(50));
	}
}
