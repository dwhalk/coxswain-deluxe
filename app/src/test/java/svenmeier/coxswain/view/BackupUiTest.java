package svenmeier.coxswain.view;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.net.Uri;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceManager;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;

import java.io.File;
import java.util.ArrayList;
import java.util.concurrent.Callable;

import svenmeier.coxswain.Gym;
import svenmeier.coxswain.MainActivity;
import svenmeier.coxswain.R;
import svenmeier.coxswain.SettingsActivity;
import svenmeier.coxswain.gym.Presets;
import svenmeier.coxswain.gym.Snapshot;
import svenmeier.coxswain.gym.Workout;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

/**
 * Backup and restore through the settings, as the user does it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class BackupUiTest {

	@Test
	public void backupRestoreUndo() throws Exception {
		java.lang.reflect.Field field = Gym.class.getDeclaredField("instance");
		field.setAccessible(true);
		field.set(null, null);
		final Gym gym = Gym.instance(RuntimeEnvironment.getApplication());
		await(new Callable<Boolean>() {
			@Override
			public Boolean call() {
				return gym.getPrograms().count() >= Presets.all().size();
			}
		});
		Thread.sleep(200);
		long presets = gym.getPrograms().count();

		add(gym, 1000L, 2000);
		add(gym, 2000L, 5000);
		PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication()).edit().putString("preference_profile_weight", "82").commit();

		File file = File.createTempFile("backup", ".zip");
		file.delete();
		Uri uri = Uri.fromFile(file);

		// back up
		SettingsActivity activity = Robolectric.buildActivity(SettingsActivity.class).setup().get();
		ShadowLooper.idleMainLooper();
		click(activity, R.string.preference_backup);
		ShadowActivity.IntentForResult request = shadowOf(activity).getNextStartedActivityForResult();
		assertEquals(Intent.ACTION_CREATE_DOCUMENT, request.intent.getAction());
		assertTrue(request.intent.getStringExtra(Intent.EXTRA_TITLE).startsWith("coxswain-deluxe-backup-"));
		shadowOf(activity).receiveResult(request.intent, Activity.RESULT_OK, new Intent().setData(uri));

		awaitMessage("Backup saved with 2 workouts and " + presets + " programs.");
		ok();
		assertTrue(file.length() > 0);

		// more rowing and a changed weight after the backup
		add(gym, 3000L, 1000);
		add(gym, 4000L, 1500);
		add(gym, 5000L, 2500);
		PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication()).edit().putString("preference_profile_weight", "90").commit();
		assertEquals(5, gym.getAllWorkouts().count());

		// restore
		click(activity, R.string.preference_restore);
		request = shadowOf(activity).getNextStartedActivityForResult();
		assertEquals(Intent.ACTION_OPEN_DOCUMENT, request.intent.getAction());
		shadowOf(activity).receiveResult(request.intent, Activity.RESULT_OK, new Intent().setData(uri));

		awaitMessage("holds 2 workouts and " + presets + " programs");
		assertTrue(message().contains("replaces your current 5 workouts"));
		positive();

		awaitMessage("Restored 2 workouts and " + presets + " programs. The app starts over now.");
		assertEquals(2, gym.getAllWorkouts().count());
		assertEquals(presets, gym.getPrograms().count());
		assertEquals("82", PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication()).getString("preference_profile_weight", null));
		ok();

		// the app starts over
		Intent restart = shadowOf(activity).getNextStartedActivity();
		assertEquals(MainActivity.class.getName(), restart.getComponent().getClassName());

		// undo in a new settings screen
		activity = Robolectric.buildActivity(SettingsActivity.class).setup().get();
		ShadowLooper.idleMainLooper();
		click(activity, R.string.preference_restore_undo);
		awaitMessage("with 5 workouts and " + presets + " programs");
		positive();
		awaitMessage("Restored 5 workouts");
		assertEquals(5, gym.getAllWorkouts().count());
		assertEquals(presets, gym.getPrograms().count());
		assertEquals("90", PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication()).getString("preference_profile_weight", null));
		ok();

		file.delete();
	}

	@Test
	public void restoreRejectsOtherFiles() throws Exception {
		java.lang.reflect.Field field = Gym.class.getDeclaredField("instance");
		field.setAccessible(true);
		field.set(null, null);
		final Gym gym = Gym.instance(RuntimeEnvironment.getApplication());
		await(new Callable<Boolean>() {
			@Override
			public Boolean call() {
				return gym.getPrograms().count() >= Presets.all().size();
			}
		});
		Thread.sleep(200);
		add(gym, 1000L, 2000);

		File file = File.createTempFile("workout", ".tcx");
		java.io.FileOutputStream out = new java.io.FileOutputStream(file);
		out.write("<TrainingCenterDatabase/>".getBytes("UTF-8"));
		out.close();

		SettingsActivity activity = Robolectric.buildActivity(SettingsActivity.class).setup().get();
		ShadowLooper.idleMainLooper();
		click(activity, R.string.preference_restore);
		ShadowActivity.IntentForResult request = shadowOf(activity).getNextStartedActivityForResult();
		shadowOf(activity).receiveResult(request.intent, Activity.RESULT_OK, new Intent().setData(Uri.fromFile(file)));

		awaitMessage("Restore failed: this is not a Coxswain Deluxe backup. Your data was not changed.");
		ok();
		assertEquals(1, gym.getAllWorkouts().count());

		file.delete();
	}

	private void add(Gym gym, long start, int distance) {
		Workout workout = new Workout();
		workout.start.set(start);
		workout.distance.set(distance);
		ArrayList<Snapshot> snapshots = new ArrayList<>();
		for (int i = 0; i < 20; i++) {
			snapshots.add(new Snapshot());
		}
		gym.add("none", workout, snapshots);
	}

	private void click(SettingsActivity activity, int key) {
		PreferenceFragmentCompat fragment = (PreferenceFragmentCompat) activity.getSupportFragmentManager().findFragmentByTag("settings");
		fragment.findPreference(activity.getString(key)).performClick();
		ShadowLooper.idleMainLooper();
	}

	private AlertDialog latest() {
		Dialog dialog = ShadowDialog.getLatestDialog();
		return dialog instanceof AlertDialog && dialog.isShowing() ? (AlertDialog) dialog : null;
	}

	private String message() {
		AlertDialog dialog = latest();
		if (dialog == null) {
			return "";
		}
		TextView view = dialog.findViewById(android.R.id.message);
		return view == null ? "" : view.getText().toString();
	}

	private void awaitMessage(final String text) throws Exception {
		await(new Callable<Boolean>() {
			@Override
			public Boolean call() {
				return message().contains(text);
			}
		});
	}

	private void positive() {
		latest().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
		ShadowLooper.idleMainLooper();
	}

	private void ok() {
		positive();
	}

	private void await(Callable<Boolean> condition) throws Exception {
		for (int i = 0; i < 200; i++) {
			ShadowLooper.idleMainLooper();
			if (condition.call()) {
				return;
			}
			Thread.sleep(50);
		}
		fail("timed out, last message: " + message());
	}
}
