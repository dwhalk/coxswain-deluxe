package svenmeier.coxswain.rower.wired;

import org.junit.Test;

import svenmeier.coxswain.gym.Measurement;
import svenmeier.coxswain.rower.EnergyAdjuster;

import static org.junit.Assert.assertEquals;

/**
 * Test for {@link EnergyAdjuster}: the weight difference is calories per hour.
 */
public class EnergyAdjusterTest {

	private int adjusted(int weight, int seconds, int energy) {
		Measurement measurement = new Measurement();
		EnergyAdjuster adjuster = new EnergyAdjuster(measurement, weight);

		// needs distance to adjust
		adjuster.setDistance(1);
		adjuster.setDuration(seconds);
		adjuster.setEnergy(energy);

		return measurement.getEnergy();
	}

	@Test
	public void sameWeightAsS4() {
		assertEquals(100, adjusted(68, 1800, 100));
	}

	@Test
	public void shortRowBarelyChanges() {
		// 80 kg for 64 seconds: 45 kcal per hour more, i.e. 0.8 kcal
		assertEquals(6, adjusted(80, 64, 5));
	}

	@Test
	public void perHour() {
		// 90 kg: 1.714 * 198.4 lb - 257.1 = 83 kcal per hour more
		assertEquals(400 + 83, adjusted(90, 3600, 400));
		assertEquals(400 + 41, adjusted(90, 1800, 400));
	}

	@Test
	public void lighterNeverBelowZero() {
		assertEquals(0, adjusted(40, 3600, 10));
	}

	@Test
	public void noDistanceUnadjusted() {
		Measurement measurement = new Measurement();
		EnergyAdjuster adjuster = new EnergyAdjuster(measurement, 120);
		adjuster.setDuration(3600);
		adjuster.setEnergy(7);

		assertEquals(7, measurement.getEnergy());
	}
}
