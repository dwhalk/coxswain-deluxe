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

import android.content.Context;
import android.content.DialogInterface;
import android.os.Bundle;
import android.text.InputType;
import android.text.format.DateUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.SwitchCompat;
import androidx.fragment.app.Fragment;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

import propoid.ui.list.MatchLookup;
import propoid.util.content.Preference;
import svenmeier.coxswain.BuildConfig;
import svenmeier.coxswain.Gym;
import svenmeier.coxswain.MainActivity;
import svenmeier.coxswain.PersonalBestsActivity;
import svenmeier.coxswain.R;
import svenmeier.coxswain.rower.wired.S4Recordings;
import svenmeier.coxswain.SettingsActivity;
import svenmeier.coxswain.gym.Workout;

/**
 * The rower's profile: body, heart rate, totals, appearance and the way into settings.
 */
public class ProfileFragment extends Fragment {

	public static final String UNITS_METRIC = "metric";
	public static final String UNITS_IMPERIAL = "imperial";

	private static final double LB_PER_KG = 2.20462;
	private static final double CM_PER_INCH = 2.54;

	private Gym gym;

	private View root;

	private List<Workout> workouts = new ArrayList<>();

	private MatchLookup<Workout> workoutsLookup;

	private Preference<String> name;
	private Preference<String> weight;
	private Preference<String> height;
	private Preference<String> birthYear;
	private Preference<String> sex;
	private Preference<String> maxHr;
	private Preference<String> restingHr;
	private Preference<String> units;
	private Preference<Boolean> zones;
	private Preference<Boolean> dark;

	@Override
	public void onAttach(@NonNull Context context) {
		super.onAttach(context);

		gym = Gym.instance(context);

		name = Preference.getString(context, R.string.preference_profile_name);
		weight = Preference.getString(context, R.string.preference_weight).fallback("68");
		height = Preference.getString(context, R.string.preference_profile_height);
		birthYear = Preference.getString(context, R.string.preference_profile_birth_year);
		sex = Preference.getString(context, R.string.preference_profile_sex);
		maxHr = Preference.getString(context, R.string.preference_profile_max_hr);
		restingHr = Preference.getString(context, R.string.preference_profile_resting_hr);
		units = Preference.getString(context, R.string.preference_profile_units).fallback(defaultUnits());
		zones = Preference.getBoolean(context, R.string.preference_profile_hr_zones).fallback(false);
		dark = Preference.getBoolean(context, R.string.preference_theme_dark).fallback(false);
	}

	private String defaultUnits() {
		String country = Locale.getDefault().getCountry();
		return ("US".equals(country) || "LR".equals(country) || "MM".equals(country)) ? UNITS_IMPERIAL : UNITS_METRIC;
	}

	@Nullable
	@Override
	public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
		root = inflater.inflate(R.layout.layout_profile, container, false);

