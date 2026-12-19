package svenmeier.coxswain.analytics;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import androidx.preference.PreferenceManager;

import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import svenmeier.coxswain.Diagnostics;

/**
 * Sends the analytics queue to the collector, when "Send usage data" is on: at app start,
 * after each workout and when the settings change. Failed uploads are retried with backoff,
 * and always again at the next app start or workout end.
 * <p>
 * The network is only used here, never on the main thread.
 */
public class AnalyticsUploader {

	public static final String KEY_ENABLED = "preference_analytics_upload";

	public static final String KEY_URL = "preference_analytics_upload_url";

	public static final String KEY_TOKEN = "preference_analytics_upload_token";

	/**
	 * The state of the last upload, one of the {@code STATE_} values.
	 */
	public static final String KEY_STATE = "analytics_upload_state";

	public static final String KEY_TIME = "analytics_upload_time";

	public static final String KEY_ROWS = "analytics_upload_rows";

	public static final String KEY_ERROR = "analytics_upload_error";

	public static final String STATE_SENDING = "sending";

	public static final String STATE_OK = "ok";

	public static final String STATE_RETRY = "retry";

	public static final String STATE_TOKEN = "token";

	public static final String STATE_URL = "url";

	public static final String STATE_SETUP = "setup";

	/**
	 * Backoff for retries: 30 s, 1 min, 2 min ... up to an hour, plus up to 20% jitter.
	 */
	static final long BACKOFF_FIRST = 30 * 1000;

	static final long BACKOFF_MAX = 60 * 60 * 1000;

	/**
	 * Give the app time to start before the first upload.
	 */
	static final long START_DELAY = 10 * 1000;

	private static AnalyticsUploader instance;

	private final Context context;

	private final SharedPreferences preferences;

	private final ExecutorService executor = Executors.newSingleThreadExecutor();

	private final Handler handler = new Handler(Looper.getMainLooper());

	private final Random random = new Random();

	private int failures;

	private boolean queued;

	private final Runnable retry = new Runnable() {
		@Override
		public void run() {
			request();
		}
	};

	private final SharedPreferences.OnSharedPreferenceChangeListener settingsListener = new SharedPreferences.OnSharedPreferenceChangeListener() {
		@Override
		public void onSharedPreferenceChanged(SharedPreferences preferences, String key) {
			if (KEY_ENABLED.equals(key) || KEY_URL.equals(key) || KEY_TOKEN.equals(key)) {
				// new settings get a fresh start
				synchronized (AnalyticsUploader.this) {
					failures = 0;
				}
				handler.removeCallbacks(retry);
				request();
			}
		}
	};

	private AnalyticsUploader(Context context) {
		this.context = context.getApplicationContext();
		this.preferences = PreferenceManager.getDefaultSharedPreferences(this.context);
		preferences.registerOnSharedPreferenceChangeListener(settingsListener);
	}

	public static synchronized AnalyticsUploader get(Context context) {
		if (instance == null) {
			instance = new AnalyticsUploader(context);
		}
		return instance;
	}

	public static boolean isEnabled(SharedPreferences preferences) {
		return preferences.getBoolean(KEY_ENABLED, false);
	}

	/**
	 * Is the collector URL usable: https only, the token travels with every batch.
	 */
	public static boolean isValidUrl(String url) {
		if (url == null) {
			return false;
		}
		String trimmed = url.trim().toLowerCase(java.util.Locale.ROOT);
		return trimmed.startsWith("https://") && trimmed.length() > "https://".length();
	}

	public static boolean hasToken(SharedPreferences preferences) {
		String token = preferences.getString(KEY_TOKEN, null);
		return token != null && token.trim().length() > 0;
	}

	/**
	 * Upload soon, e.g. at app start.
	 */
	public void requestDelayed() {
		handler.removeCallbacks(retry);
		handler.postDelayed(retry, START_DELAY);
	}

	/**
	 * Upload now, e.g. after a workout. Does nothing if "Send usage data" is off.
	 */
	public void request() {
		if (!isEnabled(preferences)) {
			return;
		}

		synchronized (this) {
			if (queued) {
				return;
			}
			queued = true;
		}

		executor.execute(new Runnable() {
			@Override
			public void run() {
				synchronized (AnalyticsUploader.this) {
					queued = false;
				}
				try {
					upload();
				} catch (RuntimeException ex) {
					Diagnostics.log("analytics upload failed", ex);
					scheduleRetry();
				}
			}
		});
	}

	private void upload() {
		if (!isEnabled(preferences)) {
			return;
		}

		String url = preferences.getString(KEY_URL, null);
		String token = preferences.getString(KEY_TOKEN, null);
		if (!isValidUrl(url) || !hasToken(preferences)) {
			state(STATE_SETUP, null, null);
			return;
		}

		Analytics analytics = Analytics.get(context);
		analytics.flush();

		AnalyticsUpload.Transport transport;
		try {
			transport = new AnalyticsUpload.Http(url, token);
		} catch (java.io.IOException ex) {
			state(STATE_URL, null, ex.getClass().getSimpleName());
			return;
		}

		state(STATE_SENDING, null, null);
		AnalyticsUpload.Result result = new AnalyticsUpload(analytics.getQueue(), transport).run();

		Diagnostics.log("analytics upload " + result.outcome + ", sent " + result.sent +
				", rejected " + result.rejected + (result.error == null ? "" : ", " + result.error));

		switch (result.outcome) {
			case DONE:
				synchronized (this) {
					failures = 0;
				}
				state(STATE_OK, result.sent, result.rejected > 0 ? result.error : null);
				analytics.getQueue().prune(Analytics.clock.now() - 30L * 24 * 60 * 60 * 1000, true);
				break;
			case TOKEN:
				state(STATE_TOKEN, result.sent, result.error);
				break;
			case URL:
				state(STATE_URL, result.sent, result.error);
				break;
			default:
				state(STATE_RETRY, result.sent, result.error);
				if (result.error == null) {
					// more left after the batch limit: continue right away
					synchronized (this) {
						failures = 0;
					}
					request();
				} else {
					scheduleRetry();
				}
				break;
		}
	}

	private void scheduleRetry() {
		long delay;
		synchronized (this) {
			delay = backoff(failures, random.nextDouble());
			failures++;
		}
		handler.removeCallbacks(retry);
		handler.postDelayed(retry, delay);
	}

	/**
	 * The delay before the next try, after the given number of failures in a row.
	 */
	static long backoff(int failures, double jitter) {
		long delay = BACKOFF_FIRST;
		for (int i = 0; i < failures && delay < BACKOFF_MAX; i++) {
			delay *= 2;
		}
		delay = Math.min(delay, BACKOFF_MAX);
		return delay + (long) (delay * 0.2 * jitter);
	}

	private void state(String state, Integer rows, String error) {
		SharedPreferences.Editor editor = preferences.edit();
		editor.putString(KEY_STATE, state);
		if (!STATE_SENDING.equals(state)) {
			editor.putLong(KEY_TIME, Analytics.clock.now());
		}
		if (rows != null) {
			editor.putInt(KEY_ROWS, rows);
		}
		if (error == null) {
			editor.remove(KEY_ERROR);
		} else {
			editor.putString(KEY_ERROR, error);
		}
		editor.apply();
	}

	/**
	 * Forget the instance, for tests only.
	 */
	static synchronized void reset() {
		if (instance != null) {
			instance.preferences.unregisterOnSharedPreferenceChangeListener(instance.settingsListener);
			instance.handler.removeCallbacks(instance.retry);
			instance.executor.shutdown();
		}
		instance = null;
	}
}
