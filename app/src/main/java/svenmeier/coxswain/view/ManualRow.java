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
package svenmeier.coxswain.view;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.DialogInterface;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.DatePicker;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.TimePicker;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import propoid.db.aspect.Row;
import svenmeier.coxswain.Diagnostics;
import svenmeier.coxswain.Gym;
import svenmeier.coxswain.R;
import svenmeier.coxswain.coach.Coach;
import svenmeier.coxswain.gym.Presets;
import svenmeier.coxswain.gym.Program;
import svenmeier.coxswain.gym.Workout;

/**
 * Log a row by hand, e.g. when the rower doesn't connect: time and meters entered, the rest estimated.
 */
public class ManualRow {

	/**
	 * What is estimated from time and meters.
	 */
	public static class Estimate {
		/**
		 * seconds per 500 m
		 */
		public final float split;
		public final int strokeRate;
		public final int strokes;
		public final int energy;

		Estimate(float split, int strokeRate, int strokes, int energy) {
			this.split = split;
			this.strokeRate = strokeRate;
			this.strokes = strokes;
			this.energy = energy;
		}
	}

	/**
	 * Estimate from duration and distance.
	 *
	 * @param strokeRate known stroke rate, 0 to estimate it from the pace
	 * @return estimate, {@code null} if the values are not plausible for rowing
	 */
	public static Estimate estimate(int seconds, int meters, int strokeRate) {
		if (seconds <= 0 || meters <= 0) {
			return null;
		}
		float split = seconds * 500f / meters;
		if (split < 60 || split > 6 * 60) {
			return null;
		}

		if (strokeRate <= 0) {
			// faster pace, higher rate: 2:30 ~ 18, 2:00 ~ 25, 1:45 ~ 29
			strokeRate = Math.round(Math.max(16, Math.min(34, 18 + (150 - split) * 0.24f)));
		}
		int strokes = Math.round(seconds * strokeRate / 60f);

		// watts from pace, calories as rowing machines show them: 4 kcal per watt and hour plus 300 kcal per hour
		double perMeter = seconds / (double) meters;
		double watts = 2.8 / (perMeter * perMeter * perMeter);
		int energy = (int) Math.round((4 * watts + 300) * seconds / 3600);

		return new Estimate(split, strokeRate, strokes, energy);
	}

	/**
	 * Parse "45" (minutes), "32:10" (minutes:seconds) or "1:02:30", -1 if not parseable.
	 */
	public static int parseDuration(String text) {
		text = text.trim().replace('.', ':').replace(',', ':');
		if (text.isEmpty()) {
			return -1;
		}
		try {
			String[] parts = text.split(":");
			if (parts.length == 1) {
				return Integer.parseInt(parts[0]) * 60;
			} else if (parts.length == 2) {
				int seconds = Integer.parseInt(parts[1]);
				return seconds < 60 ? Integer.parseInt(parts[0]) * 60 + seconds : -1;
			} else if (parts.length == 3) {
				int minutes = Integer.parseInt(parts[1]);
				int seconds = Integer.parseInt(parts[2]);
				return (minutes < 60 && seconds < 60) ? Integer.parseInt(parts[0]) * 3600 + minutes * 60 + seconds : -1;
			}
		} catch (NumberFormatException ignore) {
		}
		return -1;
	}

	private static int parseInt(EditText text) {
		try {
			return Integer.parseInt(text.getText().toString().trim());
		} catch (NumberFormatException ex) {
			return 0;
		}
	}

	private final Activity activity;

	private final Gym gym;

	private final List<Program> choices = new ArrayList<>();

	private final Calendar start = Calendar.getInstance();

	private boolean startChosen;

	private EditText timeView, metersView, rateView;

	private TextView estimateView;

	private Button whenView;

	private Spinner programView;

	private AlertDialog dialog;

	private Runnable onSaved;

	/**
	 * Run on the main thread after the row was saved.
	 */
	public ManualRow onSaved(Runnable onSaved) {
		this.onSaved = onSaved;
		return this;
	}

	/**
	 * @param programs all programs
	 * @param plan sessions of the training plan, today's open ones are offered first
	 */
	public ManualRow(Activity activity, Gym gym, List<Program> programs, List<Coach.Session> plan) {
		this.activity = activity;
		this.gym = gym;

		long today = Coach.today();
		for (Coach.Session session : plan) {
			if (session.date == today && session.rowed == 0) {
				choices.add(session.program);
			}
		}
		choices.add(gym.getFreeRow());

		List<Program> others = new ArrayList<>();
		for (Program program : programs) {
			if (Presets.FREE_ROW.equals(program.preset.get()) || Presets.STROKE_COACH.equals(program.preset.get())) {
				continue;
			}
			boolean chosen = false;
			for (Program choice : choices) {
				chosen |= Row.getID(choice) == Row.getID(program);
			}
			if (chosen == false) {
				others.add(program);
			}
		}
		Collections.sort(others, new Comparator<Program>() {
			@Override
			public int compare(Program a, Program b) {
				return String.valueOf(a.name.get()).compareToIgnoreCase(String.valueOf(b.name.get()));
			}
		});
		choices.addAll(others);
	}

