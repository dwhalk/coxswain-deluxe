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
import android.content.res.TypedArray;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.android.material.bottomsheet.BottomSheetDialog;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;

import svenmeier.coxswain.R;
import svenmeier.coxswain.gym.Difficulty;
import svenmeier.coxswain.gym.Presets;
import svenmeier.coxswain.gym.Program;
import svenmeier.coxswain.gym.Segment;

/**
 * Helpers for the new user interface.
 */
public class Ui {

	public static int color(Context context, int attr) {
		TypedArray array = context.obtainStyledAttributes(new int[]{attr});
		try {
			return array.getColor(0, 0);
		} finally {
			array.recycle();
		}
	}

	public static int dp(Context context, float dp) {
		return Math.round(dp * context.getResources().getDisplayMetrics().density);
	}

	public static int zone(Context context, Difficulty difficulty) {
		int id;
		switch (difficulty) {
			case REST: id = R.color.zone_rest; break;
			case EASY: id = R.color.zone_easy; break;
			case MEDIUM: id = R.color.zone_medium; break;
			case HARD: id = R.color.zone_hard; break;
			case PEAK: id = R.color.zone_peak; break;
			default: id = R.color.zone_none;
		}
		return context.getResources().getColor(id);
	}

	public static int difficultyLabel(Difficulty difficulty) {
		switch (difficulty) {
			case REST: return R.string.difficulty_rest;
			case EASY: return R.string.difficulty_easy;
			case MEDIUM: return R.string.difficulty_medium;
			case HARD: return R.string.difficulty_hard;
			case PEAK: return R.string.difficulty_peak;
			default: return R.string.difficulty_none;
		}
	}

	public static String number(int value) {
		return NumberFormat.getIntegerInstance().format(value);
	}

	public static String meters(Context context, int meters) {
		return context.getString(R.string.ui_meters, number(meters));
	}

	public static String duration(int seconds) {
		int hours = seconds / 3600;
		if (hours > 0) {
			return String.format("%d:%02d:%02d", hours, (seconds / 60) % 60, seconds % 60);
		}
		return String.format("%d:%02d", seconds / 60, seconds % 60);
	}

	/**
	 * Describe the totals of a program, e.g. "4,000 m · 7:00".
	 */
	public static String describeTotal(Context context, Program program) {
		int distance = 0, strokes = 0, energy = 0, time = 0;
		boolean estimated = false;
		Segment main = null;
		for (Segment segment : program.getSegments()) {
			distance += segment.distance.get();
			strokes += segment.strokes.get();
			energy += segment.energy.get();

			// time of every segment, estimated where the target is not a duration
			if (segment.duration.get() > 0) {
				time += segment.duration.get();
			} else if (segment.distance.get() > 0 && segment.speed.get() > 0) {
				time += Math.round(segment.distance.get() * 100f / segment.speed.get());
				estimated = true;
			} else {
				time += segment.asDuration();
				estimated = true;
			}

			// the limit of the first hardest segment is the one that matters
			if (main == null || segment.difficulty.get().ordinal() > main.difficulty.get().ordinal()) {
				main = segment;
			}
		}

		List<String> parts = new ArrayList<>();
		if (distance > 0) {
			parts.add(meters(context, distance));
		}
		if (strokes > 0) {
			parts.add(String.format(context.getString(R.string.strokes_count), strokes));
		}
		if (energy > 0) {
			parts.add(String.format(context.getString(R.string.energy_kilocalories), energy));
		}
		if (time > 0 && (estimated == false || program.getSegmentsCount() > 1)) {
			parts.add(estimated ? context.getString(R.string.ui_about, duration(time)) : duration(time));
		}
		if (main != null) {
			if (main.speed.get() > 0) {
				parts.add(context.getString(R.string.ui_split, duration(Math.round(50000f / main.speed.get()))));
			} else if (main.strokeRate.get() > 0) {
				parts.add(context.getString(R.string.ui_rate_minimum, main.strokeRate.get()));
			} else if (main.pulse.get() > 0) {
				parts.add(context.getString(R.string.ui_pulse_minimum, main.pulse.get()));
			} else if (main.power.get() > 0) {
				parts.add(context.getString(R.string.ui_power_minimum, main.power.get()));
			}
		}
		if (parts.isEmpty()) {
			return context.getString(R.string.ui_no_target);
		}
		return join(parts);
	}


