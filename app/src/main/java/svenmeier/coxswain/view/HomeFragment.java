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
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;

import java.text.DateFormatSymbols;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import propoid.db.Order;
import propoid.db.Range;
import propoid.ui.list.MatchLookup;
import svenmeier.coxswain.BuildConfig;
import svenmeier.coxswain.Gym;
import svenmeier.coxswain.MainActivity;
import svenmeier.coxswain.ProgramActivity;
import svenmeier.coxswain.ProgramDetailActivity;
import svenmeier.coxswain.R;
import svenmeier.coxswain.CountdownActivity;
import svenmeier.coxswain.coach.Coach;
import svenmeier.coxswain.gym.Presets;
import svenmeier.coxswain.gym.Program;
import svenmeier.coxswain.gym.Workout;

/**
 * Home: Free Row, this week, preset rows and the user's own programs.
 */
public class HomeFragment extends Fragment implements Gym.Listener {

	private Gym gym;

	private Presets.Category category;

	private List<Program> programs = new ArrayList<>();

	private List<Workout> workouts = new ArrayList<>();

	private TextView connectionView;

	private TextView heartView;

	private HeartSetup heartSetup;

	private int heartShown = -1;

	/**
	 * Showing the pulse without the rower, so the monitor can be checked.
	 */
	private svenmeier.coxswain.bluetooth.HeartMonitor heartMonitor;

	private int monitorPulse;

	private boolean started;

	private LinearLayout presetsView;

	private LinearLayout programsView;

	private View programsEmpty;

	private View root;

	private MatchLookup<Program> programsLookup;

	private MatchLookup<Workout> workoutsLookup;

	/**
	 * Programs of the training plan, shown on the plan instead of under my programs.
	 */
	private final java.util.Set<Long> planProgramIds = new java.util.HashSet<>();

	/**
	 * Sessions of the training plan, with their dates.
	 */
	private List<Coach.Session> planSessions = new ArrayList<>();

	@Override
	public void onAttach(@NonNull Context context) {
		super.onAttach(context);

		gym = Gym.instance(context);
	}

	@Nullable
	@Override
	public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
		root = inflater.inflate(R.layout.layout_home, container, false);

		((TextView) root.findViewById(R.id.home_date)).setText(DateUtils.formatDateTime(getActivity(), System.currentTimeMillis(),
				DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_NO_YEAR));

