package svenmeier.coxswain.analytics;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.preference.PreferenceManager;

import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import svenmeier.coxswain.BuildConfig;
import svenmeier.coxswain.Diagnostics;

/**
 * Tracking of product events, as described in {@code warehouse/tracking-plan.yaml}.
 * <p>
 * Identity: the user is an anonymous device ID, kept for the install. An app session starts
 * with every app open, coming back within 30 minutes continues it. A rowing session is a workout.
 * <p>
 * Everything is queued on the phone, nothing leaves it unless exported or sent.
 */
public class Analytics {

	public static final int SCHEMA_VERSION = 1;

	/**
	 * Back in the app within this time continues the app session.
	 */
	public static final long SESSION_TIMEOUT = 30 * 60 * 1000;

	/**
	 * No pulse for this long counts as a lost heart rate connection.
	 */
	public static final long PULSE_TIMEOUT = 20 * 1000;

	static final String KEY_ANONYMOUS_ID = "analytics_anonymous_id";

	private static final String KEY_SESSION_ID = "analytics_session_id";

	private static final String KEY_SESSION_START = "analytics_session_start";

	private static final String KEY_LAST_ACTIVE = "analytics_last_active";

	/**
	 * Settings reported by "Setting Changed", key to name in the tracking plan.
	 */
	private static final Map<String, String> SETTINGS = new HashMap<>();
	static {
		SETTINGS.put("preference_audio_coach_voice", "voice");
		SETTINGS.put("preference_audio_coach", "coach_cues");
		SETTINGS.put("preference_split_distance", "split_distance");
		SETTINGS.put("preference_theme_dark", "theme");
		SETTINGS.put("preference_workout_force_curve", "force_curve");
		SETTINGS.put("preference_stroke_coach_block", "stroke_coach_block");
	}

	public interface Clock {
		long now();
	}

	static Clock clock = new Clock() {
		@Override
		public long now() {
			return System.currentTimeMillis();
		}
	};

	private static Analytics instance;

	private final Context context;

	private final SharedPreferences preferences;

	private final AnalyticsQueue queue;

	private final ExecutorService executor = Executors.newSingleThreadExecutor();

	private final Handler handler = new Handler(Looper.getMainLooper());

	private String anonymousId;

	private String sessionId;

	private long sessionStart;

	private String workoutId;

	private int started;

	private boolean coldStart = true;

	private String pulseSource;

	private Runnable pulseLost;

	private RowRecorder recorder;

	private volatile boolean settingsMuted;

	private final SharedPreferences.OnSharedPreferenceChangeListener settingsListener = new SharedPreferences.OnSharedPreferenceChangeListener() {
		@Override
		public void onSharedPreferenceChanged(SharedPreferences preferences, String key) {
			String setting = key == null || settingsMuted ? null : SETTINGS.get(key);
			if (setting != null) {
				Object value = preferences.getAll().get(key);
				track("Setting Changed", props("setting", setting, "value", String.valueOf(value)));
			}
		}
	};

	private Analytics(Context context) {
		this.context = context.getApplicationContext();
		this.preferences = PreferenceManager.getDefaultSharedPreferences(this.context);
		this.queue = new AnalyticsQueue(this.context);

		anonymousId = preferences.getString(KEY_ANONYMOUS_ID, null);
		if (anonymousId == null) {
			anonymousId = UUID.randomUUID().toString();
			preferences.edit().putString(KEY_ANONYMOUS_ID, anonymousId).apply();
		}

		preferences.registerOnSharedPreferenceChangeListener(settingsListener);
	}

	public static synchronized Analytics get(Context context) {
		if (instance == null) {
			instance = new Analytics(context);
		}
		return instance;
	}

