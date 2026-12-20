/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package svenmeier.coxswain.coach;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import propoid.db.Order;
import propoid.db.Range;
import propoid.db.aspect.Row;
import svenmeier.coxswain.Bests;
import svenmeier.coxswain.Diagnostics;
import svenmeier.coxswain.Gym;
import svenmeier.coxswain.gym.Difficulty;
import svenmeier.coxswain.gym.Program;
import svenmeier.coxswain.gym.Segment;
import svenmeier.coxswain.gym.Workout;

/**
 * A training plan made by Claude: the user's goal, a check-in summary to share with the Claude app,
 * and the import of the plan Claude replies with.
 * <p>
 * Nothing is sent anywhere by the app itself: the check-in is shared through Android's share sheet
 * and the plan comes back through the share sheet or the clipboard.
 */
public class Coach {

	public static final int FORMAT = 1;

	private static final String PREFERENCES = "coach";

	private static final String GOAL = "goal";
	private static final String PER_WEEK = "perWeek";
	private static final String WEEKS = "weeks";
	private static final String NOTES = "notes";
	private static final String LAST_CHECK_IN = "lastCheckIn";
	private static final String PLAN = "plan";

	private static final int MAX_PROGRAMS = 28;
	private static final int MAX_SEGMENTS = 40;

	private final SharedPreferences preferences;

	public Coach(Context context) {
		this.preferences = context.getApplicationContext().getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
	}

	public String getGoal() {
		return preferences.getString(GOAL, "");
	}

	public int getPerWeek() {
		return preferences.getInt(PER_WEEK, 0);
	}

	public String getNotes() {
		return preferences.getString(NOTES, "");
	}

	/**
	 * Weeks each plan should cover, 1 to 4.
	 */
	public int getWeeks() {
		return Math.max(1, Math.min(4, preferences.getInt(WEEKS, 1)));
	}

	public void setWeeks(int weeks) {
		preferences.edit().putInt(WEEKS, Math.max(1, Math.min(4, weeks))).apply();
	}

	public void setGoal(String goal, int perWeek, String notes) {
		preferences.edit()
				.putString(GOAL, goal.trim())
				.putInt(PER_WEEK, perWeek)
				.putString(NOTES, notes.trim())
				.apply();
	}

	public boolean hasGoal() {
		return getGoal().length() > 0;
	}

	public long getLastCheckIn() {
		return preferences.getLong(LAST_CHECK_IN, 0);
	}

	public void checkedIn() {
		preferences.edit().putLong(LAST_CHECK_IN, System.currentTimeMillis()).apply();
	}

	/**
	 * The current plan, never {@code null}.
	 */
	public Plan getPlan() {
		String json = preferences.getString(PLAN, null);
		if (json != null) {
			try {
				return Plan.fromStored(new JSONObject(json));
			} catch (JSONException ex) {
				Diagnostics.log("coach plan unreadable", ex);
			}
		}
		return new Plan();
	}

