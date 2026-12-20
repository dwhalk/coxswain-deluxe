package svenmeier.coxswain.rower;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class DistancePaceTest {

	private DistancePace pace = new DistancePace();

	private double meters;

	private long time;

	/**
	 * Row at a speed in m/s for a while: faster in the drive, slower in the recovery, catches every
	 * cycle and the distance read every 350 ms in whole decimeters, like the S4 gives it.
	 */
	private void row(double speed, long cycle, long duration) {
		long until = time + duration;
		while (time < until) {
			long previous = time;
			time += 25;

			long inCycle = time % cycle;
			double factor = 1 + 0.4 * Math.sin(2 * Math.PI * inCycle / cycle);
			meters += speed * factor * (time - previous) / 1000;

			if (inCycle < 25) {
				pace.onCatch(time);
			}
			if (time % 350 == 0) {
				pace.onDistance(time, (int) (meters * 10));
			}
		}
	}

	private void assertSpeed(int expected, int tolerance) {
		int actual = pace.getSpeed(time);
		assertTrue("expected " + expected + " but was " + actual, Math.abs(actual - expected) <= tolerance);
	}

	@Test
	public void nothingYet() {
		assertEquals(-1, pace.getSpeed(0));
	}

	@Test
	public void steady() {
		row(2.5, 2500, 20000);
		assertSpeed(250, 3);

		// at any moment of the stroke
		for (int i = 0; i < 20; i++) {
			row(2.5, 2500, 130);
			assertSpeed(250, 3);
		}
	}

	@Test
	public void followsAChange() {
		row(2.5, 2500, 20000);
		assertSpeed(250, 3);

		// two strokes later the new pace shows
		row(3.0, 2500, 2 * 2500 + 600);
		assertSpeed(300, 4);
	}

	@Test
	public void dropsWhenStopped() {
		row(2.5, 2500, 20000);

		row(0, 1000000, 10000);
		assertEquals(0, pace.getSpeed(time));
	}

	@Test
	public void resetByTheRower() {
		row(2.5, 2500, 20000);

		meters = 0;
		pace.onDistance(time, 0);
		assertEquals(-1, pace.getSpeed(time));
	}
}
