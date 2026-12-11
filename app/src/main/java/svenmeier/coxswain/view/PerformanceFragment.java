/*
 * Copyright 2015 Sven Meier
 *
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
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

import propoid.db.aspect.Row;
import propoid.ui.list.MatchLookup;
import propoid.util.content.Preference;
import svenmeier.coxswain.Gym;
import svenmeier.coxswain.R;
import svenmeier.coxswain.gym.Workout;
import svenmeier.coxswain.rower.Distance;
import svenmeier.coxswain.rower.Energy;
import svenmeier.coxswain.rower.Stroke;

/**
 * Stats: totals per day, week or month of the workouts included in stats (and of the selected
 * program only, if one is selected).
 */
public class PerformanceFragment extends Fragment implements Gym.Listener {

	/**
	 * Periods in the bar chart.
	 */
	private static final int BARS = 8;

	/**
	 * Periods added by "show older".
	 */
	private static final int MORE = 26;

	private Gym gym;

	private Preference<TimeUnit> unitPreference;

	private TimeUnit unit = TimeUnit.WEEK;

	/**
	 * Count of periods loaded, the newest first.
	 */
	private int periods = MORE;

	private Performance[] performances = new Performance[0];

	private View root;

	private MatchLookup<Workout> lookup;

	@Override
	public void onAttach(Context context) {
		super.onAttach(context);

		gym = Gym.instance(context);

		unitPreference = Preference.getEnum(context, TimeUnit.class, R.string.preference_performance_unit).fallback(TimeUnit.WEEK);
		unit = unitPreference.get();

		gym.addListener(this);
	}

	@Override
	public void onDetach() {
		gym.removeListener(this);

		super.onDetach();
	}

	@Override
	public void changed(Object scope) {
		if (scope == null && root != null) {
			// e.g. another program was selected
			load();
		}
	}

	@Override
	public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
		root = inflater.inflate(R.layout.layout_performance, container, false);

		bindPeriod(R.id.stats_day, TimeUnit.DAY);
		bindPeriod(R.id.stats_week, TimeUnit.WEEK);
		bindPeriod(R.id.stats_month, TimeUnit.MONTH);

