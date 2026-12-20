package svenmeier.coxswain.analytics;

import android.content.Context;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import svenmeier.coxswain.Gym;
import svenmeier.coxswain.gym.Difficulty;
import svenmeier.coxswain.gym.Measurement;
import svenmeier.coxswain.gym.Presets;
import svenmeier.coxswain.gym.Program;
import svenmeier.coxswain.gym.Segment;
import svenmeier.coxswain.gym.Workout;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AnalyticsTest {

	private Context context;

	private long now = 1_765_000_000_000L;

	private Analytics analytics;

	@Before
	public void setUp() {
		context = ApplicationProvider.getApplicationContext();
		Analytics.reset();
		Analytics.clock = new Analytics.Clock() {
			@Override
			public long now() {
				return now;
			}
		};
		analytics = Analytics.get(context);
		analytics.getQueue().clear();
	}

	@After
	public void tearDown() {
		Analytics.reset();
	}

	@Test
	public void identity() throws Exception {
		String user = analytics.getAnonymousId();
		assertNotNull(user);

		analytics.onActivityStarted();
		String first = analytics.getSessionId();

		// a quick switch to another app continues the app session
		analytics.onActivityStopped();
		now += TimeUnit.MINUTES.toMillis(10);
		analytics.onActivityStarted();
		assertEquals(first, analytics.getSessionId());

		// back after an hour: a new app session, same user
		analytics.onActivityStopped();
		long left = now;
		now += TimeUnit.HOURS.toMillis(1);
		analytics.onActivityStarted();
		String second = analytics.getSessionId();
		assertNotEquals(first, second);

		// the user stays across app restarts
		Analytics.reset();
		analytics = Analytics.get(context);
		assertEquals(user, analytics.getAnonymousId());

		List<JSONObject> events = rows(AnalyticsQueue.EVENTS);
		assertEquals("Session Started", events.get(0).getString("event_name"));
		assertEquals(first, events.get(0).getString("session_id"));
		assertEquals("Session Ended", events.get(1).getString("event_name"));
		assertEquals(first, events.get(1).getString("session_id"));
		assertEquals(Analytics.timestamp(left), events.get(1).getString("event_ts"));
		assertEquals(10 * 60, events.get(1).getJSONObject("properties").getInt("duration_s"));
		assertEquals("Session Started", events.get(2).getString("event_name"));
		assertEquals(second, events.get(2).getString("session_id"));
		for (JSONObject event : events) {
			assertEquals(user, event.getString("anonymous_id"));
		}
	}

	@Test
	public void rowerConnection() throws Exception {
		analytics.onRowerConnection(null, true, "usb");
		now += 1500;
		analytics.onRowerConnection("WaterRower S4", false, "usb");
		analytics.onRowerConnection(null, false, "usb");
		analytics.onRowerConnection(null, true, "bluetooth");
		analytics.onRowerConnection(null, false, "bluetooth");

		List<String> names = names(rows(AnalyticsQueue.EVENTS));
		assertEquals("[Session Started, Rower Connected, Rower Connection Lost, Rower Connection Failed]", names.toString());
		JSONObject connected = rows(AnalyticsQueue.EVENTS).get(1).getJSONObject("properties");
		assertEquals("usb", connected.getString("connection"));
		assertEquals(1.5, connected.getDouble("seconds_to_connect"), 0.01);
	}

	@Test
	public void heartRate() throws Exception {
		analytics.onPulse("bluetooth", 88);
		analytics.onPulse("bluetooth", 90);
		ShadowLooper.idleMainLooper();
		ShadowLooper.idleMainLooper(Analytics.PULSE_TIMEOUT + 1000, TimeUnit.MILLISECONDS);

		List<String> names = names(rows(AnalyticsQueue.EVENTS));
		assertEquals("[Session Started, Heart Rate Connected, Heart Rate Connection Lost]", names.toString());
	}

	@Test
	public void strokesAndSummary() throws Exception {
		Program program = new Program("Intervals");
		program.getSegment(0).setDuration(60).setStrokeRate(24);
		program.addSegment(new Segment(Difficulty.EASY).setDistance(500).setSpeed(400));

		RowRecorder.Info info = new RowRecorder.Info();
		info.workoutType = "custom";
		info.programName = "Intervals";
		info.segmentCount = 2;
		RowRecorder recorder = analytics.startWorkout(info);
		recorder.segmentStarted(0, program.getSegment(0), new Measurement());

		Measurement measurement = new Measurement();
		int[] rates = {20, 23, 24, 25, 28};
		for (int stroke = 1; stroke <= 25; stroke++) {
			now += 2500;
			measurement.setStrokes(stroke);
			measurement.setDuration(stroke * 2);
			measurement.setDistance(stroke * 10);
			measurement.setSpeed(400);
			measurement.setPower(150 + stroke);
			measurement.setStrokeRate(rates[stroke % rates.length]);
			measurement.setPulse(120);
			measurement.setStrokeRatio(20);
			float[] curve = {0f, 10f, 30f, 50f, 40f, 20f, 5f};
			recorder.onMeasured(measurement, program.getSegment(0), null, curve, stroke);
			// a second measurement without a new stroke adds nothing
			recorder.onMeasured(measurement, program.getSegment(0), null, curve, stroke);
		}
		recorder.segmentCompleted(measurement);
		recorder.segmentStarted(1, program.getSegment(1), measurement);

		Workout workout = new Workout();
		workout.start.set(now - 60000);
		workout.duration.set(50);
		workout.distance.set(250);
		workout.strokes.set(25);
		workout.energy.set(12);
		recorder.stop(workout, false, 160);
		assertEquals(null, analytics.getWorkoutId());

		List<JSONObject> strokes = rows(AnalyticsQueue.STROKES);
		assertEquals(25, strokes.size());
		JSONObject first = strokes.get(0);
		assertEquals(1, first.getInt("stroke_number"));
		assertEquals(125.0, first.getDouble("split_500m_s"), 0.01);
		assertEquals(4.0, first.getDouble("speed_mps"), 0.01);
		assertEquals(2.0, first.getDouble("stroke_ratio"), 0.01);
		assertEquals(24, first.getInt("target_stroke_rate"));
		assertEquals(7, first.getJSONArray("force_curve").length());
		assertEquals(50.0, first.getDouble("peak_force"), 0.01);
		Map<String, Integer> onTarget = new HashMap<>();
		for (JSONObject stroke : strokes) {
			String state = stroke.getString("on_target");
			onTarget.put(state, onTarget.containsKey(state) ? onTarget.get(state) + 1 : 1);
		}
		// 20 low, 23/24/25 ok, 28 high
		assertEquals(Integer.valueOf(5), onTarget.get("low"));
		assertEquals(Integer.valueOf(15), onTarget.get("ok"));
		assertEquals(Integer.valueOf(5), onTarget.get("high"));

		List<JSONObject> workouts = rows(AnalyticsQueue.WORKOUTS);
		assertEquals(1, workouts.size());
		JSONObject summary = workouts.get(0);
		assertEquals(recorder.workoutId, summary.getString("workout_id"));
		assertFalse(summary.getBoolean("completed"));
		assertEquals(25, summary.getInt("strokes"));
		assertEquals(160.0, summary.getDouble("avg_power_w"), 0.01);
		assertEquals(175, summary.getInt("max_power_w"));
		assertEquals(100.0, summary.getDouble("avg_split_500m_s"), 0.01);
		assertEquals(120, summary.getInt("max_pulse_bpm"));

		List<JSONObject> events = rows(AnalyticsQueue.EVENTS);
		assertEquals("[Session Started, Workout Started, Segment Started, Segment Completed, Segment Started, Workout Stopped]", names(events).toString());
		JSONObject completed = events.get(3).getJSONObject("properties");
		assertEquals(0.6, completed.getDouble("on_target_share"), 0.01);
		assertEquals("60 s", events.get(2).getJSONObject("properties").getString("target"));
		assertEquals("24 spm", events.get(2).getJSONObject("properties").getString("limit"));
		assertEquals("2:05 /500m", events.get(4).getJSONObject("properties").getString("limit"));
		for (JSONObject event : events.subList(1, events.size())) {
			assertEquals(recorder.workoutId, event.getString("workout_id"));
		}
	}

	@Test
	public void rowsMatchTheContract() throws Exception {
		Set<String> plan = planEvents();
		assertEquals(29, plan.size());
		Map<String, Map<String, Boolean>> tables = tables();

		// produce one of everything that does not need the gym
		analytics.onActivityStarted();
		analytics.screen("home");
		analytics.onRowerConnection(null, true, "usb");
		analytics.onRowerConnection("WaterRower S4", false, "usb");
		analytics.track("Just Row Started");
		RowRecorder.Info info = new RowRecorder.Info();
		info.workoutType = "just_row";
		info.programName = "Just Row";
		info.programPreset = "free_row";
		info.segmentCount = 1;
		info.openEnded = true;
		RowRecorder recorder = analytics.startWorkout(info);
		Measurement measurement = new Measurement();
		measurement.setStrokes(1);
		measurement.setSpeed(380);
		recorder.onMeasured(measurement, null, null, null, -1);
		Workout workout = new Workout();
		workout.duration.set(60);
		workout.distance.set(240);
		recorder.stop(workout, false, 0);
		Workout manual = new Workout();
		manual.start.set(now);
		manual.duration.set(600);
		manual.distance.set(2000);
		manual.strokes.set(200);
		analytics.manualRow(manual, "Just Row");
		PreferenceManager.getDefaultSharedPreferences(context).edit().putInt("preference_split_distance", 500).commit();

		for (String kind : AnalyticsExport.KINDS) {
			Map<String, Boolean> columns = tables.get(kind);
			List<JSONObject> rows = rows(kind);
			assertFalse(kind, rows.isEmpty());
			for (JSONObject row : rows) {
				for (Iterator<String> keys = row.keys(); keys.hasNext(); ) {
					String key = keys.next();
					assertTrue(kind + " has no column " + key, columns.containsKey(key));
				}
				for (Map.Entry<String, Boolean> column : columns.entrySet()) {
					if (column.getValue() && !column.getKey().equals("received_ts")) {
						assertTrue(kind + " misses " + column.getKey() + " in " + row, row.has(column.getKey()) && !row.isNull(column.getKey()));
					}
				}
				if (kind.equals(AnalyticsQueue.EVENTS)) {
					assertTrue("not in the tracking plan: " + row.getString("event_name"), plan.contains(row.getString("event_name")));
					assertTrue(row.getString("event_ts").endsWith("Z"));
				}
			}
		}
		assertTrue(names(rows(AnalyticsQueue.EVENTS)).contains("Setting Changed"));
		assertEquals("manual", rows(AnalyticsQueue.WORKOUTS).get(1).getString("workout_type"));
	}

	@Test
	public void export() throws Exception {
		analytics.track("Just Row Started");
		analytics.track("Top Rows Viewed");

		ByteArrayOutputStream out = new ByteArrayOutputStream();
		AnalyticsExport.Result result = new AnalyticsExport(analytics).write(out);
		assertEquals(3, result.count(AnalyticsQueue.EVENTS));
		assertEquals(0, result.count(AnalyticsQueue.STROKES));

		Map<String, List<String>> files = unzip(out.toByteArray());
		assertEquals(3, files.get("events.ndjson").size());
		assertEquals(0, files.get("strokes.ndjson").size());
		assertEquals("Just Row Started", new JSONObject(files.get("events.ndjson").get(1)).getString("event_name"));

		// only new rows the next time
		assertFalse(new AnalyticsExport(analytics).hasRows());
		analytics.track("Workout History Viewed");
		out = new ByteArrayOutputStream();
		result = new AnalyticsExport(analytics).write(out);
		assertEquals(1, result.total());

		// for the collector check in warehouse/collector
		File dir = new File("build/analytics-export");
		dir.mkdirs();
	}

	@Test
	public void gymRow() throws Exception {
		java.lang.reflect.Field field = Gym.class.getDeclaredField("instance");
		field.setAccessible(true);
		field.set(null, null);
		final Gym gym = Gym.instance(context);
		for (int i = 0; i < 100 && gym.getPrograms().count() < Presets.all().size(); i++) {
			Thread.sleep(50);
		}
		Thread.sleep(200);
		analytics.getQueue().clear();

		gym.setConnection(null, true);
		gym.setConnection("WaterRower S4", false);
		gym.select(gym.getFreeRow());

		Measurement measurement = new Measurement();
		for (int second = 1; second <= 30; second++) {
			now += 1000;
			measurement.setDuration(second);
			measurement.setDistance(second * 4);
			measurement.setSpeed(400);
			measurement.setPower(160);
			measurement.setStrokeRate(24);
			measurement.setStrokes(second * 24 / 60);
			gym.onMeasured(new Measurement(measurement));
		}
		gym.deselect();

		List<JSONObject> events = rows(AnalyticsQueue.EVENTS);
		List<String> names = names(events);
		assertTrue(names.toString(), names.contains("Rower Connected"));
		assertTrue(names.toString(), names.contains("Program Selected"));
		assertTrue(names.toString(), names.contains("Workout Started"));
		assertTrue(names.toString(), names.contains("Workout Completed"));
		for (JSONObject event : events) {
			if (event.getString("event_name").equals("Workout Started")) {
				assertEquals("just_row", event.getJSONObject("properties").getString("workout_type"));
			}
		}
		assertEquals(12, rows(AnalyticsQueue.STROKES).size());
		JSONObject summary = rows(AnalyticsQueue.WORKOUTS).get(0);
		assertTrue(summary.getBoolean("completed"));
		assertEquals("just_row", summary.getString("workout_type"));
		assertEquals(120, summary.getInt("distance_m"));

		// write a real export for the collector's contract check
		File file = new File("build/analytics-export/export.zip");
		file.getParentFile().mkdirs();
		java.io.FileOutputStream out = new java.io.FileOutputStream(file);
		try {
			new AnalyticsExport(analytics).write(out);
		} finally {
			out.close();
		}
	}

	// --- helpers -------------------------------------------------------------------------------

	private List<JSONObject> rows(String kind) throws Exception {
		analytics.flush();
		List<JSONObject> rows = new ArrayList<>();
		for (AnalyticsQueue.Row row : analytics.getQueue().unexported(0, 100000)) {
			if (row.kind.equals(kind)) {
				rows.add(new JSONObject(row.json));
			}
		}
		return rows;
	}

	private static List<String> names(List<JSONObject> events) throws Exception {
		List<String> names = new ArrayList<>();
		for (JSONObject event : events) {
			names.add(event.getString("event_name"));
		}
		return names;
	}

	private static Map<String, List<String>> unzip(byte[] bytes) throws IOException {
		Map<String, List<String>> files = new HashMap<>();
		ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes));
		ZipEntry entry;
		while ((entry = zip.getNextEntry()) != null) {
			List<String> lines = new ArrayList<>();
			BufferedReader reader = new BufferedReader(new InputStreamReader(zip, "UTF-8"));
			String line;
			while ((line = reader.readLine()) != null) {
				if (!line.isEmpty()) {
					lines.add(line);
				}
			}
			files.put(entry.getName(), lines);
		}
		return files;
	}

	private static File warehouse(String path) {
		File file = new File("../warehouse/" + path);
		if (!file.exists()) {
			file = new File("warehouse/" + path);
		}
		return file;
	}

	/**
	 * Event names from the tracking plan.
	 */
	private static Set<String> planEvents() throws IOException {
		Set<String> names = new HashSet<>();
		BufferedReader reader = new BufferedReader(new FileReader(warehouse("tracking-plan.yaml")));
		try {
			boolean events = false;
			Pattern pattern = Pattern.compile("^  ([A-Z][A-Za-z ]+):\\s*$");
			String line;
			while ((line = reader.readLine()) != null) {
				if (line.startsWith("events:")) {
					events = true;
				} else if (events) {
					Matcher matcher = pattern.matcher(line);
					if (matcher.matches()) {
						names.add(matcher.group(1));
					}
				}
			}
		} finally {
			reader.close();
		}
		return names;
	}

	/**
	 * Columns of the raw tables, name to NOT NULL.
	 */
	private static Map<String, Map<String, Boolean>> tables() throws IOException {
		Map<String, Map<String, Boolean>> tables = new HashMap<>();
		BufferedReader reader = new BufferedReader(new FileReader(warehouse("bigquery/001_raw_tables.sql")));
		try {
			Pattern table = Pattern.compile("CREATE TABLE IF NOT EXISTS coxswain_raw\\.(\\w+) \\(");
			Pattern column = Pattern.compile("^  (\\w+)\\s+(STRING|TIMESTAMP|INT64|FLOAT64|BOOL|JSON|ARRAY<FLOAT64>)(.*)$");
			Map<String, Boolean> current = null;
			String line;
			while ((line = reader.readLine()) != null) {
				Matcher matcher = table.matcher(line);
				if (matcher.find()) {
					current = new HashMap<>();
					tables.put(matcher.group(1), current);
					continue;
				}
				if (current != null) {
					matcher = column.matcher(line);
					if (matcher.matches()) {
						current.put(matcher.group(1), matcher.group(3).contains("NOT NULL"));
					} else if (line.startsWith(")")) {
						current = null;
					}
				}
			}
		} finally {
			reader.close();
		}
		return tables;
	}
}
