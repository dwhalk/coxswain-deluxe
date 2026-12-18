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

import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.text.format.DateUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import java.util.ArrayList;
import java.util.List;

import svenmeier.coxswain.coach.Coach;
import svenmeier.coxswain.view.SegmentsData;
import svenmeier.coxswain.view.SegmentsView;
import svenmeier.coxswain.view.Ui;

/**
 * Training plan by Claude: set a goal, check in through the Claude app, import the plan it replies with.
 */
public class CoachActivity extends AbstractActivity {

	public static final String CLAUDE_PACKAGE = "com.anthropic.claude";

	private Gym gym;

	private Coach coach;

	private boolean destroyed;

	private boolean busy;

	@Override
	protected void onCreate(Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);

		gym = Gym.instance(this);
		coach = new Coach(this);

		setContentView(R.layout.layout_coach);
		setTitle(R.string.coach_title);

		findViewById(R.id.coach_edit_goal).setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				editGoal();
			}
		});
		findViewById(R.id.coach_check_in).setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				checkIn(true);
			}
		});
		findViewById(R.id.coach_copy).setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				checkIn(false);
			}
		});
		findViewById(R.id.coach_paste).setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				paste();
			}
		});
		findViewById(R.id.coach_remove_plan).setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				confirmRemove();
			}
		});

		if (savedInstanceState == null) {
			onIntent(getIntent());
		}
	}

	@Override
	protected void onNewIntent(Intent intent) {
		super.onNewIntent(intent);

		onIntent(intent);
	}

	@Override
	protected void onResume() {
		super.onResume();

		updateGoal();
		loadPlan();
	}

	@Override
	protected void onDestroy() {
		destroyed = true;

		super.onDestroy();
	}

	private void onIntent(Intent intent) {
		if (intent != null && Intent.ACTION_SEND.equals(intent.getAction())) {
			CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
			Diagnostics.log("coach plan shared, length " + (text == null ? 0 : text.length()));
			importText(text == null ? null : text.toString());
		}
	}

	private void updateGoal() {
		TextView goal = findViewById(R.id.coach_goal);
		goal.setText(coach.hasGoal() ? coach.getGoal() : getString(R.string.coach_goal_none));

		List<String> parts = new ArrayList<>();
		if (coach.getPerWeek() > 0) {
			parts.add(getResources().getQuantityString(R.plurals.coach_per_week, coach.getPerWeek(), coach.getPerWeek()));
		}
		parts.add(getResources().getQuantityString(R.plurals.coach_weeks, coach.getWeeks(), coach.getWeeks()));
		if (coach.getNotes().length() > 0) {
			parts.add(coach.getNotes());
		}
		TextView details = findViewById(R.id.coach_goal_details);
		details.setText(Ui.join(parts));
		details.setVisibility(parts.isEmpty() ? View.GONE : View.VISIBLE);

		TextView last = findViewById(R.id.coach_last_check_in);
		long when = coach.getLastCheckIn();
		if (when == 0) {
			last.setVisibility(View.GONE);
		} else {
			last.setVisibility(View.VISIBLE);
			last.setText(getString(R.string.coach_last_check_in,
					DateUtils.getRelativeTimeSpanString(when, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)));
		}
	}

	private void editGoal() {
		int padding = Ui.dp(this, 20);
		LinearLayout frame = new LinearLayout(this);
		frame.setOrientation(LinearLayout.VERTICAL);
		frame.setPadding(padding, Ui.dp(this, 8), padding, 0);

		final EditText goal = new EditText(this);
		goal.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
		goal.setMinLines(2);
		goal.setHint(R.string.coach_goal_hint);
		goal.setText(coach.getGoal());
		frame.addView(goal, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

		final EditText perWeek = new EditText(this);
		perWeek.setInputType(InputType.TYPE_CLASS_NUMBER);
		perWeek.setSingleLine();
		perWeek.setHint(R.string.coach_per_week_hint);
		if (coach.getPerWeek() > 0) {
			perWeek.setText(String.valueOf(coach.getPerWeek()));
		}
		frame.addView(perWeek, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

		final EditText weeks = new EditText(this);
		weeks.setInputType(InputType.TYPE_CLASS_NUMBER);
		weeks.setSingleLine();
		weeks.setHint(R.string.coach_weeks_hint);
		weeks.setText(String.valueOf(coach.getWeeks()));
		frame.addView(weeks, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

		final EditText notes = new EditText(this);
		notes.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
		notes.setHint(R.string.coach_notes_hint);
		notes.setText(coach.getNotes());
		frame.addView(notes, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

		new AlertDialog.Builder(this)
				.setTitle(R.string.coach_edit_goal)
				.setMessage(R.string.coach_goal_message)
				.setView(frame)
				.setPositiveButton(R.string.coach_save, new DialogInterface.OnClickListener() {
					@Override
					public void onClick(DialogInterface dialog, int which) {
						int count = 0;
						try {
							count = Math.max(0, Math.min(7, Integer.parseInt(perWeek.getText().toString().trim())));
						} catch (NumberFormatException ignore) {
						}
						try {
							coach.setWeeks(Integer.parseInt(weeks.getText().toString().trim()));
						} catch (NumberFormatException ignore) {
						}
						coach.setGoal(goal.getText().toString(), count, notes.getText().toString());
						updateGoal();
					}
				})
				.setNegativeButton(android.R.string.cancel, null)
				.show();
	}

	/**
	 * Build the check-in and share it with Claude, or copy it.
	 */
	private void checkIn(final boolean share) {
		if (busy) {
			return;
		}
		busy = true;

		new Thread(new Runnable() {
			@Override
			public void run() {
				String text = null;
				try {
					text = coach.checkIn(CoachActivity.this, gym);
				} catch (Exception ex) {
					Diagnostics.log("coach check-in failed", ex);
				}
				final String result = text;
				runOnUiThread(new Runnable() {
					@Override
					public void run() {
						busy = false;
						if (destroyed) {
							return;
						}
						if (result == null) {
							Toast.makeText(CoachActivity.this, R.string.coach_check_in_failed, Toast.LENGTH_LONG).show();
						} else if (share) {
							share(result);
						} else {
							copy(result);
							Toast.makeText(CoachActivity.this, R.string.coach_copied, Toast.LENGTH_LONG).show();
						}
					}
				});
			}
		}).start();
	}

	private void share(String text) {
		// a copy in case the receiving app drops long texts
		copy(text);

		Intent intent = new Intent(Intent.ACTION_SEND);
		intent.setType("text/plain");
		intent.putExtra(Intent.EXTRA_SUBJECT, getString(R.string.coach_check_in_subject));
		intent.putExtra(Intent.EXTRA_TEXT, text);

		Intent claude = new Intent(intent).setPackage(CLAUDE_PACKAGE);
		try {
			startActivity(claude);
			Diagnostics.log("coach check-in shared to Claude, length " + text.length());
		} catch (ActivityNotFoundException noClaude) {
			Diagnostics.log("coach check-in shared via chooser, length " + text.length());
			startActivity(Intent.createChooser(intent, getString(R.string.coach_check_in)));
		}
		coach.checkedIn();
		updateGoal();
	}

	private void copy(String text) {
		ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
		clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.coach_check_in_subject), text));
	}

	private void paste() {
		ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
		String text = null;
		if (clipboard.hasPrimaryClip() && clipboard.getPrimaryClip().getItemCount() > 0) {
			CharSequence clip = clipboard.getPrimaryClip().getItemAt(0).coerceToText(this);
			text = clip == null ? null : clip.toString();
		}
		importText(text);
	}

	private void importText(String text) {
		final Coach.Plan plan;
		try {
			plan = Coach.parse(text);
		} catch (Coach.PlanException ex) {
			Diagnostics.log("coach plan rejected: " + ex.getMessage());
			new AlertDialog.Builder(this)
					.setTitle(R.string.coach_import_failed)
					.setMessage(ex.getMessage() + "\n\n" + getString(R.string.coach_import_failed_hint))
					.setPositiveButton(android.R.string.ok, null)
					.show();
			return;
		}

		StringBuilder message = new StringBuilder();
		if (plan.summary.length() > 0) {
			message.append(plan.summary).append("\n\n");
		}
		for (Coach.Session session : plan.sessions) {
			message.append("• ");
			if (session.day.length() > 0) {
				message.append(session.day).append(": ");
			}
			message.append(session.program.name.get()).append(" (").append(Ui.describeTotal(this, session.program)).append(")\n");
			if (session.warning != null) {
				message.append("   ⚠ ").append(getString(R.string.coach_import_warning, session.warning)).append("\n");
			}
		}
		if (coach.getPlan().isEmpty() == false) {
			message.append("\n").append(getString(R.string.coach_import_replace));
		}

		new AlertDialog.Builder(this)
				.setTitle(getResources().getQuantityString(R.plurals.coach_import_confirm, plan.sessions.size(), plan.sessions.size()))
				.setMessage(message.toString().trim())
				.setPositiveButton(R.string.coach_import, new DialogInterface.OnClickListener() {
					@Override
					public void onClick(DialogInterface dialog, int which) {
						apply(plan);
					}
				})
				.setNegativeButton(android.R.string.cancel, null)
				.show();
	}

	private void apply(final Coach.Plan plan) {
		new Thread(new Runnable() {
			@Override
			public void run() {
				boolean ok = true;
				try {
					coach.apply(gym, plan);
					int segments = 0;
					for (Coach.Session session : plan.sessions) {
						if (session.program != null) {
							segments += session.program.getSegmentsCount();
						}
					}
					svenmeier.coxswain.analytics.Analytics.get(CoachActivity.this).track("Claude Program Imported", svenmeier.coxswain.analytics.Analytics.props("programs", plan.sessions.size(), "segments", segments));
				} catch (Exception ex) {
					Diagnostics.log("coach plan import failed", ex);
					ok = false;
				}
				final boolean success = ok;
				runOnUiThread(new Runnable() {
					@Override
					public void run() {
						if (destroyed == false) {
							Toast.makeText(CoachActivity.this, success ? R.string.coach_imported : R.string.coach_import_error, Toast.LENGTH_LONG).show();
							loadPlan();
						}
					}
				});
			}
		}).start();
	}

	private void confirmRemove() {
		new AlertDialog.Builder(this)
				.setTitle(R.string.coach_remove_plan)
				.setMessage(R.string.coach_remove_plan_message)
				.setPositiveButton(R.string.coach_remove_plan, new DialogInterface.OnClickListener() {
					@Override
					public void onClick(DialogInterface dialog, int which) {
						coach.clearPlan();
						loadPlan();
					}
				})
				.setNegativeButton(android.R.string.cancel, null)
				.show();
	}

	private void loadPlan() {
		new Thread(new Runnable() {
			@Override
			public void run() {
				Coach.Plan loaded;
				try {
					loaded = coach.loadPlan(gym);
				} catch (Exception ex) {
					Diagnostics.log("coach plan load failed", ex);
					loaded = new Coach.Plan();
				}
				final Coach.Plan plan = loaded;
				runOnUiThread(new Runnable() {
					@Override
					public void run() {
						if (destroyed == false) {
							showPlan(plan);
						}
					}
				});
			}
		}).start();
	}

	private void showPlan(Coach.Plan plan) {
		TextView summary = findViewById(R.id.coach_plan_summary);
		summary.setText(plan.summary);
		summary.setVisibility(plan.summary.length() > 0 && plan.isEmpty() == false ? View.VISIBLE : View.GONE);

		TextView info = findViewById(R.id.coach_plan_info);
		int done = 0;
		for (Coach.Session session : plan.sessions) {
			if (session.rowed > 0) {
				done++;
			}
		}
		if (plan.isEmpty()) {
			info.setVisibility(View.GONE);
		} else {
			info.setVisibility(View.VISIBLE);
			info.setText(getString(R.string.coach_plan_info, done, plan.sessions.size(),
					DateUtils.formatDateTime(this, plan.imported, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH)));
		}

		findViewById(R.id.coach_plan_empty).setVisibility(plan.isEmpty() ? View.VISIBLE : View.GONE);
		findViewById(R.id.coach_remove_plan).setVisibility(plan.isEmpty() ? View.GONE : View.VISIBLE);

		LinearLayout list = findViewById(R.id.coach_sessions);
		list.removeAllViews();
		list.setVisibility(plan.isEmpty() ? View.GONE : View.VISIBLE);
		LayoutInflater inflater = LayoutInflater.from(this);
		for (final Coach.Session session : plan.sessions) {
			list.addView(sessionRow(this, inflater, list, session));
		}
	}

	/**
	 * A row for a session, shared with the Home screen.
	 */
	public static View sessionRow(final Context context, LayoutInflater inflater, LinearLayout parent, final Coach.Session session) {
		View row = inflater.inflate(R.layout.layout_coach_session, parent, false);

		TextView day = row.findViewById(R.id.session_day);
		String label = session.day;
		if (label.length() > 3) {
			label = label.substring(0, 3);
		}
		day.setText(label);
		day.setVisibility(label.isEmpty() ? View.GONE : View.VISIBLE);

		((TextView) row.findViewById(R.id.session_name)).setText(session.program.name.get());
		String info = Ui.describeTotal(context, session.program);
		if (session.date > 0) {
			String when = session.date == Coach.today() ? context.getString(R.string.coach_today)
					: DateUtils.formatDateTime(context, session.date, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_NO_YEAR | DateUtils.FORMAT_ABBREV_MONTH);
			info = when + " · " + info;
		}
		((TextView) row.findViewById(R.id.session_info)).setText(info);
		((SegmentsView) row.findViewById(R.id.session_segments)).setData(new SegmentsData(session.program));

		TextView notes = row.findViewById(R.id.session_notes);
		notes.setText(session.notes);
		notes.setVisibility(session.notes.isEmpty() ? View.GONE : View.VISIBLE);

		TextView status = row.findViewById(R.id.session_status);
		if (session.rowed > 0) {
			status.setText(R.string.coach_session_done);
			status.setTextColor(Ui.color(context, R.attr.cx_good));
		} else {
			status.setText(R.string.coach_session_open);
			status.setTextColor(Ui.color(context, R.attr.cx_accent_text));
		}

		row.setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				context.startActivity(ProgramDetailActivity.createIntent(context, session.program));
			}
		});
		return row;
	}

	public static Intent createIntent(Context context) {
		return new Intent(context, CoachActivity.class);
	}
}
