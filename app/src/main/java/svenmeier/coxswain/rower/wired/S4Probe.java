package svenmeier.coxswain.rower.wired;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import svenmeier.coxswain.gym.Measurement;
import svenmeier.coxswain.rower.ITrace;

/**
 * Latest raw values of the S4 while recording, for the comparison panel and notes of the display.
 * <p>
 * Written by the rower thread, read by the UI.
 */
public class S4Probe {

	private static volatile S4Probe current;

	private final ITrace trace;

	private final String name;

	private final Map<String, String> registers = new ConcurrentHashMap<>();

	private volatile String version = "?";

	private volatile int strokeStarts;

	private volatile int strokeEnds;

	private volatile int pulses;

	private volatile int pulsesPerSecond;

	private int pulsesThisSecond;

	private long second;

	private volatile Measurement app = new Measurement();

	public S4Probe(ITrace trace, String name) {
		this.trace = trace;
		this.name = name;
	}

	public static S4Probe get() {
		return current;
	}

	public static void set(S4Probe probe) {
		current = probe;
	}

	public String getName() {
		return name;
	}

	void onVersion(String version) {
		this.version = version;
	}

	/**
	 * A message from the S4.
	 */
	void onMessage(String message, long now) {
		if (message.length() > 6 && message.startsWith("ID")) {
			registers.put(message.substring(3, 6).toUpperCase(Locale.US), message.substring(6));
		} else if ("SS".equals(message)) {
			strokeStarts++;
		} else if ("SE".equals(message)) {
			strokeEnds++;
		} else if (isPulses(message)) {
			int count = Integer.parseInt(message.substring(1), 16);
			pulses += count;

			if (now / 1000 != second) {
				pulsesPerSecond = pulsesThisSecond;
				pulsesThisSecond = 0;
				second = now / 1000;
			}
			pulsesThisSecond += count;
		}
	}

	static boolean isPulses(String message) {
		if (message.length() != 3 || message.charAt(0) != 'P') {
			return false;
		}
		for (int c = 1; c < 3; c++) {
			if (Character.digit(message.charAt(c), 16) < 0) {
				return false;
			}
		}
		return true;
	}

	void onMeasurement(Measurement measurement) {
		app = new Measurement(measurement);
	}

	void onReset() {
		strokeStarts = 0;
		strokeEnds = 0;
		pulses = 0;
	}

	/**
	 * The app's current values.
	 */
	public Measurement app() {
		return app;
	}

	/**
	 * Note what the S4 display shows, together with the app's values when the display was read.
	 */
	public void note(String display, Measurement m) {
		trace.comment("display " + display);
		trace.comment(String.format(Locale.US, "app distance=%d duration=%d strokes=%d strokeRate=%d speed=%d power=%d energy=%d ratio=%d pulse=%d",
				m.getDistance(), m.getDuration(), m.getStrokes(), m.getStrokeRate(), m.getSpeed(), m.getPower(), m.getEnergy(), m.getStrokeRatio(), m.getPulse()));
	}

	/**
	 * Unsigned value of a register, the bytes as the S4 sent them, -1 if not read yet.
	 */
	int value(String address) {
		String hex = registers.get(address);
		if (hex == null || hex.isEmpty()) {
			return -1;
		}
		try {
			return Integer.parseInt(hex, 16);
		} catch (NumberFormatException ex) {
			return -1;
		}
	}

	/**
	 * Value of a register pair where the S4 stores the high byte first, i.e. at the lower address.
	 */
	int highFirst(String address) {
		int value = value(address);
		if (value < 0) {
			return -1;
		}
		return ((value & 0xFF) << 8) | (value >> 8);
	}

	private String raw(String address) {
		String hex = registers.get(address);
		return hex == null ? "–" : hex;
	}

	public String describe() {
		Measurement m = app;
		StringBuilder text = new StringBuilder();

		text.append(String.format(Locale.US, "REC %s · S4 %s\n", name, version));

		int dm = value("054");
		int meters = value("055");
		text.append(String.format(Locale.US, "dist   app %5d m   S4 %s  fine %s\n",
				m.getDistance(), number(value("057")), meters < 0 ? "–" : meters + "." + (dm < 0 ? "?" : dm)));

		text.append(String.format(Locale.US, "time   app %s   S4 tenths %s\n",
				clock(m.getDuration()), raw("1E0")));

		text.append(String.format(Locale.US, "stroke app %5d     S4 %s  SS %d SE %d\n",
				m.getStrokes(), number(value("140")), strokeStarts, strokeEnds));

		int average = value("142");
		int pull = value("143");
		text.append(String.format(Locale.US, "rate   app %5d     S4 %s  142 %s → %s spm\n",
				m.getStrokeRate(), number(value("1A9")), raw("142"),
				average > 0 ? String.format(Locale.US, "%.1f", 60f / (average * 0.025f)) : "–"));

		text.append(String.format(Locale.US, "ratio  app %5d     S4 143 %s  %s\n",
				m.getStrokeRatio(), raw("143"),
				average > 0 && pull > 0 ? String.format(Locale.US, "%.2f", (average - pull) * 1.25f / pull) : "–"));

		int split = highFirst("1A5");
		text.append(String.format(Locale.US, "split  app %s   S4 1A5 %s  %s\n",
				m.getSpeed() > 0 ? clock(Math.round(50000f / m.getSpeed())) : "  –  ", raw("1A5"),
				split > 0 ? clock(split) : "–"));

		text.append(String.format(Locale.US, "speed  app %5d     S4 14A %s  148 %s\n",
				m.getSpeed(), number(value("14A")), number(value("148"))));

		text.append(String.format(Locale.US, "power  app %5d W   S4 088 %s\n",
				m.getPower(), number(value("088"))));

		text.append(String.format(Locale.US, "energy app %5d     S4 08A %s\n",
				m.getEnergy(), number(value("08A"))));

		text.append(String.format(Locale.US, "pulses %d/s  total %d · cal %s/%s · tank %s",
				pulsesPerSecond, pulses, number(value("083")), number(value("084")), number(value("0A9"))));

		return text.toString();
	}

	private static String number(int value) {
		return value < 0 ? "–" : Integer.toString(value);
	}

	private static String clock(int seconds) {
		return String.format(Locale.US, "%2d:%02d", seconds / 60, seconds % 60);
	}
}
