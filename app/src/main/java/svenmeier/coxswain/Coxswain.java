package svenmeier.coxswain;

import android.app.Application;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.os.Build;
import android.os.Environment;

import androidx.annotation.RequiresApi;
import androidx.preference.PreferenceManager;

import java.io.File;

import propoid.db.Reference;

/**
 */
public class Coxswain extends Application {

	/**
	 * Log each screen as it is created, shown and closed.
	 */
	private static class LifecycleLog implements ActivityLifecycleCallbacks {
		private void log(android.app.Activity activity, String event) {
			Diagnostics.log(activity.getClass().getSimpleName() + " " + event);
		}
		@Override public void onActivityCreated(android.app.Activity activity, android.os.Bundle state) { log(activity, "created" + (state == null ? "" : " (restored)")); }
		@Override public void onActivityStarted(android.app.Activity activity) { log(activity, "started"); }
		@Override public void onActivityResumed(android.app.Activity activity) { log(activity, "resumed"); }
		@Override public void onActivityPaused(android.app.Activity activity) { log(activity, "paused"); }
		@Override public void onActivityStopped(android.app.Activity activity) { log(activity, "stopped"); }
		@Override public void onActivitySaveInstanceState(android.app.Activity activity, android.os.Bundle state) { }
		@Override public void onActivityDestroyed(android.app.Activity activity) { log(activity, "destroyed"); }
	}

	public static String TAG = "coxswain";

	private Gym gym;

	public static void initNotification(Context context, Notification.Builder builder, String name) {
		NotificationManager notificationManager = (NotificationManager)context.getSystemService(NOTIFICATION_SERVICE);

		builder.setSmallIcon(R.drawable.notification);
		builder.setContentTitle(context.getString(R.string.app_name));
		builder.setDefaults(Notification.DEFAULT_VIBRATE);
		builder.setPriority(Notification.PRIORITY_DEFAULT);

		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
			NotificationChannel channel = new NotificationChannel(name.toLowerCase(),
					name, NotificationManager.IMPORTANCE_DEFAULT);
			channel.enableVibration(true);
			channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);

			notificationManager.createNotificationChannel(channel);
			builder.setChannelId(channel.getId());
		} else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
			builder.setVisibility(Notification.VISIBILITY_PUBLIC);
		}
	}

	public static File getExternalFilesDir(Context context) {
		// for API 29 only possible with android:requestLegacyExternalStorage="true"
		//
		// in future we have to use context.getExternalFilesDir(null);
		return Environment.getExternalStoragePublicDirectory(Coxswain.TAG);
	}

	@Override
	public void onCreate() {
		super.onCreate();

		if (CrashActivity.isCrashProcess()) {
			// only showing a crash report, don't start the app
			return;
		}
		Diagnostics.init(this);
		CrashActivity.install(this);

		// change notifications must use the authority of our own GymContentProvider
		Reference.setAuthority(getPackageName() + ".gym");
		Diagnostics.log("authority " + getPackageName() + ".gym");

		PreferenceManager.setDefaultValues(this, R.xml.preferences, true);
		Diagnostics.log("preferences ready");

		registerActivityLifecycleCallbacks(new LifecycleLog());

		svenmeier.coxswain.analytics.Analytics.install(this);

		gym = Gym.instance(this);
		Diagnostics.log("gym created");

		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
			CompactService.setup(this.getApplicationContext());
			Diagnostics.log("compact service set up");
		}
	}
}
