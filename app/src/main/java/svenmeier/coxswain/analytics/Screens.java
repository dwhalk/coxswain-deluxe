package svenmeier.coxswain.analytics;

import android.app.Activity;

import svenmeier.coxswain.R;

/**
 * Screen names of the tracking plan.
 */
public class Screens {

	public static String of(Activity activity) {
		String name = activity.getClass().getSimpleName();
		switch (name) {
			case "ProgramDetailActivity":
				return "program_detail";
			case "ProgramActivity":
				return "program_edit";
			case "SnapshotsActivity":
				return "workout_detail";
			case "SettingsActivity":
				return "settings";
			case "CoachActivity":
				return "coach";
			case "WorkoutActivity":
				return "rowing";
			case "CountdownActivity":
				return "countdown";
			default:
				// the main activity reports its tabs, others are not screens of their own
				return null;
		}
	}

	public static String ofTab(int id) {
		if (id == R.id.nav_history) {
			return "workouts";
		} else if (id == R.id.nav_stats) {
			return "performance";
		} else if (id == R.id.nav_profile) {
			return "profile";
		} else {
			return "home";
		}
	}
}
