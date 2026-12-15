package svenmeier.coxswain.motivator;

import android.content.Context;
import android.speech.tts.TextToSpeech;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import propoid.util.content.Preference;
import svenmeier.coxswain.R;

/**
 * Voice coaching cues for a target split or a race, in a voice chosen by the user or by the sex in the profile.
 */
public class CoachCues {

	/**
	 * Seconds per 500 m slower than the target before the rower is behind.
	 */
	public static final float SLOW = 1.5f;

	/**
	 * Seconds per 500 m faster than the target before the rower is ahead.
	 */
	public static final float FAST = 3f;

	/**
	 * Meters to the pace boat that still count as level.
	 */
	public static final int LEVEL = 5;

	public enum Situation {
		SLOW(R.string.coach_situation_slow),
		ON_PACE(R.string.coach_situation_on),
		FAST(R.string.coach_situation_fast),
		RACE_BEHIND(R.string.coach_situation_race_behind),
		RACE_LEVEL(R.string.coach_situation_race_level),
		RACE_AHEAD(R.string.coach_situation_race_ahead),
		FREE_START(R.string.coach_situation_free_start),
		FREE_500(R.string.coach_situation_free_500),
		STROKE_START(R.string.coach_situation_stroke_start),
		STROKE_IDEAL(R.string.coach_situation_stroke_ideal),
		STROKE_GREAT(R.string.coach_situation_stroke_great),
		STROKE_GOOD(R.string.coach_situation_stroke_good),
		STROKE_OFF(R.string.coach_situation_stroke_off),
		STROKE_RAISED(R.string.coach_situation_stroke_raised);

		public final int title;

		Situation(int title) {
			this.title = title;
		}
	}

	public enum Voice {
		MALE(R.string.profile_sex_male, new int[]{R.array.coach_male_slow, R.array.coach_male_on, R.array.coach_male_fast,
				R.array.coach_male_race_behind, R.array.coach_male_race_level, R.array.coach_male_race_ahead,
				R.array.coach_male_free_start, R.array.coach_male_free_500,
				R.array.coach_male_stroke_start, R.array.coach_male_stroke_ideal, R.array.coach_male_stroke_great, R.array.coach_male_stroke_good, R.array.coach_male_stroke_off, R.array.coach_male_stroke_raised}),
		FEMALE(R.string.profile_sex_female, new int[]{R.array.coach_female_slow, R.array.coach_female_on, R.array.coach_female_fast,
				R.array.coach_female_race_behind, R.array.coach_female_race_level, R.array.coach_female_race_ahead,
				R.array.coach_female_free_start, R.array.coach_female_free_500,
				R.array.coach_female_stroke_start, R.array.coach_female_stroke_ideal, R.array.coach_female_stroke_great, R.array.coach_female_stroke_good, R.array.coach_female_stroke_off, R.array.coach_female_stroke_raised}),
		NEUTRAL(R.string.coach_voice_neutral, new int[]{R.array.coach_neutral_slow, R.array.coach_neutral_on, R.array.coach_neutral_fast,
				R.array.coach_neutral_race_behind, R.array.coach_neutral_race_level, R.array.coach_neutral_race_ahead,
				R.array.coach_neutral_free_start, R.array.coach_neutral_free_500,
				R.array.coach_neutral_stroke_start, R.array.coach_neutral_stroke_ideal, R.array.coach_neutral_stroke_great, R.array.coach_neutral_stroke_good, R.array.coach_neutral_stroke_off, R.array.coach_neutral_stroke_raised});

		public final int title;

		private final int[] arrays;

		Voice(int title, int[] arrays) {
			this.title = title;
			this.arrays = arrays;
		}

		public String[] cues(Context context, Situation situation) {
			return context.getResources().getStringArray(arrays[situation.ordinal()]);
		}
	}

	private final Context context;

	private final Voice voice;

	private final Random random = new Random();

	private final Map<Situation, List<String>> bags = new EnumMap<>(Situation.class);

	private String last;

	public CoachCues(Context context, Voice voice) {
		this.context = context;
		this.voice = voice;
	}

	public Voice getVoice() {
		return voice;
	}

