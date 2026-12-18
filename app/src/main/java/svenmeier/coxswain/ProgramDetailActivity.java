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
package svenmeier.coxswain;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

import propoid.db.Reference;
import svenmeier.coxswain.gym.Presets;
import svenmeier.coxswain.gym.Program;
import svenmeier.coxswain.gym.Segment;
import svenmeier.coxswain.gym.Workout;
import svenmeier.coxswain.view.Ui;

/**
 * A program before rowing it: what it is, your best, and Start or Race.
 */
public class ProgramDetailActivity extends AbstractActivity {

	private static final int MAX_ATTEMPTS = 5;

	private Gym gym;

	private Program program;

	private Bests.Result result;

	private boolean destroyed;

	@Override
	protected void onCreate(Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);

		gym = Gym.instance(this);

		Reference<Program> reference = Reference.from(getIntent());
		program = reference == null ? null : gym.getProgram(reference);
		if (program == null) {
			finish();
			return;
		}

		setContentView(R.layout.layout_program_detail);
		setTitle("");

		if (savedInstanceState == null) {
			svenmeier.coxswain.analytics.Analytics.get(this).track("Program Viewed", svenmeier.coxswain.analytics.Analytics.props(
					"program_name", program.name.get(),
					"program_type", program.preset.get() != null ? "preset" : (new svenmeier.coxswain.coach.Coach(this).getPlanProgramIds().contains(propoid.db.aspect.Row.getID(program)) ? "claude" : "custom")));
		}

		Presets.Preset preset = Presets.get(program.preset.get());

		((TextView) findViewById(R.id.detail_category)).setText(Ui.category(this, program));
		((TextView) findViewById(R.id.detail_name)).setText(program.name.get());
		((TextView) findViewById(R.id.detail_info)).setText(Ui.describeTotal(this, program));

		int effort = preset != null ? preset.effort : effortOf(program);
		Ui.effortBars((LinearLayout) findViewById(R.id.detail_effort_bars), effort);
		((TextView) findViewById(R.id.detail_effort)).setText(Ui.effortLabel(this, effort));

		svenmeier.coxswain.view.SegmentRows.show(this, (LinearLayout) findViewById(R.id.detail_segments), program);

		findViewById(R.id.detail_start).setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				startActivity(CountdownActivity.createIntent(ProgramDetailActivity.this, program, null));
				finish();
			}
		});
		findViewById(R.id.detail_race).setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				if (result != null && result.best != null) {
					startActivity(CountdownActivity.createIntent(ProgramDetailActivity.this, program, result.best));
					finish();
				}
			}
		});

		showResult();
		load();
	}

	@Override
	protected void onDestroy() {
		destroyed = true;

		super.onDestroy();
	}

	@Override
	public boolean onCreateOptionsMenu(Menu menu) {
		if (program != null && program.isPreset() == false) {
			menu.add(0, 1, 0, R.string.action_edit);
		}
		return true;
	}

	@Override
	public boolean onOptionsItemSelected(MenuItem item) {
		if (item.getItemId() == 1) {
			startActivity(ProgramActivity.createIntent(this, program));
			return true;
		}
		return super.onOptionsItemSelected(item);
	}

	private int effortOf(Program program) {
		int max = 0;
		for (Segment segment : program.getSegments()) {
			max = Math.max(max, segment.difficulty.get().ordinal());
		}
		return Math.max(1, Math.min(5, max));
	}


	private void load() {
		final long since = Bests.since(this);
		new Thread(new Runnable() {
			@Override
			public void run() {
				final Bests.Result loaded;
				try {
					loaded = Bests.of(gym, program, since, true);
				} catch (Exception ex) {
					return;
				}
				runOnUiThread(new Runnable() {
					@Override
					public void run() {
						if (destroyed == false) {
							result = loaded;
							showResult();
						}
					}
				});
			}
		}).start();
	}

	private void showResult() {
		boolean hasBest = result != null && result.best != null;

		findViewById(R.id.detail_best).setVisibility(hasBest ? View.VISIBLE : View.GONE);
		findViewById(R.id.detail_no_best).setVisibility(hasBest ? View.GONE : View.VISIBLE);
		findViewById(R.id.detail_race).setVisibility(hasBest ? View.VISIBLE : View.GONE);
		findViewById(R.id.detail_attempts_title).setVisibility(hasBest ? View.VISIBLE : View.GONE);

		LinearLayout attempts = findViewById(R.id.detail_attempts);
		attempts.removeAllViews();
		attempts.setVisibility(hasBest ? View.VISIBLE : View.GONE);

		if (program.isOpen()) {
			((TextView) findViewById(R.id.detail_no_best)).setText(R.string.detail_no_race_free);
		}

		if (hasBest == false) {
			return;
		}

		((TextView) findViewById(R.id.detail_best_value)).setText(Bests.format(this, result, result.best));
		((TextView) findViewById(R.id.detail_best_date)).setText(DateUtils.formatDateTime(this, result.best.start.get(),
				DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_YEAR | DateUtils.FORMAT_ABBREV_MONTH)
				+ " · " + getString(R.string.detail_attempts, result.attempts.size()));
		((TextView) findViewById(R.id.detail_best_split)).setText(result.fastest500 > 0 ? Bests.formatTenths(result.fastest500) : "–");
		((TextView) findViewById(R.id.detail_best_rate)).setText(result.bestStrokeRate > 0 ? String.valueOf(result.bestStrokeRate) : "–");
		((TextView) findViewById(R.id.detail_best_pulse)).setText(result.bestPulse > 0 ? String.valueOf(result.bestPulse) : "–");

		LayoutInflater inflater = LayoutInflater.from(this);
		int count = 0;
		for (final Workout workout : result.attempts) {
			if (count++ >= MAX_ATTEMPTS) {
				break;
			}
			View row = inflater.inflate(R.layout.layout_attempt_row, attempts, false);
			((TextView) row.findViewById(R.id.attempt_date)).setText(DateUtils.formatDateTime(this, workout.start.get(),
					DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH | DateUtils.FORMAT_SHOW_TIME));
			((TextView) row.findViewById(R.id.attempt_value)).setText(Bests.format(this, result, workout));
			row.findViewById(R.id.attempt_badge).setVisibility(workout == result.best ? View.VISIBLE : View.GONE);
			row.setOnClickListener(new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					startActivity(SnapshotsActivity.createIntent(ProgramDetailActivity.this, workout));
				}
			});
			attempts.addView(row);
		}
	}

	public static Intent createIntent(Context context, Program program) {
		Intent intent = new Intent(context, ProgramDetailActivity.class);
		intent.setData(new Reference<>(program).toUri());
		return intent;
	}
}