		root.findViewById(R.id.profile_header).setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				editText(R.string.profile_name, name, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
			}
		});

		update();

		return root;
	}

	@Override
	public void onActivityCreated(@Nullable Bundle savedInstanceState) {
		super.onActivityCreated(savedInstanceState);

		workoutsLookup = new MatchLookup<Workout>(gym.getAllWorkouts()) {
			@Override
			protected void onLookup(List<Workout> propoids) {
				workouts = new ArrayList<>(propoids);
				updateTotals();
			}
		};
		workoutsLookup.initLoader(0, this);
	}

	@Override
	public void onResume() {
		super.onResume();

		update();
	}

	private boolean imperial() {
		return UNITS_IMPERIAL.equals(units.get());
	}

	private static Integer parse(String value) {
		if (value == null) {
			return null;
		}
		try {
			return Integer.valueOf(value.trim());
		} catch (NumberFormatException ex) {
			try {
				return (int) Math.round(Double.parseDouble(value.trim().replace(',', '.')));
			} catch (NumberFormatException ex2) {
				return null;
			}
		}
	}

	private Integer age() {
		Integer year = parse(birthYear.get());
		if (year == null) {
			return null;
		}
		return Calendar.getInstance().get(Calendar.YEAR) - year;
	}

	/**
	 * Explicit max heart rate, or estimated from the age.
	 */
	private Integer effectiveMaxHr() {
		Integer max = parse(maxHr.get());
		if (max != null) {
			return max;
		}
		Integer age = age();
		return age == null ? null : 220 - age;
	}

	private void update() {
		if (root == null) {
			return;
		}

		String displayName = name.get();
		boolean hasName = displayName != null && displayName.trim().isEmpty() == false;
		((TextView) root.findViewById(R.id.profile_name)).setText(hasName ? displayName : getString(R.string.profile_name_hint));
		((TextView) root.findViewById(R.id.profile_initial)).setText(hasName ? displayName.trim().substring(0, 1).toUpperCase() : "?");

		LinearLayout sections = root.findViewById(R.id.profile_sections);
		sections.removeAllViews();

		// body
		LinearLayout body = section(sections, R.string.profile_body);
		Integer kg = parse(weight.get());
		String weightText = kg == null ? "–" : (imperial()
				? getString(R.string.profile_lb, (int) Math.round(kg * LB_PER_KG))
				: getString(R.string.profile_kg, kg));
		row(body, getString(R.string.profile_weight), getString(R.string.profile_weight_hint), weightText, new Runnable() {
			@Override
			public void run() {
				editWeight();
			}
		});
		Integer cm = parse(height.get());
		String heightText = "–";
		if (cm != null) {
			if (imperial()) {
				int inches = (int) Math.round(cm / CM_PER_INCH);
				heightText = getString(R.string.profile_feet_inches, inches / 12, inches % 12);
			} else {
				heightText = getString(R.string.profile_cm, cm);
			}
		}
		row(body, getString(R.string.profile_height), null, heightText, new Runnable() {
			@Override
			public void run() {
				editHeight();
			}
		});
		Integer age = age();
		row(body, getString(R.string.profile_birth_year), age == null ? null : getString(R.string.profile_age, age),
				birthYear.get() == null ? "–" : birthYear.get(), new Runnable() {
					@Override
					public void run() {
						editText(R.string.profile_birth_year, birthYear, InputType.TYPE_CLASS_NUMBER);
					}
				});
		row(body, getString(R.string.profile_sex), null, sexLabel(sex.get()), new Runnable() {
			@Override
			public void run() {
				editSex();
			}
		});
		row(body, getString(R.string.profile_units), null, getString(imperial() ? R.string.profile_units_imperial : R.string.profile_units_metric), new Runnable() {
			@Override
			public void run() {
				units.set(imperial() ? UNITS_METRIC : UNITS_IMPERIAL);
				update();
			}
		});

		// heart rate
		LinearLayout heart = section(sections, R.string.profile_heart);
		Integer max = effectiveMaxHr();
		boolean estimated = parse(maxHr.get()) == null && max != null;
		row(heart, getString(R.string.profile_max_hr), estimated ? getString(R.string.profile_max_hr_estimated) : null,
				max == null ? "–" : getString(R.string.profile_bpm, max), new Runnable() {
					@Override
					public void run() {
						editText(R.string.profile_max_hr, maxHr, InputType.TYPE_CLASS_NUMBER);
					}
				});
		Integer resting = parse(restingHr.get());
		row(heart, getString(R.string.profile_resting_hr), null, resting == null ? "–" : getString(R.string.profile_bpm, resting), new Runnable() {
			@Override
			public void run() {
				editText(R.string.profile_resting_hr, restingHr, InputType.TYPE_CLASS_NUMBER);
			}
		});
		toggle(heart, getString(R.string.profile_hr_zones), getString(R.string.profile_hr_zones_hint), zones.get(), new Runnable() {
			@Override
			public void run() {
				zones.set(!zones.get());
				update();
			}
		});
		if (zones.get() && max != null) {
			addZones(heart, max, resting == null ? 0 : resting);
		}

		// appearance
		LinearLayout appearance = section(sections, R.string.profile_appearance);
		toggle(appearance, getString(R.string.preference_theme_dark_title), null, dark.get(), new Runnable() {
			@Override
			public void run() {
				dark.set(!dark.get());
				getActivity().recreate();
			}
		});

		// app
		final MainActivity activity = (MainActivity) getActivity();
		LinearLayout app = section(sections, R.string.profile_app);
		row(app, getString(R.string.action_settings), getString(R.string.more_settings_hint), null, new Runnable() {
			@Override
			public void run() {
				activity.openSettings();
			}
		});
		row(app, getString(R.string.preference_devices_title), getString(R.string.preference_devices_summary), null, new Runnable() {
			@Override
			public void run() {
				startActivity(SettingsActivity.createDevicesIntent(getActivity()));
			}
		});
		row(app, getString(R.string.action_bluetooth), getString(R.string.connect_bluetooth_hint), null, new Runnable() {
			@Override
			public void run() {
				activity.connectBluetooth();
			}
		});
		if (BuildConfig.DEBUG) {
			row(app, getString(R.string.connect_mock), getString(R.string.connect_mock_hint), null, new Runnable() {
				@Override
				public void run() {
					activity.connectMock();
				}
			});
		}
		row(app, getString(R.string.action_import), getString(R.string.more_import_hint), null, new Runnable() {
			@Override
			public void run() {
				activity.importFile();
			}
		});
		row(app, getString(R.string.diagnostics_share), getString(R.string.diagnostics_share_hint), null, new Runnable() {
			@Override
			public void run() {
				svenmeier.coxswain.Diagnostics.share(getActivity());
			}
		});
		row(app, getString(R.string.action_help), getString(R.string.more_help_hint), null, new Runnable() {
			@Override
			public void run() {
				activity.openHelp();
			}
		});

		// advanced
		LinearLayout advanced = section(sections, R.string.profile_advanced);
		row(advanced, getString(R.string.bests_title), getString(R.string.profile_bests_hint), null, new Runnable() {
			@Override
			public void run() {
				startActivity(PersonalBestsActivity.createIntent(getActivity()));
			}
		});

		// recordings of the S4, to compare the app with the monitor
		toggle(advanced, getString(R.string.s4_record), getString(R.string.s4_record_hint),
				S4Recordings.isEnabled(getActivity()), new Runnable() {
			@Override
			public void run() {
				S4Recordings.setEnabled(getActivity(), !S4Recordings.isEnabled(getActivity()));
				update();
			}
		});
		final int recordings = S4Recordings.list(getActivity()).length;
		if (recordings > 0) {
			row(advanced, getString(R.string.s4_record_share),
					getResources().getQuantityString(R.plurals.s4_record_count, recordings, recordings), null, new Runnable() {
				@Override
				public void run() {
					S4Recordings.share(getActivity());
				}
			});
			row(advanced, getString(R.string.s4_record_delete), null, null, new Runnable() {
				@Override
				public void run() {
					new androidx.appcompat.app.AlertDialog.Builder(getActivity())
							.setTitle(R.string.s4_record_delete)
							.setMessage(getResources().getQuantityString(R.plurals.s4_record_count, recordings, recordings))
							.setNegativeButton(android.R.string.cancel, null)
							.setPositiveButton(R.string.s4_record_delete_confirm, (dialog, which) -> {
								S4Recordings.deleteAll(getActivity());
								update();
							})
							.show();
				}
			});
		}

		TextView version = new TextView(getActivity());
		version.setText(getString(R.string.app_name) + " " + BuildConfig.VERSION_NAME);
		version.setTextColor(Ui.color(getActivity(), R.attr.cx_muted));
		version.setTextSize(12);
		version.setPadding(0, Ui.dp(getActivity(), 20), 0, Ui.dp(getActivity(), 8));
		version.setGravity(android.view.Gravity.CENTER);
		sections.addView(version);

		updateTotals();
	}

	private void addZones(LinearLayout container, int max, int resting) {
		int[] colors = {R.color.zone_rest, R.color.zone_easy, R.color.zone_medium, R.color.zone_hard, R.color.zone_peak};
		int[] names = {R.string.profile_zone_1, R.string.profile_zone_2, R.string.profile_zone_3, R.string.profile_zone_4, R.string.profile_zone_5};
		int reserve = Math.max(0, max - resting);
		for (int z = 0; z < 5; z++) {
			int from = resting + Math.round(reserve * (0.5f + z * 0.1f));
			int to = resting + Math.round(reserve * (0.6f + z * 0.1f));
			View row = LayoutInflater.from(getActivity()).inflate(R.layout.layout_profile_row, container, false);
			TextView label = row.findViewById(R.id.row_label);
			label.setText(getString(names[z]));
			label.setCompoundDrawablePadding(Ui.dp(getActivity(), 10));
			android.graphics.drawable.GradientDrawable dot = new android.graphics.drawable.GradientDrawable();
			dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
			dot.setColor(getResources().getColor(colors[z]));
			int size = Ui.dp(getActivity(), 10);
			dot.setBounds(0, 0, size, size);
			label.setCompoundDrawables(dot, null, null, null);
			((TextView) row.findViewById(R.id.row_value)).setText(getString(R.string.profile_zone_range, from, to));
			row.findViewById(R.id.row_chevron).setVisibility(View.GONE);
			row.setClickable(false);
			row.setMinimumHeight(Ui.dp(getActivity(), 40));
			container.addView(row);
		}
	}

	private void updateTotals() {
		if (root == null || getActivity() == null) {
			return;
		}
		long distance = 0, duration = 0;
		long first = Long.MAX_VALUE;
		for (Workout workout : workouts) {
			distance += workout.distance.get();
			duration += workout.duration.get();
			if (workout.start.get() != null) {
				first = Math.min(first, workout.start.get());
			}
		}
		String unit = Preference.getString(getActivity(), R.string.preference_distance_unit).get();
		((TextView) root.findViewById(R.id.profile_total_distance)).setText(unit == null || "m".equals(unit)
				? getString(R.string.profile_km, Ui.number((int) (distance / 1000)))
				: svenmeier.coxswain.rower.Distance.m(getActivity(), (int) Math.min(Integer.MAX_VALUE, distance)).formatted());
		((TextView) root.findViewById(R.id.profile_total_duration)).setText(duration < 100 * 3600 ? Ui.duration((int) duration) : getString(R.string.profile_hours, duration / 3600));
		((TextView) root.findViewById(R.id.profile_total_count)).setText(String.valueOf(workouts.size()));
		((TextView) root.findViewById(R.id.profile_since)).setText(first == Long.MAX_VALUE ? getString(R.string.profile_no_workouts)
				: getString(R.string.profile_rowing_since, DateUtils.formatDateTime(getActivity(), first, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_YEAR | DateUtils.FORMAT_NO_MONTH_DAY)));
	}

	private String sexLabel(String value) {
		if ("female".equals(value)) {
			return getString(R.string.profile_sex_female);
		} else if ("male".equals(value)) {
			return getString(R.string.profile_sex_male);
		} else if ("other".equals(value)) {
			return getString(R.string.profile_sex_other);
		}
		return "–";
	}

	private LinearLayout section(LinearLayout sections, int title) {
		TextView titleView = new TextView(getActivity());
		titleView.setText(title);
		titleView.setTextAppearance(getActivity(), R.style.Cx_Overline);
		titleView.setPadding(Ui.dp(getActivity(), 4), Ui.dp(getActivity(), 22), 0, Ui.dp(getActivity(), 8));
		sections.addView(titleView);

		LinearLayout card = new LinearLayout(getActivity());
		card.setOrientation(LinearLayout.VERTICAL);
		card.setBackgroundResource(R.drawable.bg_card);
		card.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
		card.setDividerDrawable(getResources().getDrawable(R.drawable.divider, getActivity().getTheme()));
		sections.addView(card);
		return card;
	}

	private View row(LinearLayout card, String label, String subtitle, String value, final Runnable action) {
		View row = LayoutInflater.from(getActivity()).inflate(R.layout.layout_profile_row, card, false);
		((TextView) row.findViewById(R.id.row_label)).setText(label);
		TextView subtitleView = row.findViewById(R.id.row_subtitle);
		if (subtitle != null) {
			subtitleView.setText(subtitle);
			subtitleView.setVisibility(View.VISIBLE);
		}
		TextView valueView = row.findViewById(R.id.row_value);
		if (value == null) {
			valueView.setVisibility(View.GONE);
		} else {
			valueView.setText(value);
		}
		row.setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				action.run();
			}
		});
		card.addView(row);
		return row;
	}

	private void toggle(LinearLayout card, String label, String subtitle, boolean checked, Runnable action) {
		View row = row(card, label, subtitle, null, action);
		row.findViewById(R.id.row_chevron).setVisibility(View.GONE);
		SwitchCompat toggle = row.findViewById(R.id.row_switch);
		toggle.setVisibility(View.VISIBLE);
		toggle.setChecked(checked);
	}

	private interface OnValue {
		void onValue(String value);
	}

	private void ask(int title, String hint, String current, int inputType, final OnValue onValue) {
		final EditText input = new EditText(getActivity());
		input.setInputType(inputType);
		input.setSingleLine();
		if (current != null) {
			input.setText(current);
			input.setSelection(current.length());
		}
		if (hint != null) {
			input.setHint(hint);
		}
		FrameLayout frame = new FrameLayout(getActivity());
		int padding = Ui.dp(getActivity(), 20);
		frame.setPadding(padding, Ui.dp(getActivity(), 8), padding, 0);
		frame.addView(input);

		new AlertDialog.Builder(getActivity())
				.setTitle(title)
				.setView(frame)
				.setPositiveButton(R.string.action_ok, new DialogInterface.OnClickListener() {
					@Override
					public void onClick(DialogInterface dialog, int which) {
						onValue.onValue(input.getText().toString().trim());
						update();
					}
				})
				.setNegativeButton(android.R.string.cancel, null)
				.show();
	}

	private void editText(int title, final Preference<String> preference, int inputType) {
		ask(title, null, preference.get(), inputType, new OnValue() {
			@Override
			public void onValue(String value) {
				preference.set(value.isEmpty() ? null : value);
			}
		});
	}

	/**
	 * Weight is always stored in kg as string in {@code preference_weight}, shared with the energy adjustment in settings.
	 */
	private void editWeight() {
		Integer kg = parse(weight.get());
		String current = kg == null ? null : String.valueOf(imperial() ? (int) Math.round(kg * LB_PER_KG) : kg);
		ask(imperial() ? R.string.profile_weight_lb : R.string.profile_weight_kg, null, current, InputType.TYPE_CLASS_NUMBER, new OnValue() {
			@Override
			public void onValue(String value) {
				Integer entered = parse(value);
				if (entered != null && entered > 0) {
					int stored = imperial() ? (int) Math.round(entered / LB_PER_KG) : entered;
					weight.set(String.valueOf(stored));
				}
			}
		});
	}

	private void editHeight() {
		Integer cm = parse(height.get());
		String current = cm == null ? null : String.valueOf(imperial() ? (int) Math.round(cm / CM_PER_INCH) : cm);
		ask(imperial() ? R.string.profile_height_in : R.string.profile_height_cm, null, current, InputType.TYPE_CLASS_NUMBER, new OnValue() {
			@Override
			public void onValue(String value) {
				Integer entered = parse(value);
				if (entered == null || entered <= 0) {
					height.set(null);
				} else {
					height.set(String.valueOf(imperial() ? (int) Math.round(entered * CM_PER_INCH) : entered));
				}
			}
		});
	}

	private void editSex() {
		final String[] values = {"female", "male", "other", ""};
		String[] labels = {getString(R.string.profile_sex_female), getString(R.string.profile_sex_male),
				getString(R.string.profile_sex_other), getString(R.string.profile_sex_none)};
		new AlertDialog.Builder(getActivity())
				.setTitle(R.string.profile_sex)
				.setItems(labels, new DialogInterface.OnClickListener() {
					@Override
					public void onClick(DialogInterface dialog, int which) {
						sex.set(values[which].isEmpty() ? null : values[which]);
						update();
					}
				})
				.show();
	}
}
