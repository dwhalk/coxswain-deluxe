package svenmeier.coxswain.motivator;

import android.content.Context;
import android.content.res.Configuration;
import android.speech.tts.TextToSpeech;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowTextToSpeech;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import propoid.util.content.Preference;
import svenmeier.coxswain.R;
import svenmeier.coxswain.motivator.CoachCues.Situation;
import svenmeier.coxswain.motivator.CoachCues.Voice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class CoachCuesTest {

	private final Context context = ApplicationProvider.getApplicationContext();

	@Test
	public void split() {
		// target 2:00 /500 m
		assertEquals(Situation.ON_PACE, CoachCues.split(120, 120));
		assertEquals(Situation.ON_PACE, CoachCues.split(120, 121.5f));
		assertEquals(Situation.SLOW, CoachCues.split(120, 121.6f));
		assertEquals(Situation.ON_PACE, CoachCues.split(120, 117));
		assertEquals(Situation.FAST, CoachCues.split(120, 116.9f));
	}

	@Test
	public void race() {
		assertEquals(Situation.RACE_LEVEL, CoachCues.race(0));
		assertEquals(Situation.RACE_LEVEL, CoachCues.race(5));
		assertEquals(Situation.RACE_LEVEL, CoachCues.race(-5));
		assertEquals(Situation.RACE_AHEAD, CoachCues.race(6));
		assertEquals(Situation.RACE_BEHIND, CoachCues.race(-6));
	}

	@Test
	public void voiceFollowsProfile() {
		Preference<String> sex = Preference.getString(context, R.string.preference_profile_sex);
		Preference<String> voice = Preference.getString(context, R.string.preference_audio_coach_voice);

		voice.set("profile");
		sex.set("male");
		assertEquals(Voice.MALE, CoachCues.voice(context));
		sex.set("female");
		assertEquals(Voice.FEMALE, CoachCues.voice(context));
		sex.set("other");
		assertEquals(Voice.NEUTRAL, CoachCues.voice(context));
		sex.set(null);
		assertEquals(Voice.NEUTRAL, CoachCues.voice(context));

		voice.set("female");
		sex.set("male");
		assertEquals(Voice.FEMALE, CoachCues.voice(context));
	}

	@Test
	public void everyCueBeforeRepeating() {
		CoachCues cues = new CoachCues(context, Voice.MALE);
		String[] all = Voice.MALE.cues(context, Situation.SLOW);

		Set<String> heard = new HashSet<>();
		String previous = null;
		for (int i = 0; i < all.length; i++) {
			String cue = cues.next(Situation.SLOW);
			assertTrue(heard.add(cue));
			previous = cue;
		}
		assertEquals(new HashSet<>(Arrays.asList(all)), heard);

		// the next round does not start with the last cue
		assertNotEquals(previous, cues.next(Situation.SLOW));
	}

	@Test
	public void allLanguages() {
		for (String language : new String[]{"en", "de", "fr"}) {
			Configuration configuration = new Configuration(context.getResources().getConfiguration());
			configuration.setLocale(new Locale(language));
			Context localized = context.createConfigurationContext(configuration);

			for (Voice voice : Voice.values()) {
				for (Situation situation : Situation.values()) {
					String[] cues = voice.cues(localized, situation);
					assertTrue(language + " " + voice + " " + situation, cues.length >= (situation.name().startsWith("STROKE_") ? 10 : 18));
					assertEquals(language + " " + voice + " " + situation + " duplicates", cues.length, new HashSet<>(Arrays.asList(cues)).size());
				}
			}
		}
	}

	@Test
	public void gender() {
		for (Situation situation : Situation.values()) {
			for (String cue : Voice.MALE.cues(context, situation)) {
				assertTrue(cue, !cue.matches(".*\\b(girl|queen|lady|ma'am|sister|she|her)\\b.*"));
			}
			for (String cue : Voice.FEMALE.cues(context, situation)) {
				assertTrue(cue, !cue.matches(".*\\b(boy|big man|guy|sir|brother|king|he|him|my dude)\\b.*"));
			}
			for (String cue : Voice.NEUTRAL.cues(context, situation)) {
				assertTrue(cue, !cue.matches(".*\\b(boy|girl|queen|king|lady|sir|ma'am|brother|sister|he|him|she|her|guy|my dude)\\b.*"));
			}
		}
	}

	@Test
	public void gap() {
		assertEquals("3 seconds slow", CoachCues.gap(context, Situation.SLOW, 3));
		assertEquals("1 second fast", CoachCues.gap(context, Situation.FAST, 1));
		assertEquals("12 meters behind", CoachCues.gap(context, Situation.RACE_BEHIND, 12));
		assertEquals("1 meter ahead", CoachCues.gap(context, Situation.RACE_AHEAD, 1));
		assertNull(CoachCues.gap(context, Situation.ON_PACE, 3));
		assertNull(CoachCues.gap(context, Situation.SLOW, 0));
	}

	@Test
	public void robotVoice() {
		TextToSpeech speech = new TextToSpeech(context, null);
		CoachCues.voiceOf(speech, true);
		CoachCues.voiceOf(speech, false);
		speech.shutdown();
	}
}
