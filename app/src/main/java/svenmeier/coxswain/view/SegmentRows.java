package svenmeier.coxswain.view;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

import svenmeier.coxswain.R;
import svenmeier.coxswain.gym.Program;
import svenmeier.coxswain.gym.Segment;

/**
 * The segments of a program as a column.
 */
public class SegmentRows {

	/**
	 * Each segment in a row: a bar as long as the segment takes, colored by difficulty, with its target and limit.
	 */
	public static void show(Context context, LinearLayout rows, Program program) {
		rows.removeAllViews();

		List<Segment> segments = program.getSegments();
		int longest = 1;
		for (Segment segment : segments) {
			longest = Math.max(longest, segment.asDuration());
		}

		LayoutInflater inflater = LayoutInflater.from(context);
		for (int s = 0; s < segments.size(); s++) {
			Segment segment = segments.get(s);
			View row = inflater.inflate(R.layout.layout_segment_row, rows, false);

			((TextView) row.findViewById(R.id.segment_row_index)).setText(String.valueOf(s + 1));

			float share = segment.asDuration() > 0 ? Math.max(0.08f, segment.asDuration() / (float) longest) : 1f;
			View bar = row.findViewById(R.id.segment_row_bar);
			((LinearLayout.LayoutParams) bar.getLayoutParams()).weight = share;
			bar.getBackground().mutate().setLevel(segment.difficulty.get().ordinal());
			((LinearLayout.LayoutParams) row.findViewById(R.id.segment_row_rest).getLayoutParams()).weight = 1f - share;

			((TextView) row.findViewById(R.id.segment_row_target)).setText(target(context, segment));

			List<String> limit = new ArrayList<>();
			if (segment.speed.get() > 0) {
				limit.add(context.getString(R.string.ui_split, Ui.duration(Math.round(50000f / segment.speed.get()))));
			}
			if (segment.strokeRate.get() > 0) {
				limit.add(String.format(context.getString(R.string.strokeRate_strokesPerMinute_abbr), segment.strokeRate.get()));
			}
			if (segment.power.get() > 0) {
				limit.add(String.format(context.getString(R.string.power_watts_abbr), segment.power.get()));
			}
			if (segment.pulse.get() > 0) {
				limit.add(String.format(context.getString(R.string.pulse_beatsPerMinute_abbr), segment.pulse.get()));
			}
			limit.add(context.getString(Ui.difficultyLabel(segment.difficulty.get())));
			((TextView) row.findViewById(R.id.segment_row_limit)).setText(Ui.join(limit));

			rows.addView(row);
		}
	}

	private static String target(Context context, Segment segment) {
		if (segment.distance.get() > 0) {
			return Ui.meters(context, segment.distance.get());
		} else if (segment.duration.get() > 0) {
			return Ui.duration(segment.duration.get());
		} else if (segment.strokes.get() > 0) {
			return String.format(context.getString(R.string.strokes_count), segment.strokes.get());
		} else if (segment.energy.get() > 0) {
			return String.format(context.getString(R.string.energy_kilocalories), segment.energy.get());
		}
		return context.getString(R.string.ui_no_target);
	}
}