		connectionView = root.findViewById(R.id.home_connection);
		connectionView.setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				showConnect(false);
			}
		});

		heartSetup = new HeartSetup(getActivity(), new Runnable() {
			@Override
			public void run() {
				// another monitor or none
				stopHeartMonitor();
				startHeartMonitor();
				updateHeart();
			}
		});
		heartView = root.findViewById(R.id.home_heart);
		heartView.setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				heartSetup.show();
			}
		});

		root.findViewById(R.id.home_more).setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				showMore();
			}
		});

		root.findViewById(R.id.home_free_row).setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				freeRow();
			}
		});

		root.findViewById(R.id.home_week).setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				((MainActivity) getActivity()).selectTab(R.id.nav_history);
			}
		});

		root.findViewById(R.id.home_coach).setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				startActivity(svenmeier.coxswain.CoachActivity.createIntent(getActivity()));
			}
		});

		root.findViewById(R.id.home_manual).setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				new ManualRow(getActivity(), gym, programs, planSessions).onSaved(new Runnable() {
					@Override
					public void run() {
						loadCoach();
					}
				}).show();
			}
		});

		root.findViewById(R.id.home_stroke_coach).setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				strokeCoach();
			}
		});

		root.findViewById(R.id.home_today_details).setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				Coach.Session session = (Coach.Session) root.findViewById(R.id.home_today).getTag();
				if (session != null) {
					open(session.program);
				}
			}
		});
		View.OnClickListener startToday = new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				Coach.Session session = (Coach.Session) root.findViewById(R.id.home_today).getTag();
				if (session != null) {
					start(session.program);
				}
			}
		};
		root.findViewById(R.id.home_today).setOnClickListener(startToday);
		root.findViewById(R.id.home_today_play).setOnClickListener(startToday);

		root.findViewById(R.id.home_new_program).setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				newProgram();
			}
		});

		presetsView = root.findViewById(R.id.home_presets);
		programsView = root.findViewById(R.id.home_programs);
		programsEmpty = root.findViewById(R.id.home_programs_empty);

		initCategories((ChipGroup) root.findViewById(R.id.home_categories));

		updateConnection();
		updateWeek();

		return root;
	}

	@Override
	public void onActivityCreated(@Nullable Bundle savedInstanceState) {
		super.onActivityCreated(savedInstanceState);

		programsLookup = new MatchLookup<Program>(gym.getPrograms()) {
			@Override
			protected void onLookup(List<Program> propoids) {
				programs = new ArrayList<>(propoids);
				svenmeier.coxswain.Diagnostics.log("home programs loaded: " + programs.size());
				updatePrograms();
			}
		};
		programsLookup.initLoader(0, this);

		workoutsLookup = new MatchLookup<Workout>(gym.getAllWorkouts()) {
			@Override
			protected void onLookup(List<Workout> propoids) {
				workouts = new ArrayList<>(propoids);
				svenmeier.coxswain.Diagnostics.log("home workouts loaded: " + workouts.size());
				updateWeek();
			}
		};
		workoutsLookup.setOrder(Order.descending(workoutsLookup.getMatch().getPrototype().start));
		workoutsLookup.setRange(Range.limit(100));
		workoutsLookup.initLoader(1, this);
	}

	@Override
	public void onStart() {
		super.onStart();

		gym.addListener(this);
		started = true;
		startHeartMonitor();
		updateConnection();
	}

	@Override
	public void onDestroyView() {
		if (heartSetup != null) {
			heartSetup.destroy();
		}

		super.onDestroyView();
	}

	@Override
	public void onResume() {
		super.onResume();

		loadCoach();
	}

	/**
	 * Load the training plan off the main thread and show its progress.
	 */
	private void loadCoach() {
		final android.app.Activity activity = getActivity();
		if (activity == null) {
			return;
		}
		final Coach coach = new Coach(activity);
		new Thread(new Runnable() {
			@Override
			public void run() {
				Coach.Plan loaded;
				try {
					loaded = coach.loadPlan(gym);
				} catch (Exception ex) {
					loaded = new Coach.Plan();
				}
				final Coach.Plan plan = loaded;
				activity.runOnUiThread(new Runnable() {
					@Override
					public void run() {
						showCoach(coach, plan);
					}
				});
			}
		}).start();
	}

	private void showCoach(Coach coach, Coach.Plan plan) {
		if (root == null || isAdded() == false) {
			return;
		}

		planProgramIds.clear();
		for (Coach.Session session : plan.sessions) {
			planProgramIds.add(session.programId);
		}
		planSessions = new ArrayList<>(plan.sessions);
		updatePrograms();
		updateToday();
		updateWeek();

		((TextView) root.findViewById(R.id.home_coach_goal)).setText(coach.hasGoal() ? coach.getGoal() : getString(R.string.home_coach_set_goal));

		TextView status = root.findViewById(R.id.home_coach_status);
		if (plan.isEmpty()) {
			status.setText(R.string.home_coach_no_plan);
		} else {
			int done = 0;
			Coach.Session next = null, missed = null;
			long today = Coach.today();
			for (Coach.Session session : plan.sessions) {
				if (session.rowed > 0) {
					done++;
				} else if (session.date > 0 && session.date < today) {
					if (missed == null) {
						missed = session;
					}
				} else if (next == null) {
					next = session;
				}
			}
			if (next == null) {
				next = missed;
			}
			if (next == null) {
				status.setText(getString(R.string.home_coach_all_done, plan.sessions.size()));
			} else {
				status.setText(getString(R.string.home_coach_progress, done, plan.sessions.size(), next.program.name.get()));
			}
		}
	}

	/**
	 * Today's session of the training plan as a big button: the first one not rowed yet, else the first one.
	 */
	private void updateToday() {
		View card = root.findViewById(R.id.home_today);

		long today = Coach.today();
		Coach.Session session = null;
		for (Coach.Session candidate : planSessions) {
			if (candidate.date == today) {
				if (session == null || (session.rowed > 0 && candidate.rowed == 0)) {
					session = candidate;
				}
			}
		}
		card.setTag(session);
		if (session == null) {
			card.setVisibility(View.GONE);
			return;
		}
		card.setVisibility(View.VISIBLE);

		((TextView) root.findViewById(R.id.home_today_overline)).setText(session.rowed > 0 ? R.string.home_today_done : R.string.home_today_overline);
		((TextView) root.findViewById(R.id.home_today_name)).setText(session.program.name.get());
		((TextView) root.findViewById(R.id.home_today_info)).setText(Ui.describeTotal(getActivity(), session.program));
		((SegmentsView) root.findViewById(R.id.home_today_segments)).setData(new SegmentsData(session.program));
		TextView notes = root.findViewById(R.id.home_today_notes);
		notes.setText(session.notes);
		notes.setVisibility(session.notes.isEmpty() ? View.GONE : View.VISIBLE);
		card.setContentDescription(getString(R.string.home_today_start, session.program.name.get()));
	}

	/**
	 * The next sessions of the training plan after today.
	 */
	private void updateComingUp() {
		LinearLayout list = root.findViewById(R.id.home_week_plan);
		list.removeAllViews();

		long today = Coach.today();
		int count = 0;
		for (final Coach.Session session : planSessions) {
			if (session.date <= today || session.rowed > 0) {
				continue;
			}
			View row = LayoutInflater.from(getActivity()).inflate(R.layout.layout_home_plan_row, list, false);
			((TextView) row.findViewById(R.id.plan_row_date)).setText(DateUtils.formatDateTime(getActivity(), session.date,
					DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_ABBREV_WEEKDAY | DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_NO_YEAR | DateUtils.FORMAT_ABBREV_MONTH));
			// the date is shown already: drop a leading "Sun · " or "W2 Sun · " from the name
			String name = session.program.name.get();
			String shorter = name.replaceFirst("^(W\\d+\\s+)?\\p{L}{2,9}\\s*·\\s*", "");
			if (shorter.length() < name.length() && name.toLowerCase().contains(session.day.toLowerCase()) && shorter.length() > 0) {
				name = shorter;
			}
			((TextView) row.findViewById(R.id.plan_row_name)).setText(name);
			((TextView) row.findViewById(R.id.plan_row_info)).setText(Ui.describeTotal(getActivity(), session.program));
			row.setOnClickListener(new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					open(session.program);
				}
			});
			list.addView(row);
			if (++count == 3) {
				break;
			}
		}
		root.findViewById(R.id.home_week_plan_title).setVisibility(count == 0 ? View.GONE : View.VISIBLE);
		list.setVisibility(count == 0 ? View.GONE : View.VISIBLE);
	}

	/**
	 * Start a program right away, as for the free row.
	 */
	private void start(Program program) {
		if (gym.connection == null && gym.connecting == false) {
			showConnect(false);
			return;
		}

		startActivity(CountdownActivity.createIntent(getActivity(), program, null));
	}

	@Override
	public void onStop() {
		gym.removeListener(this);
		started = false;
		stopHeartMonitor();

		super.onStop();
	}

	@Override
	public void changed(Object scope) {
		if (scope == Gym.CONNECTION) {
			// with the rower the monitor is connected for rowing
			if (gym.connection != null || gym.connecting) {
				stopHeartMonitor();
			} else {
				startHeartMonitor();
			}
			updateConnection();
		} else if (scope instanceof svenmeier.coxswain.gym.Measurement) {
			updateHeart();
		}
	}

	private void initCategories(ChipGroup group) {
		group.removeAllViews();

		addCategory(group, null, R.string.preset_category_all);
		for (Presets.Category category : Presets.Category.values()) {
			if (category != Presets.Category.FREE) {
				addCategory(group, category, category.label);
			}
		}
	}

	private void addCategory(ChipGroup group, final Presets.Category category, int label) {
		Chip chip = (Chip) LayoutInflater.from(getActivity()).inflate(R.layout.layout_chip, group, false);
		chip.setText(label);
		chip.setId(View.generateViewId());
		chip.setChecked(this.category == category);
		chip.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
			@Override
			public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
				if (isChecked) {
					HomeFragment.this.category = category;
					updatePrograms();
				}
			}
		});
		group.addView(chip);
	}

	private void updateConnection() {
		if (connectionView == null) {
			return;
		}

		int dot;
		String text;
		if (gym.connection != null) {
			text = gym.connection;
			dot = R.attr.cx_good;
		} else if (gym.connecting) {
			text = getString(R.string.home_connecting);
			dot = R.attr.cx_accent;
		} else {
			text = getString(R.string.home_not_connected);
			dot = R.attr.cx_danger;
		}
		connectionView.setText(text);

		GradientDrawable circle = new GradientDrawable();
		circle.setShape(GradientDrawable.OVAL);
		circle.setColor(Ui.color(getActivity(), dot));
		int size = Ui.dp(getActivity(), 8);
		circle.setSize(size, size);
		circle.setBounds(0, 0, size, size);
		connectionView.setCompoundDrawables(circle, null, null, null);
		connectionView.setContentDescription(getString(R.string.home_connection_description, text));

		updateHeart();
	}

	private void startHeartMonitor() {
		if (!started || heartMonitor != null || getActivity() == null || gym.connection != null || gym.connecting) {
			return;
		}

		String address = HeartSetup.address(getActivity());
		if (address == null) {
			return;
		}

		heartMonitor = new svenmeier.coxswain.bluetooth.HeartMonitor(getActivity(), address, new svenmeier.coxswain.bluetooth.HeartMonitor.Listener() {
			@Override
			public void onPulse(int pulse) {
				monitorPulse = pulse;
				svenmeier.coxswain.analytics.Analytics.get(getActivity() == null ? gym.getContext() : getActivity()).onPulse("bluetooth", pulse);
				updateHeart();
			}
		});
	}

	private void stopHeartMonitor() {
		if (heartMonitor != null) {
			heartMonitor.close();
			heartMonitor = null;
		}
		if (monitorPulse != 0) {
			monitorPulse = 0;
			updateHeart();
		}
	}

	/**
	 * The heart beside the connection: the pulse from whatever is connected, or from the Bluetooth monitor without the rower,
	 * else red if a Bluetooth monitor is set up, grey if not.
	 */
	private void updateHeart() {
		if (heartView == null || getActivity() == null) {
			return;
		}

		String device = HeartSetup.device(getActivity());
		// the pulse from whatever is connected: the rower's own input, Bluetooth, Ant+ or a sensor
		int pulse = gym.connection != null ? gym.getMeasurement().getPulse() : monitorPulse;
		int state = pulse > 0 ? pulse : (device == null ? -2 : -1);
		if (state == heartShown) {
			return;
		}
		heartShown = state;

		android.graphics.drawable.Drawable heart = androidx.core.content.ContextCompat.getDrawable(getActivity(), R.drawable.ic_cx_heart).mutate();
		heart.setTint(Ui.color(getActivity(), pulse > 0 || device != null ? R.attr.cx_danger : R.attr.cx_muted));
		int size = Ui.dp(getActivity(), 18);
		heart.setBounds(0, 0, size, size);
		heartView.setCompoundDrawables(heart, null, null, null);

		String description;
		if (pulse > 0) {
			heartView.setText(String.valueOf(pulse));
			heartView.setCompoundDrawablePadding(Ui.dp(getActivity(), 5));
			description = pulse + " bpm";
		} else {
			heartView.setText(null);
			heartView.setCompoundDrawablePadding(0);
			description = device == null ? getString(R.string.home_heart_off) : getString(R.string.home_heart_ready, device);
		}
		heartView.setContentDescription(getString(R.string.home_heart_description, description));
	}

	private void updatePrograms() {
		if (presetsView == null) {
			return;
		}
		LayoutInflater inflater = LayoutInflater.from(getActivity());

		List<Program> presets = new ArrayList<>();
		List<Program> mine = new ArrayList<>();
		for (Program program : programs) {
			Presets.Preset preset = Presets.get(program.preset.get());
			if (preset == null) {
				if (planProgramIds.contains(propoid.db.aspect.Row.getID(program)) == false) {
					mine.add(program);
				}
			} else if (preset.category != Presets.Category.FREE) {
				if (category == null || category == preset.category) {
					presets.add(program);
				}
			}
		}
		Collections.sort(presets, new Comparator<Program>() {
			@Override
			public int compare(Program a, Program b) {
				return Integer.compare(Presets.indexOf(a.preset.get()), Presets.indexOf(b.preset.get()));
			}
		});
		Collections.sort(mine, new Comparator<Program>() {
			@Override
			public int compare(Program a, Program b) {
				return String.valueOf(a.name.get()).compareToIgnoreCase(String.valueOf(b.name.get()));
			}
		});

		presetsView.removeAllViews();
		for (final Program program : presets) {
			View item = inflater.inflate(R.layout.layout_preset_item, presetsView, false);
			Presets.Preset preset = Presets.get(program.preset.get());

			((TextView) item.findViewById(R.id.preset_name)).setText(program.name.get());
			((TextView) item.findViewById(R.id.preset_info)).setText(getString(preset.category.label) + " · " + Ui.describeTotal(getActivity(), program));
			((TextView) item.findViewById(R.id.preset_effort)).setText(Ui.effortLabel(getActivity(), preset.effort));
			Ui.effortBars((LinearLayout) item.findViewById(R.id.preset_effort_bars), preset.effort);
			((SegmentsView) item.findViewById(R.id.preset_segments)).setData(new SegmentsData(program));

			item.setOnClickListener(new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					open(program);
				}
			});
			item.findViewById(R.id.preset_menu).setOnClickListener(new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					presetMenu(program);
				}
			});
			presetsView.addView(item);
		}

		programsView.removeAllViews();
		for (final Program program : mine) {
			View row = inflater.inflate(R.layout.layout_program_row, programsView, false);
			((TextView) row.findViewById(R.id.program_name)).setText(program.name.get());
			((TextView) row.findViewById(R.id.program_duration)).setText(Ui.describeTotal(getActivity(), program));
			((SegmentsView) row.findViewById(R.id.program_segments)).setData(new SegmentsData(program));
			row.setOnClickListener(new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					open(program);
				}
			});
			row.findViewById(R.id.program_menu).setOnClickListener(new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					programMenu(program);
				}
			});
			programsView.addView(row);
		}
		programsView.setVisibility(mine.isEmpty() ? View.GONE : View.VISIBLE);
		programsEmpty.setVisibility(mine.isEmpty() ? View.VISIBLE : View.GONE);
	}

	private void updateWeek() {
		if (root == null || getActivity() == null) {
			return;
		}

		Calendar calendar = Calendar.getInstance();
		calendar.set(Calendar.HOUR_OF_DAY, 0);
		calendar.set(Calendar.MINUTE, 0);
		calendar.set(Calendar.SECOND, 0);
		calendar.set(Calendar.MILLISECOND, 0);
		while (calendar.get(Calendar.DAY_OF_WEEK) != calendar.getFirstDayOfWeek()) {
			calendar.add(Calendar.DATE, -1);
		}
		long from = calendar.getTimeInMillis();
		calendar.add(Calendar.DATE, 7);
		long to = calendar.getTimeInMillis();

		int[] days = new int[7];
		Coach.Session[] planned = new Coach.Session[7];
		for (Coach.Session session : planSessions) {
			if (session.date >= from && session.date < to) {
				int day = (int) Math.round((session.date - from) / (double) DateUtils.DAY_IN_MILLIS);
				if (day >= 0 && day < 7 && planned[day] == null) {
					planned[day] = session;
				}
			}
		}
		int distance = 0, duration = 0, count = 0;
		for (Workout workout : workouts) {
			Long start = workout.start.get();
			if (start == null || start < from || start >= to) {
				continue;
			}
			distance += workout.distance.get();
			duration += workout.duration.get();
			count++;

			int day = (int) ((start - from) / DateUtils.DAY_IN_MILLIS);
			if (day >= 0 && day < 7) {
				days[day] += workout.distance.get();
			}
		}

		((TextView) root.findViewById(R.id.home_week_distance)).setText(svenmeier.coxswain.rower.Distance.m(getActivity(), distance).formatted());
		((TextView) root.findViewById(R.id.home_week_duration)).setText(Ui.duration(duration));
		((TextView) root.findViewById(R.id.home_week_count)).setText(String.valueOf(count));
		((TextView) root.findViewById(R.id.home_week_range)).setText(DateUtils.formatDateRange(getActivity(), from, to - 1,
				DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH | DateUtils.FORMAT_NO_YEAR));

		LinearLayout bars = root.findViewById(R.id.home_week_bars);
		bars.removeAllViews();
		int max = 1;
		for (int day : days) {
			max = Math.max(max, day);
		}
		String[] weekdays = new DateFormatSymbols().getShortWeekdays();
		Calendar dayCalendar = Calendar.getInstance();
		dayCalendar.setTimeInMillis(from);
		for (int d = 0; d < 7; d++) {
			LinearLayout column = new LinearLayout(getActivity());
			column.setOrientation(LinearLayout.VERTICAL);
			column.setGravity(android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
			LinearLayout.LayoutParams columnParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
			columnParams.leftMargin = columnParams.rightMargin = Ui.dp(getActivity(), 3);
			column.setLayoutParams(columnParams);

			View bar = new View(getActivity());
			int height = Math.max(Ui.dp(getActivity(), 4), Ui.dp(getActivity(), 40) * days[d] / max);
			if (planned[d] != null && days[d] == 0) {
				// planned, not rowed yet: an outline
				height = Ui.dp(getActivity(), 20);
				GradientDrawable outline = new GradientDrawable();
				outline.setCornerRadius(Ui.dp(getActivity(), 5));
				boolean past = planned[d].date < Coach.today();
				outline.setStroke(Ui.dp(getActivity(), 2), Ui.color(getActivity(), past ? R.attr.cx_muted : R.attr.cx_accent));
				bar.setBackground(outline);
			} else {
				bar.setBackgroundResource(R.drawable.bg_card2);
				bar.getBackground().mutate().setTint(Ui.color(getActivity(), days[d] > 0 ? R.attr.cx_accent : R.attr.cx_line));
			}
			bar.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(getActivity(), 14), height));
			column.addView(bar);

			TextView label = new TextView(getActivity());
			label.setTextSize(10);
			label.setTextColor(Ui.color(getActivity(), R.attr.cx_muted));
			String weekday = weekdays[dayCalendar.get(Calendar.DAY_OF_WEEK)];
			label.setText(weekday.isEmpty() ? "" : weekday.substring(0, 1));
			if (planned[d] != null) {
				label.setTextColor(Ui.color(getActivity(), planned[d].date < Coach.today() && planned[d].rowed == 0 ? R.attr.cx_muted : R.attr.cx_accent_text));
				label.setTypeface(null, android.graphics.Typeface.BOLD);
				column.setContentDescription(weekday + ": " + planned[d].program.name.get());
			}
			label.setPadding(0, Ui.dp(getActivity(), 4), 0, 0);
			column.addView(label);

			bars.addView(column);
			dayCalendar.add(Calendar.DATE, 1);
		}

		updateComingUp();

		TextView lastTitle = root.findViewById(R.id.home_last_title);
		TextView lastCounts = root.findViewById(R.id.home_last_counts);
		if (workouts.isEmpty()) {
			lastTitle.setText(R.string.home_no_workout);
			lastCounts.setText(R.string.home_no_workout_hint);
		} else {
			Workout last = workouts.get(0);
			String when = DateUtils.getRelativeTimeSpanString(last.start.get(), System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS).toString();
			lastTitle.setText(getString(R.string.home_last_workout, last.programName(getString(R.string.preset_free_row)), when));
			List<String> parts = new ArrayList<>();
			parts.add(svenmeier.coxswain.rower.Distance.m(getActivity(), last.distance.get()).formatted());
			parts.add(Ui.duration(last.duration.get()));
			if (last.distance.get() > 0) {
				parts.add(getString(R.string.ui_split, Ui.duration(Math.round(last.duration.get() * 500f / last.distance.get()))));
			}
			lastCounts.setText(Ui.join(parts));
		}
	}

	private void freeRow() {
		if (gym.connection == null && gym.connecting == false) {
			showConnect(true);
			return;
		}

		svenmeier.coxswain.analytics.Analytics.get(getActivity()).track("Just Row Started");
		startActivity(CountdownActivity.createIntent(getActivity(), gym.getFreeRow(), null));
	}

	/**
	 * Choose the strokes per block, then row with the stroke coach.
	 */
	private void strokeCoach() {
		if (gym.connection == null && gym.connecting == false) {
			showConnect(true);
			return;
		}

		final int last = gym.getStrokeCoachBlock();
		String[] hints = getResources().getStringArray(R.array.stroke_coach_block_hints);
		Ui.Sheet sheet = new Ui.Sheet(getActivity(), getString(R.string.stroke_coach_block_title),
				getString(R.string.stroke_coach_block_subtitle, svenmeier.coxswain.gym.StrokeCoach.WARMUP + svenmeier.coxswain.gym.StrokeCoach.CALIBRATION));
		for (int b = 0; b < svenmeier.coxswain.gym.StrokeCoach.BLOCKS.length; b++) {
			final int block = svenmeier.coxswain.gym.StrokeCoach.BLOCKS[b];
			String label = getResources().getQuantityString(R.plurals.stroke_coach_block_strokes, block, block);
			String hint = hints[b];
			if (block == last) {
				hint = hint + " · " + getString(R.string.stroke_coach_block_last);
			}
			sheet.add(label, hint, new Runnable() {
				@Override
				public void run() {
					propoid.util.content.Preference.getInt(getActivity(), R.string.preference_stroke_coach_block).set(block);
					svenmeier.coxswain.analytics.Analytics.get(getActivity()).track("Stroke Coach Started", svenmeier.coxswain.analytics.Analytics.props("block_strokes", block));
					startActivity(CountdownActivity.createIntent(getActivity(), gym.getStrokeCoach(), null));
				}
			}, false);
		}
		sheet.show();
	}

	private void open(Program program) {
		startActivity(ProgramDetailActivity.createIntent(getActivity(), program));
	}

	/**
	 * How to connect the rower.
	 */
	private void showConnect(boolean forFreeRow) {
		final MainActivity activity = (MainActivity) getActivity();

		String title = getString(forFreeRow ? R.string.connect_title_free_row : R.string.connect_title);
		String subtitle = gym.connection != null ? getString(R.string.connect_connected, gym.connection) : getString(R.string.connect_subtitle);

		Ui.Sheet sheet = new Ui.Sheet(activity, title, subtitle)
				.add(R.string.connect_usb, getString(R.string.connect_usb_hint), new Runnable() {
					@Override
					public void run() {
						Toast.makeText(activity, R.string.connect_usb_hint, Toast.LENGTH_LONG).show();
					}
				})
				.add(R.string.action_bluetooth, getString(R.string.connect_bluetooth_hint), new Runnable() {
					@Override
					public void run() {
						activity.connectBluetooth();
					}
				})
				;
		addMock(sheet, activity);
		sheet.show();
	}

	private void addMock(Ui.Sheet sheet, final MainActivity activity) {
		if (BuildConfig.DEBUG) {
			sheet.add(R.string.connect_mock, getString(R.string.connect_mock_hint), new Runnable() {
				@Override
				public void run() {
					activity.connectMock();
				}
			});
		}
	}

	private void showMore() {
		final MainActivity activity = (MainActivity) getActivity();

		Ui.Sheet sheet = new Ui.Sheet(activity, getString(R.string.home_more), null)
				.add(R.string.action_settings, getString(R.string.more_settings_hint), new Runnable() {
					@Override
					public void run() {
						activity.openSettings();
					}
				})
				.add(R.string.action_import, getString(R.string.more_import_hint), new Runnable() {
					@Override
					public void run() {
						activity.importFile();
					}
				})
				.add(R.string.action_bluetooth, getString(R.string.connect_bluetooth_hint), new Runnable() {
					@Override
					public void run() {
						activity.connectBluetooth();
					}
				})
				;
		addMock(sheet, activity);
		sheet.add(R.string.diagnostics_share, getString(R.string.diagnostics_share_hint), new Runnable() {
			@Override
			public void run() {
				svenmeier.coxswain.Diagnostics.share(activity);
			}
		});
		sheet.add(R.string.action_help, getString(R.string.more_help_hint), new Runnable() {
					@Override
					public void run() {
						activity.openHelp();
					}
				});
		sheet.show();
	}

	private void newProgram() {
		Program program = gym.newProgram();

		startActivity(ProgramActivity.createIntent(getActivity(), program));
	}

	private void select(Program program) {
		gym.select(program);

		Toast.makeText(getActivity(), getString(R.string.home_selected, program.name.get()), Toast.LENGTH_SHORT).show();
	}

	private void presetMenu(final Program program) {
		new Ui.Sheet(getActivity(), program.name.get(), getString(R.string.home_preset_options))
				.add(R.string.action_select, getString(R.string.menu_select_hint), new Runnable() {
					@Override
					public void run() {
						select(program);
					}
				})
				.add(R.string.menu_copy_preset, getString(R.string.menu_copy_preset_hint), new Runnable() {
					@Override
					public void run() {
						Program duplicate = gym.duplicateProgram(program);
						startActivity(ProgramActivity.createIntent(getActivity(), duplicate));
					}
				})
				.add(R.string.action_export, getString(R.string.menu_export_program_hint), new Runnable() {
					@Override
					public void run() {
						ExportProgramDialogFragment.create(program).show(getParentFragmentManager(), "export");
					}
				})
				.show();
	}

	private void programMenu(final Program program) {
		new Ui.Sheet(getActivity(), program.name.get(), getString(R.string.home_program_options))
				.add(R.string.action_select, getString(R.string.menu_select_hint), new Runnable() {
					@Override
					public void run() {
						select(program);
					}
				})
				.add(R.string.action_edit, getString(R.string.menu_edit_hint), new Runnable() {
					@Override
					public void run() {
						startActivity(ProgramActivity.createIntent(getActivity(), program));
					}
				})
				.add(R.string.action_export, getString(R.string.menu_export_program_hint), new Runnable() {
					@Override
					public void run() {
						ExportProgramDialogFragment.create(program).show(getParentFragmentManager(), "export");
					}
				})
				.add(R.string.action_duplicate, getString(R.string.menu_duplicate_hint), new Runnable() {
					@Override
					public void run() {
						Program duplicate = gym.duplicateProgram(program);
						startActivity(ProgramActivity.createIntent(getActivity(), duplicate));
					}
				})
				.add(getString(R.string.action_delete), getString(R.string.menu_delete_program_hint), new Runnable() {
					@Override
					public void run() {
						DeleteDialogFragment.create(program).show(getParentFragmentManager(), "delete");
					}
				}, true)
				.show();
	}
}