	public static String join(List<String> parts) {
		StringBuilder builder = new StringBuilder();
		for (String part : parts) {
			if (builder.length() > 0) {
				builder.append(" · ");
			}
			builder.append(part);
		}
		return builder.toString();
	}

	public static String effortLabel(Context context, int effort) {
		int[] labels = {R.string.effort_1, R.string.effort_2, R.string.effort_3, R.string.effort_4, R.string.effort_5};
		return context.getString(labels[Math.max(1, Math.min(5, effort)) - 1]);
	}

	public static int effortColor(Context context, int effort) {
		int[] zones = {R.color.zone_easy, R.color.zone_easy, R.color.zone_medium, R.color.zone_hard, R.color.zone_peak};
		return context.getResources().getColor(zones[Math.max(1, Math.min(5, effort)) - 1]);
	}

	/**
	 * Fill a container with five small effort bars.
	 */
	public static void effortBars(LinearLayout container, int effort) {
		Context context = container.getContext();
		container.removeAllViews();
		int on = effortColor(context, effort);
		int off = color(context, R.attr.cx_line);
		for (int i = 1; i <= 5; i++) {
			View bar = new View(context);
			LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(context, 14), dp(context, 6));
			params.leftMargin = dp(context, 3);
			bar.setLayoutParams(params);
			bar.setBackgroundResource(R.drawable.bg_card2);
			bar.getBackground().mutate().setTint(i <= effort ? on : off);
			container.addView(bar);
		}
	}

	public static String category(Context context, Program program) {
		Presets.Preset preset = Presets.get(program.preset.get());
		if (preset == null) {
			return context.getString(R.string.home_my_program);
		}
		return context.getString(preset.category.label);
	}

	/**
	 * A bottom sheet with a title and actions, easy to hit with sweaty hands.
	 */
	public static class Sheet {

		private final Context context;

		private final BottomSheetDialog dialog;

		private final LinearLayout items;

		public Sheet(Context context, CharSequence title, CharSequence subtitle) {
			this.context = context;

			dialog = new BottomSheetDialog(context);
			View root = LayoutInflater.from(context).inflate(R.layout.layout_sheet, null);
			((TextView) root.findViewById(R.id.sheet_title)).setText(title);
			TextView subtitleView = root.findViewById(R.id.sheet_subtitle);
			if (subtitle == null) {
				subtitleView.setVisibility(View.GONE);
			} else {
				subtitleView.setText(subtitle);
			}
			items = root.findViewById(R.id.sheet_items);
			dialog.setContentView(root);
		}

		public Sheet add(int label, CharSequence subtitle, Runnable action) {
			return add(context.getString(label), subtitle, action, false);
		}

		public Sheet add(CharSequence label, CharSequence subtitle, final Runnable action, boolean danger) {
			View row = LayoutInflater.from(context).inflate(R.layout.layout_sheet_item, items, false);
			TextView labelView = row.findViewById(R.id.sheet_item_label);
			labelView.setText(label);
			if (danger) {
				labelView.setTextColor(color(context, R.attr.cx_danger));
			}
			TextView subtitleView = row.findViewById(R.id.sheet_item_subtitle);
			if (subtitle == null) {
				subtitleView.setVisibility(View.GONE);
			} else {
				subtitleView.setText(subtitle);
			}
			row.setOnClickListener(new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					dialog.dismiss();
					if (action != null) {
						action.run();
					}
				}
			});
			items.addView(row);
			return this;
		}

		public ViewGroup getItems() {
			return items;
		}

		public void show() {
			dialog.show();
		}
	}
}
