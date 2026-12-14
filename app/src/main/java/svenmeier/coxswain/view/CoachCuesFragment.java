package svenmeier.coxswain.view;

import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.SwitchCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;

import java.util.Locale;

import propoid.util.content.Preference;
import svenmeier.coxswain.R;
import svenmeier.coxswain.motivator.CoachCues;

/**
 * Listen to every coaching cue, for every voice.
 */
public class CoachCuesFragment extends Fragment implements TextToSpeech.OnInitListener {

	private TextToSpeech speech;

	private boolean ready;

	private CoachCues.Voice voice;

	private LinearLayout sections;

	@Override
	public void onCreate(@Nullable Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);

		voice = CoachCues.voice(getActivity());
		speech = new TextToSpeech(getActivity().getApplicationContext(), this);
	}

	@Override
	public void onInit(int status) {
		if (status == TextToSpeech.SUCCESS && speech != null) {
			speech.setLanguage(Locale.getDefault());
			ready = true;
		}
	}

	@Override
	public void onDestroy() {
		if (speech != null) {
			speech.shutdown();
			speech = null;
		}
		super.onDestroy();
	}

	@Nullable
	@Override
	public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
		ScrollView scroll = new ScrollView(getActivity());
		scroll.setBackgroundColor(Ui.color(getActivity(), R.attr.cx_bg));

		LinearLayout content = new LinearLayout(getActivity());
		content.setOrientation(LinearLayout.VERTICAL);
		int padding = Ui.dp(getActivity(), 16);
		content.setPadding(padding, padding, padding, padding * 2);
		scroll.addView(content);

		TextView title = new TextView(getActivity());
		title.setText(R.string.preference_audio_coach_preview_title);
		title.setTextAppearance(getActivity(), R.style.Cx_Title);
		title.setPadding(Ui.dp(getActivity(), 4), 0, 0, Ui.dp(getActivity(), 4));
		content.addView(title);

		TextView hint = new TextView(getActivity());
		hint.setText(R.string.coach_preview_hint);
		hint.setTextColor(Ui.color(getActivity(), R.attr.cx_muted));
		hint.setPadding(Ui.dp(getActivity(), 4), 0, 0, Ui.dp(getActivity(), 12));
		content.addView(hint);

		// voice
		MaterialButtonToggleGroup voices = new MaterialButtonToggleGroup(getActivity());
		voices.setSingleSelection(true);
		voices.setSelectionRequired(true);
		for (final CoachCues.Voice each : CoachCues.Voice.values()) {
			MaterialButton button = new MaterialButton(getActivity(), null, R.attr.materialButtonOutlinedStyle);
			button.setId(View.generateViewId());
			button.setText(each.title);
			button.setTag(each);
			voices.addView(button, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
			if (each == voice) {
				voices.check(button.getId());
			}
		}
		voices.addOnButtonCheckedListener(new MaterialButtonToggleGroup.OnButtonCheckedListener() {
			@Override
			public void onButtonChecked(MaterialButtonToggleGroup group, int checkedId, boolean isChecked) {
				if (isChecked) {
					voice = (CoachCues.Voice) group.findViewById(checkedId).getTag();
					fill();
				}
			}
		});
		content.addView(voices);

		// robot
		LinearLayout settings = card(content, null);
		final Preference<Boolean> robot = Preference.getBoolean(getActivity(), R.string.preference_audio_coach_robot).fallback(true);
		View robotRow = row(settings, getString(R.string.preference_audio_coach_robot_title), getString(R.string.preference_audio_coach_robot_summary), null);
		robotRow.findViewById(R.id.row_chevron).setVisibility(View.GONE);
		final SwitchCompat robotSwitch = robotRow.findViewById(R.id.row_switch);
		robotSwitch.setVisibility(View.VISIBLE);
		robotSwitch.setChecked(robot.get());
		robotRow.setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				robot.set(!robot.get());
				robotSwitch.setChecked(robot.get());
			}
		});

		sections = new LinearLayout(getActivity());
		sections.setOrientation(LinearLayout.VERTICAL);
		content.addView(sections);

		fill();

		return scroll;
	}

	private void fill() {
		sections.removeAllViews();

		for (final CoachCues.Situation situation : CoachCues.Situation.values()) {
			LinearLayout card = card(sections, getString(situation.title));

			for (final String cue : voice.cues(getActivity(), situation)) {
				row(card, cue, null, cue);
			}
		}

		LinearLayout gaps = card(sections, getString(R.string.coach_preview_gaps));
		int[][] examples = {{CoachCues.Situation.SLOW.ordinal(), 3}, {CoachCues.Situation.FAST.ordinal(), 4},
				{CoachCues.Situation.RACE_BEHIND.ordinal(), 12}, {CoachCues.Situation.RACE_AHEAD.ordinal(), 1}};
		for (int[] example : examples) {
			String gap = CoachCues.gap(getActivity(), CoachCues.Situation.values()[example[0]], example[1]);
			row(gaps, gap, null, gap);
		}
	}

	private LinearLayout card(LinearLayout parent, String title) {
		if (title != null) {
			TextView titleView = new TextView(getActivity());
			titleView.setText(title);
			titleView.setTextAppearance(getActivity(), R.style.Cx_Overline);
			titleView.setPadding(Ui.dp(getActivity(), 4), Ui.dp(getActivity(), 22), 0, Ui.dp(getActivity(), 8));
			parent.addView(titleView);
		}

		LinearLayout card = new LinearLayout(getActivity());
		card.setOrientation(LinearLayout.VERTICAL);
		card.setBackgroundResource(R.drawable.bg_card);
		card.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
		card.setDividerDrawable(getResources().getDrawable(R.drawable.divider, getActivity().getTheme()));
		LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		if (title == null) {
			params.topMargin = Ui.dp(getActivity(), 12);
		}
		parent.addView(card, params);
		return card;
	}

	private View row(LinearLayout card, String label, String subtitle, final String say) {
		View row = LayoutInflater.from(getActivity()).inflate(R.layout.layout_profile_row, card, false);
		((TextView) row.findViewById(R.id.row_label)).setText(label);
		if (subtitle != null) {
			TextView subtitleView = row.findViewById(R.id.row_subtitle);
			subtitleView.setText(subtitle);
			subtitleView.setVisibility(View.VISIBLE);
		}
		TextView value = row.findViewById(R.id.row_value);
		if (say == null) {
			value.setVisibility(View.GONE);
		} else {
			value.setText("▶");
			value.setTextColor(Ui.color(getActivity(), R.attr.cx_accent_text));
			row.findViewById(R.id.row_chevron).setVisibility(View.GONE);
			row.setOnClickListener(new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					say(say);
				}
			});
		}
		card.addView(row);
		return row;
	}

	private void say(String text) {
		if (speech == null || !ready) {
			Toast.makeText(getActivity(), R.string.coach_preview_no_voice, Toast.LENGTH_SHORT).show();
			return;
		}
		CoachCues.voiceOf(speech, CoachCues.robot(getActivity()));
		speech.speak(text, TextToSpeech.QUEUE_FLUSH, null, "preview");
	}
}
