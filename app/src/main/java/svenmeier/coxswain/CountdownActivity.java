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
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.Locale;

import propoid.db.Reference;
import propoid.util.content.Preference;
import svenmeier.coxswain.gym.Program;
import svenmeier.coxswain.gym.Workout;

/**
 * A 5 second countdown before a program starts, optionally with beeps or voice.
 */
public class CountdownActivity extends AbstractActivity {

	private static final String EXTRA_RACE = "race";

	private static final int SECONDS = 5;

	public static final String SOUND_SILENT = "silent";
	public static final String SOUND_BEEP = "beep";
	public static final String SOUND_VOICE = "voice";

	private Gym gym;

	private Program program;

	private Workout race;

	private Preference<String> sound;

	private Handler handler = new Handler();

	private long startedAt;

	private int lastSecond;

	private boolean finished;

	private TextView numberView;

	private ProgressBar ringView;

	private Button soundButton;

	private ToneGenerator tone;

	private TextToSpeech tts;

	private boolean ttsReady;

	private Runnable tick = new Runnable() {
		@Override
		public void run() {
			update();
		}
	};

	@Override
	protected void onCreate(Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);

		gym = Gym.instance(this);

		Reference<Program> programReference = Reference.from(getIntent());
		program = programReference == null ? null : gym.getProgram(programReference);
		if (program == null) {
			finish();
			return;
		}
		String raceString = getIntent().getStringExtra(EXTRA_RACE);
		if (raceString != null) {
			Reference<Workout> raceReference = Reference.from(raceString);
			if (raceReference != null) {
				race = gym.get(raceReference);
			}
		}

		getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

		setContentView(R.layout.layout_countdown);

		sound = Preference.getString(this, R.string.preference_countdown_sound).fallback(SOUND_BEEP);

		((TextView) findViewById(R.id.countdown_overline)).setText(race == null ? R.string.countdown_get_ready : R.string.countdown_race);
		((TextView) findViewById(R.id.countdown_name)).setText(program.name.get());
		numberView = findViewById(R.id.countdown_number);
		ringView = findViewById(R.id.countdown_ring);
		soundButton = findViewById(R.id.countdown_sound);
		soundButton.setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				String current = sound.get();
				if (SOUND_SILENT.equals(current)) {
					sound.set(SOUND_BEEP);
				} else if (SOUND_BEEP.equals(current)) {
					sound.set(SOUND_VOICE);
				} else {
					sound.set(SOUND_SILENT);
				}
				updateSound();
			}
		});
		updateSound();

		findViewById(R.id.countdown_cancel).setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				finish();
			}
		});
		findViewById(R.id.countdown_restart).setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				restart();
			}
		});
		findViewById(R.id.countdown_skip).setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				go();
			}
		});

		restart();
	}

	private void updateSound() {
		String current = sound.get();
		if (SOUND_SILENT.equals(current)) {
			soundButton.setText(R.string.countdown_sound_silent);
		} else if (SOUND_VOICE.equals(current)) {
			soundButton.setText(R.string.countdown_sound_voice);
			initTts();
		} else {
			soundButton.setText(R.string.countdown_sound_beep);
		}
	}

	private void initTts() {
		if (tts == null) {
			tts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
				@Override
				public void onInit(int status) {
					if (status == TextToSpeech.SUCCESS && tts != null) {
						tts.setLanguage(Locale.getDefault());
						ttsReady = true;
					}
				}
			});
		}
	}

	private void restart() {
		handler.removeCallbacks(tick);
		startedAt = SystemClock.elapsedRealtime();
		lastSecond = SECONDS + 1;
		update();
	}

	private void update() {
		if (finished) {
			return;
		}

		long elapsed = SystemClock.elapsedRealtime() - startedAt;
		int remaining = SECONDS - (int) (elapsed / 1000);

		ringView.setProgress((int) Math.min(1000, 1000 - elapsed * 1000 / (SECONDS * 1000)));

		if (remaining != lastSecond) {
			lastSecond = remaining;
			if (remaining > 0) {
				numberView.setText(String.valueOf(remaining));
				signal(String.valueOf(remaining), false);
			} else {
				numberView.setText(R.string.countdown_row);
				signal(getString(R.string.countdown_row), true);
			}
		}

		if (elapsed >= SECONDS * 1000 + 600) {
			go();
		} else {
			handler.postDelayed(tick, 50);
		}
	}

	private void signal(String text, boolean last) {
		String current = sound.get();
		if (SOUND_BEEP.equals(current)) {
			try {
				if (tone == null) {
					tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 90);
				}
				tone.startTone(last ? ToneGenerator.TONE_DTMF_D : ToneGenerator.TONE_PROP_BEEP, last ? 500 : 150);
			} catch (RuntimeException noTone) {
			}
		} else if (SOUND_VOICE.equals(current) && ttsReady) {
			tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "countdown");
		}
	}

	private void go() {
		if (finished) {
			return;
		}
		finished = true;
		handler.removeCallbacks(tick);

		if (race != null) {
			gym.race(program, race);
		} else {
			gym.select(program);
		}

		WorkoutActivity.start(this);
		finish();
	}

	@Override
	protected void onDestroy() {
		handler.removeCallbacks(tick);

		if (tone != null) {
			tone.release();
			tone = null;
		}
		if (tts != null) {
			// let the last word be spoken
			final TextToSpeech last = tts;
			tts = null;
			handler.postDelayed(new Runnable() {
				@Override
				public void run() {
					last.shutdown();
				}
			}, 1500);
		}

		super.onDestroy();
	}

	public static Intent createIntent(Context context, Program program, Workout race) {
		Intent intent = new Intent(context, CountdownActivity.class);
		intent.setData(new Reference<>(program).toUri());
		if (race != null) {
			intent.putExtra(EXTRA_RACE, new Reference<>(race).toString());
		}
		return intent;
	}
}
