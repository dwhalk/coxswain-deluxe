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
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import java.util.ArrayList;
import java.util.List;

import svenmeier.coxswain.gym.Presets;
import svenmeier.coxswain.gym.Program;
import svenmeier.coxswain.view.Ui;

/**
 * All personal bests, with a deliberately hard to trigger reset.
 */
public class PersonalBestsActivity extends AbstractActivity {

	private Gym gym;

	private boolean destroyed;

	@Override
	protected void onCreate(Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);

		if (savedInstanceState == null) {
			svenmeier.coxswain.analytics.Analytics.get(this).track("Top Rows Viewed");
		}

		gym = Gym.instance(this);

		setContentView(R.layout.layout_bests);
		setTitle(R.string.bests_title);

		findViewById(R.id.bests_reset).setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				confirmReset();
			}
		});

		load();
	}

	@Override
	protected void onDestroy() {
		destroyed = true;

		super.onDestroy();
	}

	private void load() {
		final long since = Bests.since(this);

		long now = System.currentTimeMillis();
		((TextView) findViewById(R.id.bests_since)).setText(since == 0 ? getString(R.string.bests_since_ever)
				: getString(R.string.bests_since, DateUtils.formatDateTime(this, Math.min(since, now), DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_YEAR)));

		new Thread(new Runnable() {
			@Override
			public void run() {
				final List<Bests.Result> results = new ArrayList<>();
				try {
					List<Program> programs = new ArrayList<>(gym.getPrograms().list());
					java.util.Collections.sort(programs, new java.util.Comparator<Program>() {
						@Override
						public int compare(Program a, Program b) {
							int ia = Presets.indexOf(a.preset.get());
							int ib = Presets.indexOf(b.preset.get());
							ia = ia < 0 ? Integer.MAX_VALUE : ia;
							ib = ib < 0 ? Integer.MAX_VALUE : ib;
							if (ia != ib) {
								return Integer.compare(ia, ib);
							}
							return String.valueOf(a.name.get()).compareToIgnoreCase(String.valueOf(b.name.get()));
						}
					});
					for (Program program : programs) {
						Bests.Result result = Bests.of(gym, program, since, true);
						if (result.best != null) {
							results.add(result);
						}
					}
				} catch (Exception ex) {
					return;
				}
				runOnUiThread(new Runnable() {
					@Override
					public void run() {
						if (destroyed == false) {
							show(results);
						}
					}
				});
			}
		}).start();
	}

	private void show(List<Bests.Result> results) {
		LinearLayout list = findViewById(R.id.bests_list);
		list.removeAllViews();
		list.setVisibility(results.isEmpty() ? View.GONE : View.VISIBLE);
		findViewById(R.id.bests_empty).setVisibility(results.isEmpty() ? View.VISIBLE : View.GONE);

		LayoutInflater inflater = LayoutInflater.from(this);
		for (final Bests.Result result : results) {
			View row = inflater.inflate(R.layout.layout_profile_row, list, false);
			((TextView) row.findViewById(R.id.row_label)).setText(result.program.name.get());
			TextView subtitle = row.findViewById(R.id.row_subtitle);
			List<String> parts = new ArrayList<>();
			parts.add(DateUtils.formatDateTime(this, result.best.start.get(), DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH | DateUtils.FORMAT_SHOW_YEAR));
			if (result.fastest500 > 0) {
				parts.add(getString(R.string.bests_fastest_500, Bests.formatTenths(result.fastest500)));
			}
			subtitle.setText(Ui.join(parts));
			subtitle.setVisibility(View.VISIBLE);
			((TextView) row.findViewById(R.id.row_value)).setText(Bests.format(this, result, result.best));
			row.setOnClickListener(new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					startActivity(ProgramDetailActivity.createIntent(PersonalBestsActivity.this, result.program));
				}
			});
			list.addView(row);
		}
	}

	private void confirmReset() {
		final String phrase = getString(R.string.bests_reset_phrase);

		final EditText input = new EditText(this);
		input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
		input.setSingleLine();
		input.setHint(phrase);

		LinearLayout frame = new LinearLayout(this);
		int padding = Ui.dp(this, 20);
		frame.setPadding(padding, Ui.dp(this, 8), padding, 0);
		frame.addView(input, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

		final AlertDialog dialog = new AlertDialog.Builder(this)
				.setTitle(R.string.bests_reset_title)
				.setMessage(getString(R.string.bests_reset_confirm, phrase))
				.setView(frame)
				.setPositiveButton(R.string.bests_reset_action, new DialogInterface.OnClickListener() {
					@Override
					public void onClick(DialogInterface d, int which) {
						if (phrase.equals(input.getText().toString().trim())) {
							Bests.reset(PersonalBestsActivity.this);
							Toast.makeText(PersonalBestsActivity.this, R.string.bests_reset_done, Toast.LENGTH_LONG).show();
							load();
						}
					}
				})
				.setNegativeButton(android.R.string.cancel, null)
				.create();
		dialog.show();

		final Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
		positive.setEnabled(false);
		input.addTextChangedListener(new TextWatcher() {
			@Override
			public void beforeTextChanged(CharSequence s, int start, int count, int after) {
			}

			@Override
			public void onTextChanged(CharSequence s, int start, int before, int count) {
			}

			@Override
			public void afterTextChanged(Editable s) {
				positive.setEnabled(phrase.equals(s.toString().trim()));
			}
		});
	}

	public static Intent createIntent(Context context) {
		return new Intent(context, PersonalBestsActivity.class);
	}
}