	public void show() {
		View view = LayoutInflater.from(activity).inflate(R.layout.layout_manual_row, null);

		timeView = view.findViewById(R.id.manual_time);
		metersView = view.findViewById(R.id.manual_meters);
		rateView = view.findViewById(R.id.manual_rate);
		estimateView = view.findViewById(R.id.manual_estimate);
		whenView = view.findViewById(R.id.manual_when);
		programView = view.findViewById(R.id.manual_program);

		List<String> names = new ArrayList<>();
		for (Program program : choices) {
			names.add(program.name.get());
		}
		ArrayAdapter<String> adapter = new ArrayAdapter<>(activity, android.R.layout.simple_spinner_item, names);
		adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
		programView.setAdapter(adapter);

		TextWatcher watcher = new TextWatcher() {
			@Override
			public void beforeTextChanged(CharSequence s, int start, int count, int after) {
			}

			@Override
			public void onTextChanged(CharSequence s, int start, int before, int count) {
			}

			@Override
			public void afterTextChanged(Editable s) {
				update();
			}
		};
		timeView.addTextChangedListener(watcher);
		metersView.addTextChangedListener(watcher);
		rateView.addTextChangedListener(watcher);

		whenView.setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				pickDate();
			}
		});

		dialog = new AlertDialog.Builder(activity)
				.setTitle(R.string.manual_title)
				.setView(view)
				.setPositiveButton(R.string.manual_save, null)
				.setNegativeButton(android.R.string.cancel, null)
				.create();
		dialog.setOnShowListener(new DialogInterface.OnShowListener() {
			@Override
			public void onShow(DialogInterface d) {
				dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
					@Override
					public void onClick(View v) {
						save();
					}
				});
				update();
			}
		});
		dialog.show();
	}

	/**
	 * Start of the row: as chosen, else it ended just now.
	 */
	private long getStart(int seconds) {
		if (startChosen) {
			return start.getTimeInMillis();
		}
		return System.currentTimeMillis() - Math.max(0, seconds) * 1000L;
	}

	private void update() {
		int seconds = parseDuration(timeView.getText().toString());
		int meters = parseInt(metersView);
		int rate = parseInt(rateView);

		long when = getStart(seconds);
		whenView.setText(DateUtils.formatDateTime(activity, when,
				DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_ABBREV_WEEKDAY | DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH | DateUtils.FORMAT_SHOW_TIME));

		Estimate estimate = estimate(seconds, meters, rate);
		Button save = dialog == null ? null : dialog.getButton(AlertDialog.BUTTON_POSITIVE);
		if (estimate == null) {
			estimateView.setText(seconds > 0 && meters > 0 ? R.string.manual_implausible : R.string.manual_hint);
			if (save != null) {
				save.setEnabled(false);
			}
		} else {
			List<String> parts = new ArrayList<>();
			parts.add(activity.getString(R.string.ui_split, Ui.duration(Math.round(estimate.split))));
			parts.add((rate > 0 ? "" : "≈ ") + activity.getString(R.string.manual_spm, estimate.strokeRate));
			parts.add("≈ " + activity.getString(R.string.manual_strokes, estimate.strokes));
			parts.add("≈ " + String.format(activity.getString(R.string.energy_kilocalories), estimate.energy));
			estimateView.setText(Ui.join(parts));
			if (save != null) {
				save.setEnabled(true);
			}
		}
	}

	private void pickDate() {
		final int seconds = Math.max(0, parseDuration(timeView.getText().toString()));
		start.setTimeInMillis(getStart(seconds));

		new DatePickerDialog(activity, new DatePickerDialog.OnDateSetListener() {
			@Override
			public void onDateSet(DatePicker view, int year, int month, int day) {
				start.set(year, month, day);
				new TimePickerDialog(activity, new TimePickerDialog.OnTimeSetListener() {
					@Override
					public void onTimeSet(TimePicker view, int hour, int minute) {
						start.set(Calendar.HOUR_OF_DAY, hour);
						start.set(Calendar.MINUTE, minute);
						start.set(Calendar.SECOND, 0);
						start.set(Calendar.MILLISECOND, 0);
						startChosen = true;
						update();
					}
				}, start.get(Calendar.HOUR_OF_DAY), start.get(Calendar.MINUTE), DateFormat.is24HourFormat(activity)).show();
			}
		}, start.get(Calendar.YEAR), start.get(Calendar.MONTH), start.get(Calendar.DAY_OF_MONTH)).show();
	}

	private void save() {
		int seconds = parseDuration(timeView.getText().toString());
		int meters = parseInt(metersView);
		Estimate estimate = estimate(seconds, meters, parseInt(rateView));
		if (estimate == null) {
			return;
		}
		long when = getStart(seconds);
		if (when > System.currentTimeMillis()) {
			Toast.makeText(activity, R.string.manual_future, Toast.LENGTH_LONG).show();
			return;
		}

		final Program program = choices.get(Math.max(0, programView.getSelectedItemPosition()));
		final Workout workout = new Workout(program);
		workout.start.set(when);
		workout.duration.set(seconds);
		workout.distance.set(meters);
		workout.strokes.set(estimate.strokes);
		workout.energy.set(estimate.energy);

		dialog.dismiss();

		new Thread(new Runnable() {
			@Override
			public void run() {
				boolean ok = true;
				try {
					gym.mergeWorkout(workout);
					svenmeier.coxswain.analytics.Analytics.get(activity).manualRow(workout, program.name.get());
					Diagnostics.log("manual row saved: " + program.name.get() + ", " + workout.distance.get() + " m, " + workout.duration.get() + " s");
				} catch (Exception ex) {
					Diagnostics.log("manual row failed", ex);
					ok = false;
				}
				final boolean success = ok;
				activity.runOnUiThread(new Runnable() {
					@Override
					public void run() {
						Toast.makeText(activity, success ? R.string.manual_saved : R.string.manual_failed, Toast.LENGTH_LONG).show();
						if (success && onSaved != null) {
							onSaved.run();
						}
					}
				});
			}
		}).start();
	}
}
