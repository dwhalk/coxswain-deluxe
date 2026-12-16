package svenmeier.coxswain.rower;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * A simulated flywheel with water drag, pulled by a known force over each drive, reported like the S4 does.
 */
public class ForceCurveTest {

	private static final float DRAG = 0.0005f;

	interface Profile {
		/**
		 * Force at x of the drive, 0 to 1.
		 */
		double at(double x);
	}

	private static final Profile EVEN = x -> Math.sin(Math.PI * x);

	/**
	 * Legs first: the peak early in the drive.
	 */
	private static final Profile EARLY = x -> Math.sin(Math.PI * x) * (1.6 - x);

	/**
	 * Row strokes, returning the curves seen.
	 */
	private ForceCurve row(Profile profile, double peak, long drive, long recovery, int strokes) {
		return row(profile, peak, drive, recovery, strokes, 1);
	}

	/**
	 * Pulses actually rowed, and in how many ms.
	 */
	private long rowedPulses;

	private long rowedTime;

	/**
	 * @param burst messages arrive in bursts of that many samples, all at the time of the last one
	 */
	private ForceCurve row(Profile profile, double peak, long drive, long recovery, int strokes, int burst) {
		ForceCurve curve = new ForceCurve();
		long period = burst * ForceCurve.SAMPLE;
		rowedPulses = 0;
		rowedTime = 0;

		double speed = 18; // pulses per sample
		double pulses = 0;
		long time = 0;
		for (int stroke = 0; stroke < strokes; stroke++) {
			for (long ms = 0; ms < drive + recovery; ms++, time++) {
				long arrival = (time / period + 1) * period;
				if (ms == 0) {
					curve.onStrokeStart(arrival);
				} else if (ms == drive) {
					curve.onStrokeEnd(arrival);
				}

				double force = ms < drive ? peak * profile.at(ms / (double) drive) : 0;
				speed += (force - DRAG * speed * speed) / ForceCurve.SAMPLE;
				pulses += speed / ForceCurve.SAMPLE;

				if (time % ForceCurve.SAMPLE == 0) {
					int counted = (int) pulses;
					pulses -= counted;
					if (counted > 0) {
						curve.onPulses(counted, (time / period + 1) * period);
					}
					if (stroke == strokes - 2) {
						// the last whole stroke
						rowedPulses += counted;
						rowedTime += ForceCurve.SAMPLE;
					}
				}
			}
		}
		return curve;
	}

	private static int peakAt(float[] values) {
		int peak = 0;
		for (int i = 1; i < values.length; i++) {
			if (values[i] > values[peak]) {
				peak = i;
			}
		}
		return peak;
	}

	private static double correlation(float[] curve, Profile profile) {
		double[] expected = new double[curve.length];
		for (int i = 0; i < curve.length; i++) {
			expected[i] = profile.at(i / (double) (curve.length - 1));
		}
		double ma = 0, mb = 0;
		for (int i = 0; i < curve.length; i++) {
			ma += curve[i];
			mb += expected[i];
		}
		ma /= curve.length;
		mb /= curve.length;
		double ab = 0, aa = 0, bb = 0;
		for (int i = 0; i < curve.length; i++) {
			ab += (curve[i] - ma) * (expected[i] - mb);
			aa += (curve[i] - ma) * (curve[i] - ma);
			bb += (expected[i] - mb) * (expected[i] - mb);
		}
		return ab / Math.sqrt(aa * bb);
	}

	@Test
	public void evenDrive() {
		ForceCurve curve = row(EVEN, 0.9, 800, 1600, 12);

		float[][] curves = curve.getCurves();
		assertEquals(3, curves.length);
		assertEquals(ForceCurve.POINTS, curves[0].length);

		System.out.println("even " + java.util.Arrays.toString(curves[0]) + " drag " + curve.getDrag());
		assertTrue("shape " + correlation(curves[0], EVEN), correlation(curves[0], EVEN) > 0.95);

		int peak = peakAt(curves[0]);
		assertTrue("peak at " + peak, Math.abs(peak - ForceCurve.POINTS / 2) <= 3);

		// drag measured from the recoveries
		assertEquals(DRAG, curve.getDrag(), DRAG * 0.3);
	}

	@Test
	public void earlyPeak() {
		ForceCurve curve = row(EARLY, 0.9, 800, 1600, 12);

		float[] last = curve.getCurves()[0];
		System.out.println("early " + java.util.Arrays.toString(last));
		assertTrue("shape " + correlation(last, EARLY), correlation(last, EARLY) > 0.95);

		// the peak is where the force peaks, early
		int expected = 0;
		for (int i = 1; i < ForceCurve.POINTS; i++) {
			if (EARLY.at(i / (double) (ForceCurve.POINTS - 1)) > EARLY.at(expected / (double) (ForceCurve.POINTS - 1))) {
				expected = i;
			}
		}
		assertTrue("peak at " + peakAt(last) + ", expected " + expected, Math.abs(peakAt(last) - expected) <= 3);
		assertTrue(peakAt(last) < ForceCurve.POINTS / 2);
	}

	@Test
	public void harderAndFaster() {
		// a short, hard drive at a higher rate
		ForceCurve curve = row(EVEN, 1.6, 600, 1100, 12);
		assertTrue(correlation(curve.getCurves()[0], EVEN) > 0.9);
	}

	@Test
	public void newCurvesCounted() {
		ForceCurve curve = new ForceCurve();
		assertEquals(0, curve.getCurves().length);

		int before = curve.getCount();
		row(EVEN, 0.9, 800, 1600, 1);
		curve = row(EVEN, 0.9, 800, 1600, 2);
		assertEquals(2, curve.getCurves().length);
		assertTrue(curve.getCount() > before);

		curve.reset();
		assertEquals(0, curve.getCurves().length);
	}

	@Test
	public void burstsOfMessages() {
		// the phone reads the USB in chunks, so several samples arrive at once
		ForceCurve curve = row(EARLY, 0.9, 800, 1600, 12, 6);

		float[] last = curve.getCurves()[0];
		assertTrue("shape " + correlation(last, EARLY), correlation(last, EARLY) > 0.95);
		assertTrue(peakAt(last) < ForceCurve.POINTS / 2);
	}

	@Test
	public void speedOfTheLastStroke() {
		ForceCurve curve = new ForceCurve();
		assertEquals(-1, curve.getSpeed(0));

		curve = row(EVEN, 0.9, 800, 1600, 12, 4);

		// 12 strokes rowed, the speed of the 11th from catch to catch
		int expected = Math.round(rowedPulses * ForceCurve.CM_PER_PULSE * 1000 / rowedTime);
		long now = 12 * 2400;
		int speed = curve.getSpeed(now);
		assertEquals(expected, speed, expected * 0.03);

		// stopped, the S4's own speed takes over
		assertEquals(-1, curve.getSpeed(now + 1000));
	}
}
