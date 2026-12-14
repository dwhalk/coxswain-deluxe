package svenmeier.coxswain.rower.wired;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import svenmeier.coxswain.gym.Measurement;
import svenmeier.coxswain.rower.wired.usb.TestTransfer;

/**
 * Replays a recording of the S4 through {@link Protocol4}, with the recorded times.
 */
public class TraceReplay {

	/**
	 * A note of the S4 display with the values of the app.
	 */
	public static class Note {
		public long time;
		public String display;
		public String recorded;
		public Measurement replayed;
	}

	/**
	 * The measurement every second of the replay.
	 */
	public static class Sample {
		public long time;
		public Measurement measurement;
	}

	public final String name;

	public final List<Note> notes = new ArrayList<>();

	public final List<Sample> samples = new ArrayList<>();

	public final Measurement measurement = new Measurement();

	public final S4Probe probe;

	public int inputs;

	public int resets;

	private long now;

	private final TestTransfer transfer = new TestTransfer();

	private final Protocol4 protocol;

	public TraceReplay(String name) {
		this.name = name;

		TestTrace trace = new TestTrace();
		probe = new S4Probe(trace, name);

		protocol = new Protocol4(transfer, trace) {
			@Override
			protected long now() {
				return now;
			}
		};
		protocol.setThrottle(0);
		protocol.setProbe(probe);
	}

	public static TraceReplay replay(File file) throws IOException {
		TraceReplay replay = new TraceReplay(file.getName());

		BufferedReader reader = new BufferedReader(new FileReader(file));
		try {
			String line;
			while ((line = reader.readLine()) != null) {
				replay.line(line);
			}
		} finally {
			reader.close();
		}

		return replay;
	}

	/**
	 * One line of a trace: optional time in milliseconds, then '<' input, '>' output or '#' comment, then the message.
	 */
	public void line(String line) {
		int index = 0;
		while (index < line.length() && Character.isDigit(line.charAt(index))) {
			index++;
		}
		if (index >= line.length()) {
			return;
		}
		if (index > 0) {
			now = Long.parseLong(line.substring(0, index));
		}

		char kind = line.charAt(index);
		String message = line.substring(index + 1).trim();

		switch (kind) {
			case '<':
				input(message);
				break;
			case '>':
				if ("RESET".equals(message)) {
					measurement.reset();
					protocol.reset();
					resets++;

					// the recording shows the reset was sent now, so let the protocol send it too
					for (int f = 0; f < 64; f++) {
						transfer.setupInput("");
						protocol.transfer(measurement);
					}
				}
				break;
			case '#':
				comment(message);
				break;
		}
	}

	private void input(String message) {
		transfer.setupInput(message + "\r\n");
		protocol.transfer(measurement);
		inputs++;

		if (samples.isEmpty() || now - samples.get(samples.size() - 1).time >= 1000) {
			Sample sample = new Sample();
			sample.time = now;
			sample.measurement = new Measurement(measurement);
			samples.add(sample);
		}
	}

	private void comment(String message) {
		if (message.startsWith("display ")) {
			Note note = new Note();
			note.time = now;
			note.display = message.substring("display ".length());
			note.replayed = new Measurement(measurement);
			notes.add(note);
		} else if (message.startsWith("app ") && !notes.isEmpty()) {
			notes.get(notes.size() - 1).recorded = message.substring("app ".length());
		}
	}

	/**
	 * What the display showed against what the app recorded and what the replay calculates now.
	 */
	public String report() {
		StringBuilder report = new StringBuilder();
		report.append(String.format(Locale.US, "%s: %d inputs, %d resets, %d notes\n", name, inputs, resets, notes.size()));
		for (Note note : notes) {
			Measurement m = note.replayed;
			report.append("  display  ").append(note.display).append('\n');
			report.append("  recorded ").append(note.recorded).append('\n');
			report.append(String.format(Locale.US, "  replayed distance=%d duration=%d strokes=%d strokeRate=%d speed=%d power=%d energy=%d ratio=%d\n",
					m.getDistance(), m.getDuration(), m.getStrokes(), m.getStrokeRate(), m.getSpeed(), m.getPower(), m.getEnergy(), m.getStrokeRatio()));
		}
		report.append(probe.describe()).append('\n');
		return report.toString();
	}
}