	/**
	 * Follow the app's activities to start and end app sessions.
	 */
	public static void install(Application application) {
		final Analytics analytics = get(application);
		application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
			@Override public void onActivityCreated(Activity activity, Bundle state) { }
			@Override public void onActivityStarted(Activity activity) { analytics.onActivityStarted(); }
			@Override public void onActivityResumed(Activity activity) { analytics.onActivityResumed(activity); }
			@Override public void onActivityPaused(Activity activity) { }
			@Override public void onActivityStopped(Activity activity) { analytics.onActivityStopped(); }
			@Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
			@Override public void onActivityDestroyed(Activity activity) { }
		});

		// sends nothing unless "Send usage data" is on
		AnalyticsUploader.get(application).requestDelayed();
	}

	/**
	 * Is the queue sent to the collector.
	 */
	public boolean isUploading() {
		return AnalyticsUploader.isEnabled(preferences);
	}

	/**
	 * Don't report setting changes, e.g. while a backup is restored.
	 */
	public void muteSettings(boolean muted) {
		settingsMuted = muted;
	}

	/**
	 * The anonymous user may have changed, e.g. by a restored backup.
	 */
	public synchronized void reloadIdentity() {
		String saved = preferences.getString(KEY_ANONYMOUS_ID, null);
		if (saved != null) {
			anonymousId = saved;
		} else {
			preferences.edit().putString(KEY_ANONYMOUS_ID, anonymousId).apply();
		}
	}

	public String getAnonymousId() {
		return anonymousId;
	}

	public synchronized String getSessionId() {
		ensureSession();
		return sessionId;
	}

	public synchronized String getWorkoutId() {
		return workoutId;
	}

	public AnalyticsQueue getQueue() {
		return queue;
	}

	// --- sessions ------------------------------------------------------------------------------

	synchronized void onActivityStarted() {
		started++;
		if (started == 1) {
			onForeground();
		}
	}

	synchronized void onActivityStopped() {
		started = Math.max(0, started - 1);
		if (started == 0) {
			preferences.edit().putLong(KEY_LAST_ACTIVE, clock.now()).apply();
		}
	}

	private void onActivityResumed(Activity activity) {
		String screen = Screens.of(activity);
		if (screen != null) {
			screen(screen);
		}
	}

	synchronized void onForeground() {
		long now = clock.now();
		boolean cold = coldStart;
		coldStart = false;

		String saved = preferences.getString(KEY_SESSION_ID, null);
		long lastActive = preferences.getLong(KEY_LAST_ACTIVE, 0);

		if (saved != null && (now - lastActive < SESSION_TIMEOUT || workoutId != null)) {
			// continue
			sessionId = saved;
			sessionStart = preferences.getLong(KEY_SESSION_START, now);
			touch(now);
			return;
		}

		if (saved != null) {
			long start = preferences.getLong(KEY_SESSION_START, lastActive);
			String old = sessionId;
			sessionId = saved;
			emit("Session Ended", props("duration_s", Math.max(0, (lastActive - start) / 1000)), lastActive);
			sessionId = old;
		}

		startSession(now, cold ? "cold" : "warm");
	}

	private void startSession(long now, String launch) {
		sessionId = UUID.randomUUID().toString();
		sessionStart = now;
		preferences.edit()
				.putString(KEY_SESSION_ID, sessionId)
				.putLong(KEY_SESSION_START, now)
				.putLong(KEY_LAST_ACTIVE, now)
				.apply();

		emit("Session Started", props("launch", launch), now);
	}

	/**
	 * Something tracked without an activity in front, e.g. the rower service after a process start.
	 */
	private void ensureSession() {
		if (sessionId == null) {
			onForeground();
			coldStart = true;
		}
	}

	private void touch(long now) {
		if (started > 0) {
			preferences.edit().putLong(KEY_LAST_ACTIVE, now).apply();
		}
	}

	// --- tracking ------------------------------------------------------------------------------

	public void screen(String screen) {
		track("Screen Viewed", props("screen", screen));
	}

	public synchronized void track(String name, JSONObject properties) {
		ensureSession();
		long now = clock.now();
		emit(name, properties, now);
		touch(now);
	}

	public void track(String name) {
		track(name, new JSONObject());
	}

	private void emit(String name, JSONObject properties, long time) {
		try {
			JSONObject row = new JSONObject();
			row.put("event_id", UUID.randomUUID().toString());
			row.put("event_name", name);
			row.put("event_ts", timestamp(time));
			row.put("anonymous_id", anonymousId);
			row.put("session_id", sessionId);
			row.put("workout_id", workoutId == null ? JSONObject.NULL : workoutId);
			row.put("properties", properties == null ? new JSONObject() : properties);
			context(row);
			row.put("schema_version", SCHEMA_VERSION);

			enqueue(AnalyticsQueue.EVENTS, row, time);
		} catch (JSONException ex) {
			Diagnostics.log("analytics event failed", ex);
		}
	}

	static void context(JSONObject row) throws JSONException {
		row.put("app_version", BuildConfig.VERSION_NAME);
		row.put("app_build", BuildConfig.VERSION_CODE);
		row.put("os_version", "Android " + Build.VERSION.RELEASE);
		row.put("device_model", (Build.MANUFACTURER + " " + Build.MODEL).trim());
	}

	void enqueue(final String kind, JSONObject row, final long time) {
		final String json = row.toString();
		executor.execute(new Runnable() {
			@Override
			public void run() {
				try {
					queue.add(kind, json, time);
				} catch (RuntimeException ex) {
					Diagnostics.log("analytics queue failed", ex);
				}
			}
		});
	}

	/**
	 * Wait until everything tracked so far is in the queue.
	 */
	public void flush() {
		try {
			executor.submit(new Runnable() {
				@Override
				public void run() {
				}
			}).get(10, TimeUnit.SECONDS);
		} catch (Exception ex) {
			Diagnostics.log("analytics flush failed", ex);
		}
	}

	// --- rowing --------------------------------------------------------------------------------

	/**
	 * A workout starts: from now on events belong to its rowing session.
	 */
	public synchronized RowRecorder startWorkout(RowRecorder.Info info) {
		ensureSession();
		if (recorder != null) {
			recorder.stop(null, false);
		}
		workoutId = UUID.randomUUID().toString();
		recorder = new RowRecorder(this, workoutId, info, clock.now());
		return recorder;
	}

	/**
	 * A workout ended, its rows are queued: send them if "Send usage data" is on.
	 */
	void workoutEnded() {
		AnalyticsUploader.get(context).request();
	}

	public synchronized RowRecorder getRecorder() {
		return recorder;
	}

	synchronized void endWorkout(RowRecorder ended) {
		if (recorder == ended) {
			recorder = null;
			workoutId = null;
		}
	}

	/**
	 * A row was logged by hand: an event and a workout summary.
	 */
	public void manualRow(svenmeier.coxswain.gym.Workout workout, String programName) {
		long now = clock.now();
		track("Manual Row Logged", props("duration_s", workout.duration.get(), "distance_m", workout.distance.get()));
		try {
			long start = workout.start.get() == null ? now : workout.start.get();
			int duration = workout.duration.get();
			int distance = workout.distance.get();
			JSONObject row = new JSONObject();
			row.put("workout_id", UUID.randomUUID().toString());
			row.put("anonymous_id", anonymousId);
			row.put("session_id", getSessionId());
			row.put("start_ts", timestamp(start));
			row.put("end_ts", timestamp(start + duration * 1000L));
			row.put("workout_type", "manual");
			row.put("program_name", programName == null ? JSONObject.NULL : programName);
			row.put("program_preset", JSONObject.NULL);
			row.put("segment_count", 1);
			row.put("completed", true);
			row.put("source", "manual");
			row.put("duration_s", duration);
			row.put("distance_m", distance);
			row.put("strokes", workout.strokes.get());
			row.put("energy_kcal", workout.energy.get());
			row.put("avg_split_500m_s", distance > 0 ? RowRecorder.round1(500d * duration / distance) : JSONObject.NULL);
			row.put("avg_stroke_rate", duration > 0 ? RowRecorder.round1(workout.strokes.get() * 60d / duration) : JSONObject.NULL);
			row.put("heart_source", "none");
			row.put("app_version", BuildConfig.VERSION_NAME);
			enqueue(AnalyticsQueue.WORKOUTS, row, now);
		} catch (JSONException ex) {
			Diagnostics.log("analytics manual row failed", ex);
		}
		workoutEnded();
	}

	// --- hardware ------------------------------------------------------------------------------

	private boolean rowerConnecting;

	private long rowerConnectingSince;

	private boolean rowerConnected;

	private String rowerConnection;

	/**
	 * The rower connection changed, see {@code Gym.setConnection()}.
	 */
	public synchronized void onRowerConnection(String name, boolean connecting, String connection) {
		long now = clock.now();
		if (connecting) {
			rowerConnecting = true;
			rowerConnectingSince = now;
			rowerConnection = connection;
		} else if (name != null) {
			rowerConnecting = false;
			rowerConnected = true;
			rowerConnection = connection;
			track("Rower Connected", props("connection", connection, "device", name,
					"seconds_to_connect", rowerConnectingSince == 0 ? null : (now - rowerConnectingSince) / 1000f));
		} else {
			if (rowerConnected) {
				track("Rower Connection Lost", props("connection", rowerConnection, "during_workout", workoutId != null));
			} else if (rowerConnecting) {
				track("Rower Connection Failed", props("connection", rowerConnection, "reason", "no_rower"));
			}
			rowerConnecting = false;
			rowerConnected = false;
			rowerConnectingSince = 0;
		}
	}

	/**
	 * A pulse arrived from the given source: "bluetooth", "ant", "sensors" or "rower".
	 */
	public void onPulse(final String source, int pulse) {
		if (pulse <= 0) {
			return;
		}
		handler.post(new Runnable() {
			@Override
			public void run() {
				pulse(source);
			}
		});
	}

	private void pulse(final String source) {
		if (pulseSource == null) {
			pulseSource = source;
			track("Heart Rate Connected", props("sensor", source));
		}

		if (pulseLost != null) {
			handler.removeCallbacks(pulseLost);
		}
		pulseLost = new Runnable() {
			@Override
			public void run() {
				if (pulseLost == this) {
					track("Heart Rate Connection Lost", props("sensor", pulseSource, "during_workout", getWorkoutId() != null, "reconnected", false));
					pulseSource = null;
					pulseLost = null;
				}
			}
		};
		handler.postDelayed(pulseLost, PULSE_TIMEOUT);
	}

	public String getPulseSource() {
		return pulseSource;
	}

	// --- helpers -------------------------------------------------------------------------------

	private static final ThreadLocal<SimpleDateFormat> FORMAT = new ThreadLocal<SimpleDateFormat>() {
		@Override
		protected SimpleDateFormat initialValue() {
			SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
			format.setTimeZone(TimeZone.getTimeZone("UTC"));
			return format;
		}
	};

	public static String timestamp(long time) {
		return FORMAT.get().format(new Date(time));
	}

	/**
	 * Properties from key value pairs, {@code null} values are left out.
	 */
	public static JSONObject props(Object... keyValues) {
		JSONObject json = new JSONObject();
		for (int i = 0; i + 1 < keyValues.length; i += 2) {
			Object value = keyValues[i + 1];
			if (value == null) {
				continue;
			}
			try {
				json.put(String.valueOf(keyValues[i]), value);
			} catch (JSONException ignore) {
			}
		}
		return json;
	}

	/**
	 * Forget the instance, for tests only.
	 */
	static synchronized void reset() {
		if (instance != null) {
			instance.preferences.unregisterOnSharedPreferenceChangeListener(instance.settingsListener);
			instance.executor.shutdown();
		}
		instance = null;
	}
}
