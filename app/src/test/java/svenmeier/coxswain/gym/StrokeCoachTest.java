package svenmeier.coxswain.gym;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class StrokeCoachTest {

	private static float[] curve(double peakAt) {
		float[] curve = new float[32];
		for (int i = 1; i < curve.length - 1; i++) {
			double x = i / 31.0;
			curve[i] = (float) (Math.sin(Math.PI * x) * (1 + (0.5 - peakAt) * 2 * (1 - x)));
		}
		return curve;
	}

	private static StrokeCoach.Stroke stroke(float power) {
		return new StrokeCoach.Stroke(power, 26, 10f, curve(0.4));
	}

	private StrokeCoach calibrated(int block) {
		StrokeCoach coach = new StrokeCoach(block);
		for (int s = 0; s < StrokeCoach.WARMUP + StrokeCoach.CALIBRATION - 1; s++) {
			// warmup weak, then alternating
			float power = s < StrokeCoach.WARMUP ? 80 : (s % 2 == 0 ? 200 : 180);
			assertEquals(StrokeCoach.Event.NONE, coach.onStroke(stroke(power)));
			assertNull(coach.getIdeal());
		}
		assertEquals(StrokeCoach.Event.CALIBRATED, coach.onStroke(stroke(200)));
		return coach;
	}

	@Test
	public void calibratesFromTheStrongerHalf() {
		StrokeCoach coach = calibrated(10);

		StrokeCoach.Stroke ideal = coach.getIdeal();
		assertNotNull(ideal);
		// the warmup is ignored, the stronger half is all 200s
		assertEquals(200, ideal.power, 0.1f);
		assertEquals(26, ideal.rate, 0.1f);
		assertEquals(10, ideal.length, 0.1f);
		assertNotNull(ideal.curve);
	}

	@Test
	public void scoresBlocks() {
		StrokeCoach coach = calibrated(10);

		for (int s = 0; s < 9; s++) {
			assertEquals(StrokeCoach.Event.NONE, coach.onStroke(stroke(200)));
			assertEquals(100, coach.getLastScore());
		}
		assertEquals(StrokeCoach.Event.BLOCK, coach.onStroke(stroke(200)));
		assertEquals(1, coach.getBlocks());
		assertEquals(100, coach.getLastBlock());
		assertEquals(0, coach.getInBlock());
	}

	@Test
	public void scoreFallsOffWithDistanceToIdeal() {
		StrokeCoach.Stroke ideal = stroke(200);

		int exact = StrokeCoach.score(stroke(200), ideal);
		int close = StrokeCoach.score(stroke(190), ideal);
		int weak = StrokeCoach.score(stroke(130), ideal);
		int choppy = StrokeCoach.score(new StrokeCoach.Stroke(200, 34, 7f, curve(0.9)), ideal);

		assertEquals(100, exact);
		assertTrue(close < exact && close > 85);
		assertTrue(weak < close);
		assertTrue(choppy < 60);
	}

	@Test
	public void raisedWhenOutgrown() {
		StrokeCoach coach = calibrated(10);

		StrokeCoach.Event event = null;
		for (int s = 0; s < 10; s++) {
			event = coach.onStroke(stroke(240));
		}
		assertEquals(StrokeCoach.Event.RAISED, event);
		assertEquals(240, coach.getIdeal().power, 0.1f);
	}

	@Test
	public void recalibratedWhenMissing() {
		StrokeCoach coach = calibrated(10);

		StrokeCoach.Event event = null;
		for (int block = 0; block < StrokeCoach.MISSES; block++) {
			for (int s = 0; s < 10; s++) {
				event = coach.onStroke(new StrokeCoach.Stroke(100, 34, 6f, curve(0.9)));
			}
		}
		assertEquals(StrokeCoach.Event.RECALIBRATING, event);
		assertTrue(coach.isCalibrating());

		// no warmup on recalibration
		for (int s = 0; s < StrokeCoach.CALIBRATION - 1; s++) {
			assertEquals(StrokeCoach.Event.NONE, coach.onStroke(stroke(150)));
		}
		assertEquals(StrokeCoach.Event.CALIBRATED, coach.onStroke(stroke(150)));
		assertEquals(150, coach.getIdeal().power, 0.1f);
	}

	@Test
	public void followsMeasurements() {
		StrokeCoach coach = new StrokeCoach(10);

		Measurement measurement = new Measurement();
		measurement.setStrokeRate(25);
		measurement.setSpeed(400);
		measurement.setPower(180);

		for (int s = 1; s <= StrokeCoach.WARMUP + StrokeCoach.CALIBRATION + 1; s++) {
			measurement.setStrokes(s);
			coach.onMeasured(measurement, curve(0.4), s);
			coach.onMeasured(measurement, curve(0.4), s);
		}

		assertEquals(StrokeCoach.Event.CALIBRATED, coach.take());
		assertEquals(StrokeCoach.Event.NONE, coach.take());
		// 4 m/s at 25 per minute
		assertEquals(9.6f, coach.getIdeal().length, 0.01f);
	}

	private static java.util.List<StrokeCoach.Stroke> block(StrokeCoach.Stroke stroke) {
		java.util.List<StrokeCoach.Stroke> strokes = new java.util.ArrayList<>();
		for (int s = 0; s < 10; s++) {
			strokes.add(stroke);
		}
		return strokes;
	}

	@Test
	public void noTipForTheIdeal() {
		StrokeCoach.Stroke ideal = stroke(200);
		assertNull(StrokeCoach.tip(block(stroke(200)), ideal));

		float[] stages = StrokeCoach.stages(stroke(200), ideal);
		for (float stage : stages) {
			assertEquals(1f, stage, 0.001f);
		}
	}

	@Test
	public void weakFinish() {
		StrokeCoach.Stroke ideal = stroke(200);

		float[] curve = curve(0.4);
		for (int p = 24; p < curve.length; p++) {
			curve[p] *= 0.6f;
		}
		StrokeCoach.Stroke stroke = new StrokeCoach.Stroke(185, 26, 9.8f, curve);

		float[] stages = StrokeCoach.stages(stroke, ideal);
		assertTrue(stages[StrokeCoach.Stage.FINISH.ordinal()] < 0.8f);
		assertEquals(1f, stages[StrokeCoach.Stage.CATCH.ordinal()], 0.01f);
		assertEquals(StrokeCoach.Tip.FINISH, StrokeCoach.tip(block(stroke), ideal));
	}

	@Test
	public void weakLegs() {
		StrokeCoach.Stroke ideal = stroke(200);

		float[] curve = curve(0.4);
		for (int p = 5; p < 16; p++) {
			curve[p] *= 0.75f;
		}
		assertEquals(StrokeCoach.Tip.LEGS, StrokeCoach.tip(block(new StrokeCoach.Stroke(180, 26, 9.8f, curve)), ideal));
	}

	@Test
	public void rushing() {
		StrokeCoach.Stroke ideal = stroke(200);

		assertEquals(StrokeCoach.Tip.RUSHING, StrokeCoach.tip(block(new StrokeCoach.Stroke(200, 31, 8.8f, curve(0.4))), ideal));
	}

	@Test
	public void weakerWithoutCurves() {
		StrokeCoach.Stroke ideal = new StrokeCoach.Stroke(200, 26, 10f, null);

		assertEquals(StrokeCoach.Tip.SHORT, StrokeCoach.tip(block(new StrokeCoach.Stroke(200, 26, 9f, null)), ideal));
		assertEquals(StrokeCoach.Tip.POWER, StrokeCoach.tip(block(new StrokeCoach.Stroke(160, 26, 10f, null)), ideal));
	}

	@Test
	public void tipAfterABlock() {
		StrokeCoach coach = calibrated(10);

		float[] curve = curve(0.4);
		for (int p = 24; p < curve.length; p++) {
			curve[p] *= 0.5f;
		}
		for (int s = 0; s < 10; s++) {
			coach.onStroke(new StrokeCoach.Stroke(170, 26, 9.5f, curve));
		}
		assertTrue(coach.getLastBlock() < StrokeCoach.NO_TIP);
		assertEquals(StrokeCoach.Tip.FINISH, coach.getLastTip());
	}
}