	private void setPlan(Plan plan) {
		try {
			preferences.edit().putString(PLAN, plan.toStored().toString()).apply();
		} catch (JSONException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/**
	 * Remove the plan: its sessions stay as the user's own programs.
	 */
	public void clearPlan() {
		preferences.edit().remove(PLAN).apply();
	}

	/**
	 * Ids of the programs belonging to the current plan.
	 */
	public Set<Long> getPlanProgramIds() {
		Set<Long> ids = new HashSet<>();
		for (Session session : getPlan().sessions) {
			ids.add(session.programId);
		}
		return ids;
	}

	/**
	 * A session of a plan.
	 */
	public static class Session {
		public long programId;
		public String day = "";
		public String notes = "";

		/**
		 * Transient: the program parsed from Claude's reply or looked up for display.
		 */
		public Program program;

		/**
		 * Transient: start of the last workout of the program, 0 if not rowed yet.
		 */
		public long rowed;

		/**
		 * Transient: a doubt about the parsed program, {@code null} if none.
		 */
		public String warning;

		/**
		 * Transient: start of the day this session is planned for, 0 if its day is unknown.
		 */
		public long date;
	}

	/**
	 * A plan, as stored or as parsed from Claude's reply.
	 */
	public static class Plan {
		public String summary = "";
		public long imported;

		/**
		 * The check-in the plan answers, 0 if unknown: the plan starts on that day.
		 */
		public long checkIn;
		public final List<Session> sessions = new ArrayList<>();

		public boolean isEmpty() {
			return sessions.isEmpty();
		}

		JSONObject toStored() throws JSONException {
			JSONObject object = new JSONObject();
			object.put("summary", summary);
			object.put("imported", imported);
			object.put("checkIn", checkIn);
			JSONArray array = new JSONArray();
			for (Session session : sessions) {
				JSONObject item = new JSONObject();
				item.put("id", session.programId);
				item.put("day", session.day);
				item.put("notes", session.notes);
				array.put(item);
			}
			object.put("sessions", array);
			return object;
		}

		static Plan fromStored(JSONObject object) throws JSONException {
			Plan plan = new Plan();
			plan.summary = object.optString("summary", "");
			plan.imported = object.optLong("imported", 0);
			plan.checkIn = object.optLong("checkIn", 0);
			JSONArray array = object.optJSONArray("sessions");
			if (array != null) {
				for (int i = 0; i < array.length(); i++) {
					JSONObject item = array.getJSONObject(i);
					Session session = new Session();
					session.programId = item.getLong("id");
					session.day = item.optString("day", "");
					session.notes = item.optString("notes", "");
					plan.sessions.add(session);
				}
			}
			return plan;
		}
	}

	/**
	 * Look up the programs of the current plan and when they were last rowed. Call off the main thread.
	 * Sessions whose program was deleted are dropped.
	 */
	public Plan loadPlan(Gym gym) {
		Plan plan = getPlan();

		schedule(plan);

		Map<Long, Program> programs = new HashMap<>();
		for (Program program : new ArrayList<>(gym.getPrograms().list())) {
			programs.put(Row.getID(program), program);
		}

		// rows count from the first day of the plan, e.g. a row logged by hand after the import
		Calendar first = Calendar.getInstance();
		first.setTimeInMillis(plan.checkIn > 0 ? plan.checkIn : plan.imported);
		startOfDay(first);
		long since = first.getTimeInMillis();

		List<Session> found = new ArrayList<>();
		for (Session session : plan.sessions) {
			session.program = programs.get(session.programId);
			if (session.program != null) {
				propoid.db.Match<Workout> match = gym.getWorkouts(session.program);
				Workout last = match.first(Order.descending(match.getPrototype().start));
				if (last != null && last.start.get() != null && last.start.get() >= since) {
					session.rowed = last.start.get();
				}
				found.add(session);
			}
		}
		plan.sessions.clear();
		plan.sessions.addAll(found);
		return plan;
	}

	/**
	 * Give each session a date: the next day with its weekday, in plan order, starting on the day the plan was imported.
	 */
	static void schedule(Plan plan) {
		Calendar cursor = Calendar.getInstance();
		cursor.setTimeInMillis(plan.checkIn > 0 ? plan.checkIn : plan.imported);
		startOfDay(cursor);

		for (Session session : plan.sessions) {
			int weekday = weekday(session.day);
			if (weekday < 0) {
				session.date = 0;
				continue;
			}
			while (cursor.get(Calendar.DAY_OF_WEEK) != weekday) {
				cursor.add(Calendar.DATE, 1);
			}
			session.date = cursor.getTimeInMillis();
			cursor.add(Calendar.DATE, 1);
		}
	}

	public static void startOfDay(Calendar calendar) {
		calendar.set(Calendar.HOUR_OF_DAY, 0);
		calendar.set(Calendar.MINUTE, 0);
		calendar.set(Calendar.SECOND, 0);
		calendar.set(Calendar.MILLISECOND, 0);
	}

	public static long today() {
		Calendar calendar = Calendar.getInstance();
		startOfDay(calendar);
		return calendar.getTimeInMillis();
	}

	private static final String[][] WEEKDAYS = {
			{"sun", "so", "dim"}, {"mon", "mo", "lun"}, {"tue", "di", "mar"}, {"wed", "mi", "mer"},
			{"thu", "do", "jeu"}, {"fri", "fr", "ven"}, {"sat", "sa", "sam"}};

	/**
	 * The {@link Calendar} weekday of a name like "Mon", "Monday", "W2 Mon" or "Di", -1 if unknown.
	 */
	static int weekday(String day) {
		if (day == null) {
			return -1;
		}
		String[] words = day.trim().toLowerCase(Locale.ROOT).split("[^\\p{L}]+");
		for (int w = words.length - 1; w >= 0; w--) {
			String word = words[w];
			if (word.length() < 2) {
				continue;
			}
			for (int d = 0; d < WEEKDAYS.length; d++) {
				for (String prefix : WEEKDAYS[d]) {
					if (word.startsWith(prefix) && (prefix.length() >= 3 || word.length() <= 3 || word.equals(prefix))) {
						return Calendar.SUNDAY + d;
					}
				}
			}
		}
		return -1;
	}

	/**
	 * Replace the current plan with a new one. Call off the main thread.
	 * <p>
	 * Sessions of the old plan that were never rowed are deleted, the others stay as the user's own
	 * programs, so no workout history is lost. The user's other programs are never touched.
	 */
	public void apply(Gym gym, Plan plan) {
		Set<Long> old = getPlanProgramIds();

		// new programs first, so at least one program always exists
		for (Session session : plan.sessions) {
			gym.mergeProgram(session.program);
			session.programId = Row.getID(session.program);
		}
		plan.imported = System.currentTimeMillis();
		long checkIn = getLastCheckIn();
		if (checkIn > 0 && checkIn <= plan.imported && plan.imported - checkIn < 7L * 24 * 3600 * 1000) {
			plan.checkIn = checkIn;
		}
		setPlan(plan);

		int deleted = 0;
		for (Program program : new ArrayList<>(gym.getPrograms().list())) {
			long id = Row.getID(program);
			if (old.contains(id) == false || program.preset.get() != null) {
				continue;
			}
			if (gym.program != null && Row.getID(gym.program) == id) {
				continue;
			}
			if (gym.getWorkouts(program).count() == 0) {
				gym.delete(program);
				deleted++;
			}
		}
		Diagnostics.log("coach plan applied, sessions " + plan.sessions.size() + ", old unused deleted " + deleted);
	}

	/**
	 * Thrown when Claude's reply holds no plan that can be imported.
	 */
	public static class PlanException extends Exception {
		public PlanException(String message) {
			super(message);
		}
	}

	/**
	 * Find and read a plan in Claude's reply. Accepts the plan object asked for in the check-in,
	 * a list of programs or a single program as in a {@code .coxswain} file, optionally inside a code block.
	 */
	public static Plan parse(String text) throws PlanException {
		if (text == null || text.trim().isEmpty()) {
			throw new PlanException("The text is empty.");
		}

		PlanException failure = null;

		// every code block holding a plan, Claude may split a longer plan into several
		Plan merged = null;
		Set<String> seen = new HashSet<>();
		for (String block : codeBlocks(text)) {
			if (seen.add(block) == false) {
				continue;
			}
			try {
				Plan plan = toPlan(new JSONTokener(block).nextValue());
				if (merged == null) {
					merged = plan;
				} else {
					if (plan.summary.length() > 0 && merged.summary.contains(plan.summary) == false) {
						merged.summary = merged.summary.length() == 0 ? plan.summary : merged.summary + " " + plan.summary;
					}
					merged.sessions.addAll(plan.sessions);
				}
			} catch (JSONException ex) {
				if (failure == null) {
					failure = new PlanException("The plan is not valid JSON: " + ex.getMessage());
				}
			} catch (PlanException ex) {
				failure = ex;
			}
		}
		if (merged != null) {
			if (merged.sessions.size() > MAX_PROGRAMS) {
				throw new PlanException("The plan has " + merged.sessions.size() + " sessions, at most " + MAX_PROGRAMS + " are allowed.");
			}
			return merged;
		}

		// no code block: the outermost braces
		for (String candidate : bareCandidates(text)) {
			try {
				Object json = new JSONTokener(candidate).nextValue();
				return toPlan(json);
			} catch (JSONException ex) {
				if (failure == null) {
					failure = new PlanException("The plan is not valid JSON: " + ex.getMessage());
				}
			} catch (PlanException ex) {
				failure = ex;
			}
		}
		if (failure == null) {
			failure = new PlanException("No plan found. Copy Claude's whole reply, including the JSON block.");
		}
		throw failure;
	}

	private static List<String> codeBlocks(String text) {
		List<String> candidates = new ArrayList<>();

		int index = 0;
		while (true) {
			int open = text.indexOf("```", index);
			if (open < 0) {
				break;
			}
			int lineEnd = text.indexOf('\n', open);
			if (lineEnd < 0) {
				break;
			}
			int close = text.indexOf("```", lineEnd);
			if (close < 0) {
				close = text.length();
			}
			String block = text.substring(lineEnd + 1, close).trim();
			if (block.startsWith("{") || block.startsWith("[")) {
				candidates.add(block);
			}
			index = Math.min(text.length(), close + 3);
		}
		return candidates;
	}

	private static List<String> bareCandidates(String text) {
		List<String> candidates = new ArrayList<>();

		int brace = text.indexOf('{');
		int lastBrace = text.lastIndexOf('}');
		if (brace >= 0 && lastBrace > brace) {
			candidates.add(text.substring(brace, lastBrace + 1));
		}
		int bracket = text.indexOf('[');
		int lastBracket = text.lastIndexOf(']');
		if (bracket >= 0 && lastBracket > bracket) {
			candidates.add(text.substring(bracket, lastBracket + 1));
		}
		return candidates;
	}

	private static Plan toPlan(Object json) throws JSONException, PlanException {
		Plan plan = new Plan();

		JSONArray programs;
		if (json instanceof JSONObject) {
			JSONObject object = (JSONObject) json;
			if (object.has("programs")) {
				plan.summary = object.optString("summary", "").trim();
				programs = object.getJSONArray("programs");
			} else if (object.has("segments")) {
				programs = new JSONArray().put(object);
			} else {
				throw new PlanException("The JSON has no \"programs\".");
			}
		} else if (json instanceof JSONArray) {
			programs = (JSONArray) json;
		} else {
			throw new PlanException("No plan found.");
		}

		if (programs.length() == 0) {
			throw new PlanException("The plan has no sessions.");
		}
		if (programs.length() > MAX_PROGRAMS) {
			throw new PlanException("The plan has " + programs.length() + " sessions, at most " + MAX_PROGRAMS + " are allowed.");
		}

		for (int p = 0; p < programs.length(); p++) {
			plan.sessions.add(toSession(programs.getJSONObject(p), p + 1));
		}
		return plan;
	}

	private static Session toSession(JSONObject object, int number) throws JSONException, PlanException {
		Session session = new Session();
		session.day = object.optString("day", "").trim();
		session.notes = object.optString("notes", "").trim();

		String name = object.optString("name", "").trim();
		if (name.isEmpty()) {
			name = "Plan session " + number;
		}
		if (name.length() > 40) {
			name = name.substring(0, 40).trim();
		}

		JSONArray segments = object.optJSONArray("segments");
		if (segments == null || segments.length() == 0) {
			throw new PlanException("\"" + name + "\" has no segments.");
		}
		if (segments.length() > MAX_SEGMENTS) {
			throw new PlanException("\"" + name + "\" has too many segments.");
		}

		Program program = new Program();
		program.name.set(name);
		program.segments.set(new ArrayList<Segment>());
		List<String> rates = new ArrayList<>();
		for (int s = 0; s < segments.length(); s++) {
			JSONObject json = segments.getJSONObject(s);
			Segment segment = toSegment(json, name, s + 1);
			program.addSegment(segment);

			// both pace and rate given: keep the rate in the notes
			if (segment.speed.get() > 0 && positive(json, "strokeRate")) {
				String rate = Math.round(json.optDouble("strokeRate")) + " spm";
				if (rates.contains(rate) == false) {
					rates.add(rate);
				}
			}
		}
		if (rates.isEmpty() == false && session.notes.contains(rates.get(0).replace(" spm", "")) == false) {
			session.notes = (session.notes + " Rate " + android.text.TextUtils.join(" / ", rates) + " at pace.").trim();
		}
		session.program = program;
		session.warning = checkRepeats(program);

		return session;
	}

	private static final java.util.regex.Pattern REPEATS = java.util.regex.Pattern.compile("(\\d+)\\s*[x×]\\s*(\\d+)\\s*(min|m|')?", java.util.regex.Pattern.CASE_INSENSITIVE);

	/**
	 * Does a name like "8x500 m" or "4x4 min" match the segments.
	 */
	static String checkRepeats(Program program) {
		java.util.regex.Matcher matcher = REPEATS.matcher(program.name.get());
		if (matcher.find() == false) {
			return null;
		}
		int count = Integer.parseInt(matcher.group(1));
		int size = Integer.parseInt(matcher.group(2));
		String unit = matcher.group(3) == null ? "" : matcher.group(3).toLowerCase(Locale.ROOT);
		boolean minutes = unit.equals("min") || unit.equals("'");

		int found = 0;
		for (Segment segment : program.getSegments()) {
			if (minutes ? segment.duration.get() == size * 60 : segment.distance.get() == size) {
				found++;
			}
		}
		if (found == count || (minutes == false && unit.isEmpty() && found == 0)) {
			return null;
		}
		return found + " × " + size + (minutes ? " min" : " m") + ", not " + count;
	}

	private static Segment toSegment(JSONObject object, String name, int number) throws PlanException {
		String where = "\"" + name + "\", segment " + number;

		Segment segment = new Segment();

		String difficulty = object.optString("difficulty", "EASY").trim().toUpperCase(Locale.ROOT);
		try {
			Difficulty value = Difficulty.valueOf(difficulty);
			segment.difficulty.set(value == Difficulty.NONE ? Difficulty.EASY : value);
		} catch (IllegalArgumentException ex) {
			throw new PlanException(where + ": unknown difficulty " + difficulty + ".");
		}

		if (positive(object, "distance")) {
			segment.setDistance(bounded(object, "distance", 1, 100000, where));
		} else if (positive(object, "duration")) {
			segment.setDuration(bounded(object, "duration", 1, 6 * 3600, where));
		} else if (positive(object, "strokes")) {
			segment.setStrokes(bounded(object, "strokes", 1, 20000, where));
		} else if (positive(object, "energy")) {
			segment.setEnergy(bounded(object, "energy", 1, 10000, where));
		} else {
			throw new PlanException(where + ": needs a distance, duration, strokes or energy.");
		}

		// a segment holds one limit only: a pace beats a stroke rate
		segment.clearLimit();
		if (object.has("split") && object.optString("split", "").trim().length() > 0) {
			int seconds = split(object.optString("split"), where);
			// cm per second
			segment.setSpeed(Math.round(50000f / seconds));
		} else if (positive(object, "strokeRate")) {
			segment.setStrokeRate(bounded(object, "strokeRate", 10, 60, where));
		} else if (positive(object, "speed")) {
			segment.setSpeed(bounded(object, "speed", 50, 1000, where));
		} else if (positive(object, "pulse")) {
			segment.setPulse(bounded(object, "pulse", 40, 220, where));
		} else if (positive(object, "power")) {
			segment.setPower(bounded(object, "power", 1, 1500, where));
		}

		return segment;
	}

	private static boolean positive(JSONObject object, String key) {
		return object.optDouble(key, 0) > 0;
	}

	private static int bounded(JSONObject object, String key, int min, int max, String where) throws PlanException {
		int value = (int) Math.round(object.optDouble(key, 0));
		if (value < min || value > max) {
			throw new PlanException(where + ": " + key + " " + value + " is out of range (" + min + "–" + max + ").");
		}
		return value;
	}

	/**
	 * Parse a split per 500 m like "2:05" or "2:05.5".
	 */
	static int split(String text, String where) throws PlanException {
		try {
			String[] parts = text.trim().split(":");
			int seconds;
			if (parts.length == 2) {
				seconds = Integer.parseInt(parts[0].trim()) * 60 + Math.round(Float.parseFloat(parts[1].trim()));
			} else {
				seconds = Math.round(Float.parseFloat(parts[0].trim()));
			}
			if (seconds < 60 || seconds > 600) {
				throw new NumberFormatException();
			}
			return seconds;
		} catch (NumberFormatException ex) {
			throw new PlanException(where + ": split \"" + text + "\" is not like 2:05.");
		}
	}

	/**
	 * Build the check-in to share with Claude. Call off the main thread.
	 */
	public String checkIn(Context context, Gym gym) {
		StringBuilder text = new StringBuilder();
		SimpleDateFormat date = new SimpleDateFormat("EEE yyyy-MM-dd", Locale.US);
		long now = System.currentTimeMillis();

		text.append("Coxswain Deluxe check-in, ").append(date.format(new Date(now))).append("\n\n");
		text.append("I row indoors on a WaterRower S4 and log every row with the Android app Coxswain Deluxe. ")
				.append("Please be my rowing coach: look at my goal and my recent rows, then give me an updated training plan.\n\n");

		text.append("MY GOAL\n");
		text.append(hasGoal() ? getGoal() : "(no goal set yet: please suggest one based on my rows)").append("\n");
		if (getPerWeek() > 0) {
			text.append("Rows per week I can do: ").append(getPerWeek()).append("\n");
		}
		if (getNotes().length() > 0) {
			text.append("Notes: ").append(getNotes()).append("\n");
		}
		text.append("\n");

		Plan plan = loadPlan(gym);
		if (plan.isEmpty() == false) {
			text.append("CURRENT PLAN (from your last check-in on ").append(date.format(new Date(plan.imported))).append(")\n");
			if (plan.summary.length() > 0) {
				text.append("Your summary then: ").append(plan.summary).append("\n");
			}
			for (Session session : plan.sessions) {
				text.append("- ");
				if (session.day.length() > 0) {
					text.append(session.day).append(": ");
				}
				text.append(session.program.name.get()).append(" = ").append(describe(session.program));
				text.append(session.rowed > 0 ? " [done " + date.format(new Date(session.rowed)) + "]" : " [not rowed yet]");
				text.append("\n");
			}
			text.append("\n");
		}

		propoid.db.Match<Workout> all = gym.getAllWorkouts();
		List<Workout> workouts = new ArrayList<>(all.list(Range.limit(400), Order.descending(all.getPrototype().start)));

		appendBests(text, workouts, Bests.since(context), date);
		appendWeeks(text, workouts, now);
		appendRecent(text, gym, workouts, now, date);

		text.append("WHAT I NEED\n");
		int weeks = getWeeks();
		Calendar tomorrow = Calendar.getInstance();
		tomorrow.setTimeInMillis(now);
		tomorrow.add(Calendar.DATE, 1);
		text.append("Update my plan for the next ").append(weeks == 1 ? "week" : weeks + " weeks")
				.append(", starting tomorrow (").append(date.format(tomorrow.getTime())).append("). ");
		if (getPerWeek() > 0) {
			int total = getPerWeek() * weeks;
			text.append("I row ").append(getPerWeek()).append(" times per week, so the plan must have exactly ").append(total)
					.append(" sessions, one program for each. ");
		} else {
			text.append("Pick how many sessions per week fit my recent volume and include a program for every one of them. ");
		}
		text.append("Keep it realistic for my recent volume, tell me briefly what changed and why, and include warm-up and cool-down.\n\n");
		text.append("Then give the plan as ONE json code block in exactly this format, so the app can import it:\n");
		text.append("```json\n");
		text.append("{\"coxswainPlan\": ").append(FORMAT).append(", \"summary\": \"one or two sentences on this plan's focus\",\n");
		text.append(" \"programs\": [\n");
		text.append("  {\"name\": \"Mon · 4x500 m\", \"day\": \"Mon\", \"notes\": \"short coaching cue\", \"segments\": [\n");
		text.append("    {\"difficulty\": \"EASY\", \"duration\": 600},\n");
		text.append("    {\"difficulty\": \"HARD\", \"distance\": 500, \"split\": \"1:58\"},\n");
		text.append("    {\"difficulty\": \"REST\", \"duration\": 120},\n");
		text.append("    {\"difficulty\": \"EASY\", \"duration\": 300, \"strokeRate\": 20}\n");
		text.append("  ]}\n");
		text.append(" ]}\n");
		text.append("```\n");
		text.append("Rules for the JSON: one program per session, in the order I should row them, name at most 30 characters. ");
		if (weeks > 1) {
			text.append("Start each name with its week, like \"W2 Mon · 6k\", and set day to the weekday only. ");
		}
		text.append("")
				.append("difficulty is one of REST, EASY, MEDIUM, HARD, PEAK. ")
				.append("Each segment has exactly one target: distance (meters), duration (seconds), strokes, or energy (kcal). ")
				.append("Optionally one limit per segment that the app coaches me to stay above: split (per 500 m, \"m:ss\"), strokeRate (strokes/min), pulse (bpm) or power (watts); if you want both a pace and a rate, give the split and put the rate in notes. ")
				.append("Write rest intervals as REST segments with a duration. ")
				.append("Put ALL sessions in that single block, and count them before you answer. ")
				.append("Make the segments match the name: \"8x500 m\" needs eight 500 m work segments. ")
				.append("No comments inside the JSON.\n");

		return text.toString();
	}

	private void appendBests(StringBuilder text, List<Workout> workouts, long since, SimpleDateFormat date) {
		// best per program: longest distance for timed programs, fastest time otherwise
		Map<String, Workout> bests = new LinkedHashMap<>();
		Map<String, Boolean> timed = new HashMap<>();
		for (Workout workout : workouts) {
			if (workout.start.get() == null || workout.start.get() < since || workout.distance.get() <= 0) {
				continue;
			}
			Program program;
			try {
				program = workout.program.get();
			} catch (Exception deleted) {
				continue;
			}
			if (program == null || program.isOpen()) {
				continue;
			}
			String name = program.name.get();
			Boolean isTimed = timed.get(name);
			if (isTimed == null) {
				isTimed = program.isTimed();
				timed.put(name, isTimed);
			}
			Workout best = bests.get(name);
			if (best == null
					|| (isTimed && workout.distance.get() > best.distance.get())
					|| (isTimed == false && workout.duration.get() < best.duration.get())) {
				bests.put(name, workout);
			}
		}
		if (bests.isEmpty()) {
			return;
		}

		text.append("PERSONAL BESTS (per program)\n");
		int count = 0;
		for (Map.Entry<String, Workout> entry : bests.entrySet()) {
			Workout best = entry.getValue();
			text.append("- ").append(entry.getKey()).append(": ")
					.append(best.distance.get()).append(" m in ").append(time(best.duration.get()))
					.append(", split ").append(split(best)).append(" (").append(date.format(new Date(best.start.get()))).append(")\n");
			if (++count == 15) {
				break;
			}
		}
		text.append("\n");
	}

	private void appendWeeks(StringBuilder text, List<Workout> workouts, long now) {
		Calendar calendar = Calendar.getInstance();
		calendar.setTimeInMillis(now);
		calendar.set(Calendar.HOUR_OF_DAY, 0);
		calendar.set(Calendar.MINUTE, 0);
		calendar.set(Calendar.SECOND, 0);
		calendar.set(Calendar.MILLISECOND, 0);
		while (calendar.get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) {
			calendar.add(Calendar.DATE, -1);
		}

		SimpleDateFormat week = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
		StringBuilder lines = new StringBuilder();
		boolean any = false;
		for (int w = 0; w < 12; w++) {
			long from = calendar.getTimeInMillis();
			calendar.add(Calendar.DATE, 7);
			long to = calendar.getTimeInMillis();
			calendar.add(Calendar.DATE, -14);

			int distance = 0, duration = 0, count = 0;
			for (Workout workout : workouts) {
				Long start = workout.start.get();
				if (start != null && start >= from && start < to) {
					distance += workout.distance.get();
					duration += workout.duration.get();
					count++;
				}
			}
			any |= count > 0;
			lines.append("- week of ").append(week.format(new Date(from))).append(w == 0 ? " (this week)" : "").append(": ")
					.append(count).append(" rows, ").append(distance).append(" m, ").append(time(duration)).append("\n");
		}
		if (any) {
			text.append("WEEKLY TOTALS (last 12 weeks, newest first)\n").append(lines).append("\n");
		}
	}

	private void appendRecent(StringBuilder text, Gym gym, List<Workout> workouts, long now, SimpleDateFormat date) {
		long from = now - 42L * 24 * 60 * 60 * 1000;

		StringBuilder lines = new StringBuilder();
		int count = 0;
		for (Workout workout : workouts) {
			Long start = workout.start.get();
			if (start == null || start < from) {
				continue;
			}
			lines.append("- ").append(date.format(new Date(start))).append(" | ")
					.append(workout.programName("Free row")).append(" | ")
					.append(workout.distance.get()).append(" m | ")
					.append(time(workout.duration.get())).append(" | split ").append(split(workout));
			if (workout.duration.get() > 0 && workout.strokes.get() > 0) {
				lines.append(" | ").append(Math.round(workout.strokes.get() * 60f / workout.duration.get())).append(" spm");
			}
			if (workout.energy.get() > 0) {
				lines.append(" | ").append(workout.energy.get()).append(" kcal");
			}
			int[] pulse = pulse(gym, workout);
			if (pulse != null) {
				lines.append(" | HR avg ").append(pulse[0]).append(" max ").append(pulse[1]).append(" bpm");
			}
			lines.append("\n");
			if (++count == 60) {
				break;
			}
		}

		text.append("RECENT ROWS (last 6 weeks, newest first: date | program | distance | time | split per 500 m | stroke rate | energy | heart rate average and max, if a heart rate monitor was worn)\n");
		if (count == 0) {
			text.append("(none)\n");
		} else {
			text.append(lines);
		}
		text.append("\n");
	}

	/**
	 * Average and max heart rate of a workout from its snapshots, {@code null} if no pulse was measured.
	 */
	private static int[] pulse(Gym gym, Workout workout) {
		long sum = 0;
		int count = 0;
		int max = 0;
		try {
			for (svenmeier.coxswain.gym.Snapshot snapshot : gym.getSnapshots(workout).list()) {
				Integer pulse = snapshot.pulse.get();
				if (pulse != null && pulse > 0) {
					sum += pulse;
					count++;
					max = Math.max(max, pulse);
				}
			}
		} catch (RuntimeException ex) {
			return null;
		}
		return count == 0 ? null : new int[]{Math.round((float) sum / count), max};
	}

	private static String time(int seconds) {
		if (seconds >= 3600) {
			return String.format(Locale.US, "%d:%02d:%02d", seconds / 3600, (seconds / 60) % 60, seconds % 60);
		}
		return String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60);
	}

	private static String split(Workout workout) {
		if (workout.distance.get() <= 0) {
			return "-";
		}
		return time(Math.round(workout.duration.get() * 500f / workout.distance.get()));
	}

	/**
	 * Describe a program's segments in plain English for the check-in.
	 */
	public static String describe(Program program) {
		StringBuilder text = new StringBuilder();
		for (Segment segment : program.getSegments()) {
			if (text.length() > 0) {
				text.append(", ");
			}
			text.append(segment.difficulty.get().name().toLowerCase(Locale.ROOT)).append(" ");
			if (segment.distance.get() > 0) {
				text.append(segment.distance.get()).append(" m");
			} else if (segment.duration.get() > 0) {
				text.append(time(segment.duration.get()));
			} else if (segment.strokes.get() > 0) {
				text.append(segment.strokes.get()).append(" strokes");
			} else if (segment.energy.get() > 0) {
				text.append(segment.energy.get()).append(" kcal");
			}
			if (segment.strokeRate.get() > 0) {
				text.append(" @").append(segment.strokeRate.get()).append(" spm");
			} else if (segment.speed.get() > 0) {
				text.append(" @").append(time(Math.round(50000f / segment.speed.get()))).append("/500m");
			} else if (segment.pulse.get() > 0) {
				text.append(" @").append(segment.pulse.get()).append(" bpm");
			} else if (segment.power.get() > 0) {
				text.append(" @").append(segment.power.get()).append(" W");
			}
		}
		return text.toString();
	}
}
