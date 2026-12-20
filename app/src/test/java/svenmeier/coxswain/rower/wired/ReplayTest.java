package svenmeier.coxswain.rower.wired;

import org.junit.Test;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.net.URISyntaxException;
import java.util.Arrays;

import svenmeier.coxswain.gym.Measurement;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Replays recordings of the S4: a made-up sample with known values, and every real recording
 * placed in {@code src/test/resources/s4}. Writes a report to {@code build/reports/s4-replay.txt}.
 */
public class ReplayTest {

	private static File recordingsDir() throws URISyntaxException {
		return new File(ReplayTest.class.getResource("/s4/sample.trace").toURI()).getParentFile();
	}

	@Test
	public void sample() throws Exception {
		TraceReplay replay = TraceReplay.replay(new File(recordingsDir(), "sample.trace"));

		Measurement m = replay.measurement;
		assertEquals(123, m.getDistance());
		assertEquals(64, m.getDuration());
		assertEquals(12, m.getStrokes());
		assertEquals(21, m.getStrokeRate());
		// the pace of the S4's display, 2:18, not the averaged register 290
		assertEquals(362, m.getSpeed());
		assertEquals(83, m.getPower());
		assertEquals(50, m.getEnergy());
		assertEquals(1, replay.resets);

		S4Probe probe = replay.probe;
		assertEquals(7, probe.value("054"));
		assertEquals(123, probe.value("055"));
		assertEquals(3, probe.value("1E0"));
		assertEquals(114, probe.value("142"));
		assertEquals(38, probe.value("143"));
		assertEquals(138, probe.highFirst("1A5"));
		assertEquals(18, probe.value("0A9"));

		assertEquals(1, replay.notes.size());
		assertEquals("meters=123 time=1:04 rate=21 split=2:18", replay.notes.get(0).display);
		assertTrue(replay.notes.get(0).recorded.startsWith("distance=123"));

		String described = probe.describe();
		assertTrue(described, described.contains("123.7"));
		assertTrue(described, described.contains("2:18"));
		assertTrue(described, described.contains("total 35"));
	}

	@Test
	public void pulsesAreRecognized() {
		assertTrue(S4Probe.isPulses("P0A"));
		assertTrue(S4Probe.isPulses("PFF"));
		assertTrue(!S4Probe.isPulses("PING"));
		assertTrue(!S4Probe.isPulses("PG1"));
	}

	/**
	 * Every recording: counters never go backwards except at a reset, plus the report.
	 */
	@Test
	public void recordings() throws Exception {
		File[] files = recordingsDir().listFiles();
		Arrays.sort(files);

		StringBuilder report = new StringBuilder();
		for (File file : files) {
			if (!file.getName().endsWith(".trace")) {
				continue;
			}
			TraceReplay replay = TraceReplay.replay(file);

			Measurement previous = null;
			for (TraceReplay.Sample sample : replay.samples) {
				Measurement m = sample.measurement;
				if (previous != null && m.getDuration() >= previous.getDuration()) {
					assertTrue(file.getName() + " distance went back at " + sample.time,
							m.getDistance() >= previous.getDistance());
					assertTrue(file.getName() + " strokes went back at " + sample.time,
							m.getStrokes() >= previous.getStrokes());
				}
				previous = m;
			}

			report.append(replay.report()).append('\n');
		}

		File out = new File("build/reports/s4-replay.txt");
		out.getParentFile().mkdirs();
		try (FileWriter writer = new FileWriter(out)) {
			writer.write(report.toString());
		} catch (IOException ignore) {
		}
		System.out.println(report);
	}
}