		root.findViewById(R.id.stats_older).setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				periods += MORE;
				load();
			}
		});

		updatePeriods();

		return root;
	}

	@Override
	public void onActivityCreated(@Nullable Bundle savedInstanceState) {
		super.onActivityCreated(savedInstanceState);

		load();
	}

	private void bindPeriod(int id, final TimeUnit unit) {
		root.findViewById(id).setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				if (PerformanceFragment.this.unit != unit) {
					PerformanceFragment.this.unit = unit;
					unitPreference.set(unit);
					periods = MORE;
					updatePeriods();
					load();
				}
			}
		});
	}

	private void updatePeriods() {
		int[] ids = {R.id.stats_day, R.id.stats_week, R.id.stats_month};
		TimeUnit[] units = {TimeUnit.DAY, TimeUnit.WEEK, TimeUnit.MONTH};
		for (int i = 0; i < ids.length; i++) {
			TextView view = root.findViewById(ids[i]);
			boolean selected = units[i] == unit;
			if (selected) {
				GradientDrawable background = new GradientDrawable();
				background.setCornerRadius(Ui.dp(getActivity(), 18));
				background.setColor(Ui.color(getActivity(), R.attr.cx_card2));
				view.setBackground(background);
			} else {
				view.setBackground(null);
			}
			view.setTextColor(Ui.color(getActivity(), selected ? R.attr.cx_text : R.attr.cx_muted));
		}
	}

	/**
	 * Load all workouts of the shown periods at once and sum them up per period.
	 */
	private void load() {
		final TimeUnit unit = this.unit;
		final int count = periods;

		final long from = unit.getFrom(count - 1);
		final long to = unit.getTo(0);

		if (lookup != null) {
			lookup.destroy(0, this);
		}
		lookup = new MatchLookup<Workout>(gym.getWorkouts(from, to)) {
			@Override
			protected void onLookup(List<Workout> workouts) {
				Performance[] result = new Performance[count];
				for (int p = 0; p < count; p++) {
					result[p] = new Performance(unit.getFrom(p), unit.getTo(p));
				}
				for (Workout workout : workouts) {
					Long start = workout.start.get();
					if (start == null) {
						continue;
					}
					for (Performance performance : result) {
						if (start >= performance.from && start < performance.to) {
							performance.add(workout);
							break;
						}
					}
				}
				workouts.clear();

				performances = result;
				show();
			}
		};
		lookup.restartLoader(0, this);
	}

	private void show() {
		if (root == null || getActivity() == null) {
			return;
		}
		Context context = getActivity();

		TextView filter = root.findViewById(R.id.stats_filter);
		if (gym.program != null && Row.getID(gym.program) != Row.TRANSIENT) {
			filter.setVisibility(View.VISIBLE);
			filter.setText(getString(R.string.stats_filtered, gym.program.name.get()));
		} else {
			filter.setVisibility(View.GONE);
		}

		int bars = Math.min(BARS, performances.length);

		// headline and bars, oldest left
		((TextView) root.findViewById(R.id.stats_headline)).setText(getString(unit.headline, bars));
		int total = 0;
		int max = 1;
		for (int p = 0; p < bars; p++) {
			total += performances[p].distance;
			max = Math.max(max, performances[p].distance);
		}
		((TextView) root.findViewById(R.id.stats_total)).setText(Distance.m(context, total).formatted());

		LinearLayout barsView = root.findViewById(R.id.stats_bars);
		barsView.removeAllViews();
		int height = Ui.dp(context, 112);
		for (int p = bars - 1; p >= 0; p--) {
			Performance performance = performances[p];

			LinearLayout column = new LinearLayout(context);
			column.setOrientation(LinearLayout.VERTICAL);
			column.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
			LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
			params.leftMargin = params.rightMargin = Ui.dp(context, 3);
			column.setLayoutParams(params);

			View bar = new View(context);
			GradientDrawable shape = new GradientDrawable();
			shape.setCornerRadius(Ui.dp(context, 5));
			shape.setColor(Ui.color(context, p == 0 ? R.attr.cx_accent : R.attr.cx_line));
			bar.setBackground(shape);
			bar.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					Math.max(Ui.dp(context, 4), height * performance.distance / max)));
			column.addView(bar);

			TextView label = new TextView(context);
			label.setText(unit.shortLabel(performance.from));
			label.setTextSize(11);
			label.setSingleLine();
			label.setGravity(Gravity.CENTER);
			label.setTextColor(Ui.color(context, p == 0 ? R.attr.cx_text : R.attr.cx_muted));
			label.setPadding(0, Ui.dp(context, 4), 0, 0);
			column.addView(label);

			barsView.addView(column);
		}

		showKpis();
		showTable();
	}

	private void showKpis() {
		LinearLayout kpis = root.findViewById(R.id.stats_kpis);
		kpis.removeAllViews();
		if (performances.length == 0) {
			return;
		}

		Context context = getActivity();
		Performance now = performances[0];
		Performance before = performances.length > 1 ? performances[1] : new Performance(0, 0);
		String vs = getString(unit.versus);

		List<View> cards = new ArrayList<>();

		// distance
		String distanceDelta;
		boolean distanceUp = now.distance > before.distance;
		if (before.distance == 0) {
			distanceDelta = getString(unit.sofar);
		} else {
			int percent = Math.round(100f * (now.distance - before.distance) / before.distance);
			distanceDelta = getString(R.string.stats_percent, signed(percent), vs);
		}
		cards.add(kpi(getString(unit.current), Distance.m(context, now.distance).formatted(), distanceDelta, distanceUp ? 1 : 0));

		// time
		int minutes = Math.round((now.duration - before.duration) / 60f);
		cards.add(kpi(getString(R.string.stats_time), Ui.duration(now.duration),
				minutes == 0 ? getString(R.string.stats_same, vs)
						: (Math.abs(minutes) < 60 ? getString(R.string.stats_minutes, signed(minutes), vs)
						: (minutes > 0 ? "+" : "−") + String.format(Locale.getDefault(), "%d:%02d h", Math.abs(minutes) / 60, Math.abs(minutes) % 60) + " " + vs), minutes > 0 ? 1 : 0));

		// workouts
		int workouts = now.count - before.count;
		cards.add(kpi(getString(R.string.stats_workouts), String.valueOf(now.count),
				workouts == 0 ? getString(R.string.stats_same, vs) : getString(R.string.stats_count, signed(workouts), vs), workouts > 0 ? 1 : 0));

		// split, lower is better
		int split = now.split();
		int beforeSplit = before.split();
		String splitDelta;
		int splitGood = 0;
		if (split == 0 || beforeSplit == 0) {
			splitDelta = "";
		} else if (split == beforeSplit) {
			splitDelta = getString(R.string.stats_same, vs);
		} else {
			int delta = split - beforeSplit;
			splitDelta = (delta < 0 ? "−" : "+") + Ui.duration(Math.abs(delta)) + " " + vs;
			splitGood = delta < 0 ? 1 : -1;
		}
		cards.add(kpi(getString(R.string.stats_split), split == 0 ? "–" : Ui.duration(split), splitDelta, splitGood));

		// energy and strokes, as in the former charts
		cards.add(kpi(getString(R.string.energy_label), Energy.kcal(context, now.energy).formatted(), "", 0));
		cards.add(kpi(getString(R.string.strokes_label), Stroke.count(context, now.strokes).formatted(), "", 0));

		for (int c = 0; c < cards.size(); c += 2) {
			LinearLayout row = new LinearLayout(context);
			row.setOrientation(LinearLayout.HORIZONTAL);
			row.addView(cards.get(c));
			if (c + 1 < cards.size()) {
				row.addView(cards.get(c + 1));
			}
			kpis.addView(row);
		}
	}

	/**
	 * @param good 1 for better, -1 for worse, 0 neutral
	 */
	private View kpi(String label, String value, String delta, int good) {
		View view = LayoutInflater.from(getActivity()).inflate(R.layout.layout_stats_kpi, null, false);
		view.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
		((LinearLayout.LayoutParams) view.getLayoutParams()).setMargins(Ui.dp(getActivity(), 4), Ui.dp(getActivity(), 4), Ui.dp(getActivity(), 4), Ui.dp(getActivity(), 4));
		((TextView) view.findViewById(R.id.kpi_label)).setText(label);
		((TextView) view.findViewById(R.id.kpi_value)).setText(value);
		TextView deltaView = view.findViewById(R.id.kpi_delta);
		deltaView.setText(delta);
		deltaView.setVisibility(delta.isEmpty() ? View.GONE : View.VISIBLE);
		deltaView.setTextColor(Ui.color(getActivity(), good > 0 ? R.attr.cx_good : (good < 0 ? R.attr.cx_danger : R.attr.cx_muted)));
		return view;
	}

	private String signed(int value) {
		return value > 0 ? "+" + value : (value < 0 ? "−" + (-value) : "0");
	}

	private void showTable() {
		Context context = getActivity();

		((TextView) root.findViewById(R.id.stats_table_title)).setText(unit.by);

		LinearLayout table = root.findViewById(R.id.stats_table);
		table.removeAllViews();
		LayoutInflater inflater = LayoutInflater.from(context);
		for (Performance performance : performances) {
			View row = inflater.inflate(R.layout.layout_stats_row, table, false);
			((TextView) row.findViewById(R.id.row_period)).setText(unit.longLabel(context, performance.from, performance.to));
			((TextView) row.findViewById(R.id.row_distance)).setText(performance.count == 0 ? "–" : Distance.m(context, performance.distance).formatted());
			((TextView) row.findViewById(R.id.row_time)).setText(performance.count == 0 ? "" : Ui.duration(performance.duration));
			((TextView) row.findViewById(R.id.row_count)).setText(performance.count == 0 ? "" : performance.count + "×");
			table.addView(row);
		}
	}

	private static class Performance {

		final long from;
		final long to;

		int count;
		int duration;
		int distance;
		int strokes;
		int energy;

		Performance(long from, long to) {
			this.from = from;
			this.to = to;
		}

		void add(Workout workout) {
			count++;
			duration += workout.duration.get();
			distance += workout.distance.get();
			strokes += workout.strokes.get();
			energy += workout.energy.get();
		}

		/**
		 * Average time per 500 m in seconds, 0 if unknown.
		 */
		int split() {
			return distance == 0 ? 0 : Math.round(duration * 500f / distance);
		}
	}

	/**
	 * Kept with its former names, they are stored in a preference.
	 */
	private enum TimeUnit {

		DAY(R.string.stats_last_days, R.string.stats_today, R.string.stats_vs_yesterday, R.string.stats_by_day, Calendar.DATE),

		WEEK(R.string.stats_last_weeks, R.string.stats_this_week, R.string.stats_vs_last_week, R.string.stats_by_week, Calendar.WEEK_OF_YEAR),

		MONTH(R.string.stats_last_months, R.string.stats_this_month, R.string.stats_vs_last_month, R.string.stats_by_month, Calendar.MONTH);

		final int headline;
		final int current;
		final int versus;
		final int by;
		final int field;
		final int sofar = R.string.stats_so_far;

		TimeUnit(int headline, int current, int versus, int by, int field) {
			this.headline = headline;
			this.current = current;
			this.versus = versus;
			this.by = by;
			this.field = field;
		}

		private Calendar start() {
			Calendar calendar = Calendar.getInstance();
			calendar.set(Calendar.HOUR_OF_DAY, 0);
			calendar.set(Calendar.MINUTE, 0);
			calendar.set(Calendar.SECOND, 0);
			calendar.set(Calendar.MILLISECOND, 0);
			if (this == WEEK) {
				while (calendar.get(Calendar.DAY_OF_WEEK) != calendar.getFirstDayOfWeek()) {
					calendar.add(Calendar.DATE, -1);
				}
			} else if (this == MONTH) {
				calendar.set(Calendar.DAY_OF_MONTH, 1);
			}
			return calendar;
		}

		/**
		 * Start of a period, 0 is the current one.
		 */
		long getFrom(int ago) {
			Calendar calendar = start();
			calendar.add(field, -ago);
			return calendar.getTimeInMillis();
		}

		long getTo(int ago) {
			Calendar calendar = start();
			calendar.add(field, -ago + 1);
			return calendar.getTimeInMillis();
		}

		String shortLabel(long from) {
			Calendar calendar = Calendar.getInstance();
			calendar.setTimeInMillis(from);
			switch (this) {
				case DAY:
					return String.valueOf(calendar.get(Calendar.DAY_OF_MONTH));
				case WEEK:
					return "W" + calendar.get(Calendar.WEEK_OF_YEAR);
				default:
					return new SimpleDateFormat("MMM", Locale.getDefault()).format(calendar.getTime());
			}
		}

		String longLabel(Context context, long from, long to) {
			switch (this) {
				case DAY:
					return DateUtils.formatDateTime(context, from, DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_ABBREV_WEEKDAY | DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH);
				case WEEK:
					return DateUtils.formatDateRange(context, from, to - 1, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH | DateUtils.FORMAT_NO_YEAR);
				default:
					return DateUtils.formatDateTime(context, from, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_NO_MONTH_DAY | DateUtils.FORMAT_SHOW_YEAR);
			}
		}
	}
}
