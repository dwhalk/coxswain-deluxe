package svenmeier.coxswain.view;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.button.MaterialButton;

import svenmeier.coxswain.R;
import svenmeier.coxswain.gym.Measurement;
import svenmeier.coxswain.rower.wired.S4Probe;
import svenmeier.coxswain.rower.wired.S4Recordings;

/**
 * Comparison of the app's values with the raw S4 values while recording, on top of the workout.
 */
public class S4Panel {

	private static final long REFRESH = 500;

	private final Activity activity;

	private LinearLayout panel;

	private TextView text;

	private boolean collapsed;

	private final Runnable refresh = new Runnable() {
		@Override
		public void run() {
			update();

			panel.postDelayed(this, REFRESH);
		}
	};

	private S4Panel(Activity activity) {
		this.activity = activity;
	}

	/**
	 * Add the panel to the activity when recording is switched on.
	 */
	public static void attach(Activity activity) {
		if (S4Recordings.isEnabled(activity)) {
			new S4Panel(activity).create();
		}
	}

	private void create() {
		panel = new LinearLayout(activity);
		panel.setOrientation(LinearLayout.VERTICAL);
		int padding = Ui.dp(activity, 10);
		panel.setPadding(padding, padding, padding, Ui.dp(activity, 4));

		GradientDrawable background = new GradientDrawable();
		background.setColor(Ui.color(activity, R.attr.cx_card) | 0xFF000000);
		background.setStroke(Ui.dp(activity, 1), Ui.color(activity, R.attr.cx_accent));
		background.setCornerRadius(Ui.dp(activity, 14));
		panel.setBackground(background);

		text = new TextView(activity);
		text.setTypeface(Typeface.MONOSPACE);
		text.setTextSize(10.5f);
		text.setTextColor(Ui.color(activity, R.attr.cx_text));
		text.setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				collapsed = !collapsed;
				update();
			}
		});
		panel.addView(text);

		LinearLayout buttons = new LinearLayout(activity);
		buttons.setGravity(Gravity.END);

		MaterialButton note = new MaterialButton(activity, null, R.attr.borderlessButtonStyle);
		note.setText(R.string.s4_note);
		note.setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				note();
			}
		});
		buttons.addView(note);
		panel.addView(buttons);

		FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
		int margin = Ui.dp(activity, 8);
		params.setMargins(margin, margin, margin, margin);

		ViewGroup content = activity.findViewById(android.R.id.content);
		content.addView(panel, params);

		// the workout draws under the hidden system bars: keep the panel clear of them
		final int base = margin;
		panel.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
			@Override
			public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
				FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) v.getLayoutParams();
				p.setMargins(base + insets.getStableInsetLeft(), base, base + insets.getStableInsetRight(), base + insets.getStableInsetBottom());
				v.setLayoutParams(p);
				return insets;
			}
		});
		panel.requestApplyInsets();

		panel.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
			@Override
			public void onViewAttachedToWindow(View v) {
				panel.removeCallbacks(refresh);
				panel.post(refresh);
			}

			@Override
			public void onViewDetachedFromWindow(View v) {
				panel.removeCallbacks(refresh);
			}
		});
	}

	private void update() {
		S4Probe probe = S4Probe.get();

		String description;
		if (probe == null) {
			description = activity.getString(R.string.s4_panel_waiting);
		} else if (collapsed) {
			description = "REC " + probe.getName() + " · " + activity.getString(R.string.s4_panel_expand);
		} else {
			description = probe.describe();
		}
		text.setText(description);
	}

	private static final int[] NOTE_FIELDS = {
			R.string.s4_note_meters, R.string.s4_note_time, R.string.s4_note_rate,
			R.string.s4_note_split, R.string.s4_note_watts, R.string.s4_note_kcal, R.string.s4_note_other
	};

	private static final String[] NOTE_KEYS = {"meters", "time", "rate", "split", "watts", "kcal", "other"};

	private void note() {
		final S4Probe probe = S4Probe.get();
		if (probe == null) {
			Toast.makeText(activity, R.string.s4_panel_waiting, Toast.LENGTH_LONG).show();
			return;
		}

		// the app's values as the display is read, not when typed in
		final Measurement app = probe.app();

		LinearLayout form = new LinearLayout(activity);
		form.setOrientation(LinearLayout.VERTICAL);
		int padding = Ui.dp(activity, 20);
		form.setPadding(padding, Ui.dp(activity, 4), padding, 0);

		final EditText[] inputs = new EditText[NOTE_FIELDS.length];
		for (int f = 0; f < NOTE_FIELDS.length; f++) {
			EditText input = new EditText(activity);
			input.setHint(NOTE_FIELDS[f]);
			input.setSingleLine();
			input.setInputType(f < NOTE_FIELDS.length - 1 ? InputType.TYPE_CLASS_PHONE : InputType.TYPE_CLASS_TEXT);
			form.addView(input);
			inputs[f] = input;
		}

		ScrollView scroll = new ScrollView(activity);
		scroll.addView(form);

		new AlertDialog.Builder(activity)
				.setTitle(R.string.s4_note_title)
				.setMessage(R.string.s4_note_message)
				.setView(scroll)
				.setNegativeButton(android.R.string.cancel, null)
				.setPositiveButton(R.string.s4_note_save, (dialog, which) -> {
					StringBuilder display = new StringBuilder();
					for (int f = 0; f < inputs.length; f++) {
						String value = inputs[f].getText().toString().trim().replace(' ', '_');
						if (!value.isEmpty()) {
							display.append(NOTE_KEYS[f]).append('=').append(value).append(' ');
						}
					}
					probe.note(display.toString().trim(), app);
					Toast.makeText(activity, R.string.s4_noted, Toast.LENGTH_SHORT).show();
				})
				.show();
	}
}