	/**
	 * The voice set in the settings, or following the sex in the profile.
	 */
	public static Voice voice(Context context) {
		String chosen = Preference.getString(context, R.string.preference_audio_coach_voice).fallback("profile").get();
		if ("male".equals(chosen)) {
			return Voice.MALE;
		} else if ("female".equals(chosen)) {
			return Voice.FEMALE;
		} else if ("neutral".equals(chosen)) {
			return Voice.NEUTRAL;
		}

		String sex = Preference.getString(context, R.string.preference_profile_sex).get();
		if ("male".equals(sex)) {
			return Voice.MALE;
		} else if ("female".equals(sex)) {
			return Voice.FEMALE;
		}
		return Voice.NEUTRAL;
	}

	/**
	 * The next cue: every cue of a situation is used once before any repeats, in random order.
	 */
	public String next(Situation situation) {
		List<String> bag = bags.get(situation);
		if (bag == null || bag.isEmpty()) {
			bag = new ArrayList<>();
			Collections.addAll(bag, voice.cues(context, situation));
			Collections.shuffle(bag, random);
			if (bag.size() > 1 && bag.get(bag.size() - 1).equals(last)) {
				// not the same cue twice in a row across refills
				Collections.swap(bag, 0, bag.size() - 1);
			}
			bags.put(situation, bag);
		}

		last = bag.remove(bag.size() - 1);
		return last;
	}

	/**
	 * Situation against a target split, both in seconds per 500 m.
	 */
	public static Situation split(float target, float split) {
		if (split > target + SLOW) {
			return Situation.SLOW;
		} else if (split < target - FAST) {
			return Situation.FAST;
		}
		return Situation.ON_PACE;
	}

	/**
	 * Situation in a race, from the meters ahead of the pace boat.
	 */
	public static Situation race(int delta) {
		if (delta > LEVEL) {
			return Situation.RACE_AHEAD;
		} else if (delta < -LEVEL) {
			return Situation.RACE_BEHIND;
		}
		return Situation.RACE_LEVEL;
	}

	/**
	 * How far off, spoken before a cue, e.g. "3 seconds slow", or {@code null}.
	 *
	 * @param amount seconds per 500 m for a split, meters for a race
	 */
	public static String gap(Context context, Situation situation, int amount) {
		if (amount <= 0) {
			return null;
		}

		int plural;
		switch (situation) {
			case SLOW:
				plural = R.plurals.coach_gap_slow;
				break;
			case FAST:
				plural = R.plurals.coach_gap_fast;
				break;
			case RACE_BEHIND:
				plural = R.plurals.coach_gap_behind;
				break;
			case RACE_AHEAD:
				plural = R.plurals.coach_gap_ahead;
				break;
			default:
				return null;
		}
		return context.getResources().getQuantityString(plural, amount, amount);
	}

	/**
	 * Every how many meters a free row is cheered on.
	 */
	public static final int FREE_EVERY = 500;

	/**
	 * The meters rowed, spoken before a free row cue, e.g. "1000 meters".
	 */
	public static String meters(Context context, int meters) {
		return context.getResources().getQuantityString(R.plurals.coach_free_meters, meters, meters);
	}

	/**
	 * The next mark after the given meters, at which a free row is cheered on.
	 */
	public static int nextMark(int meters) {
		return (Math.max(meters, 0) / FREE_EVERY + 1) * FREE_EVERY;
	}

	/**
	 * The situation after a block of the stroke coach, by its score.
	 */
	public static Situation block(int score) {
		if (score >= 85) {
			return Situation.STROKE_GREAT;
		} else if (score >= 60) {
			return Situation.STROKE_GOOD;
		}
		return Situation.STROKE_OFF;
	}

	public static boolean robot(Context context) {
		return Preference.getBoolean(context, R.string.preference_audio_coach_robot).fallback(true).get();
	}

	/**
	 * Set the voice for the next utterances: robotic, i.e. lower and a little slower, or normal.
	 */
	public static void voiceOf(TextToSpeech speech, boolean robot) {
		speech.setPitch(robot ? 0.55f : 1.0f);
		speech.setSpeechRate(robot ? 0.92f : 1.0f);
	}
}
