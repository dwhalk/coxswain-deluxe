package svenmeier.coxswain;

import android.content.Context;
import android.speech.tts.TextToSpeech;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowTextToSpeech;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import propoid.util.content.Preference;
import svenmeier.coxswain.gym.Difficulty;
import svenmeier.coxswain.gym.Measurement;
import svenmeier.coxswain.gym.Segment;
import svenmeier.coxswain.gym.Workout;
import svenmeier.coxswain.motivator.CoachCues;
import svenmeier.coxswain.motivator.DefaultMotivator;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * Coaching cues while rowing: what is said, and when.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class CoachingTest {

	private Context context;

	private Gym gym;

	private DefaultMotivator motivator;

	private ShadowTextToSpeech speech;

	@Before
	public void before() {
		context = ApplicationProvider.getApplicationContext();
		Preference.getBoolean(context, R.string.preference_audio_speak_limit).set(false);
		Preference.getBoolean(context, R.string.preference_audio_speak_segment).set(false);
		Preference.getString(context, R.string.preference_profile_sex).set("male");

		gym = Gym.instance(context);
		gym.pace = null;
		motivator = new DefaultMotivator(context);

		speech = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance());
		speech.getOnInitListener().onInit(TextToSpeech.SUCCESS);
	}

	private List<String> row(Segment segment, int seconds, int speed, int distancePerSecond) {
		Gym.Progress progress = gym.new Progress(segment, new Measurement());
		Measurement measurement = new Measurement();

		motivator.onEvent(Event.PROGRAM_START, measurement, progress);
		motivator.onEvent(Event.ACKNOWLEDGED, measurement, progress);

		List<String> spoken = new ArrayList<>();
		String last = speech.getLastSpokenText();
		for (int s = 1; s <= seconds; s++) {
			measurement.setDuration(s);
			measurement.setSpeed(speed);
			measurement.setDistance(s * distancePerSecond);
			motivator.onEvent(Event.ACKNOWLEDGED, measurement, progress);

			String now = speech.getLastSpokenText();
			if (now != null && !now.equals(last)) {
				spoken.add(s + ": " + now);
				last = now;
			}
		}
		return spoken;
	}

	private Segment split(int seconds) {
		Segment segment = new Segment(Difficulty.MEDIUM);
		segment.setDistance(5000);
		segment.setSpeed(Math.round(50000f / seconds));
		return segment;
	}

	private void assertCues(List<String> spoken, CoachCues.Situation situation) {
		List<String> cues = Arrays.asList(CoachCues.Voice.MALE.cues(context, situation));
		for (String said : spoken) {
			String text = said.substring(said.indexOf(": ") + 2);
			String cue = text.contains(". ") && !cues.contains(text) ? text.substring(text.indexOf(". ") + 2) : text;
			assertTrue(said, cues.contains(cue));
		}
	}

	@Test
	public void slow() {
		// target 2:00, rowing 2:12
		List<String> spoken = row(split(120), 120, Math.round(50000f / 132), 4);
		System.out.println("slow " + spoken);

		// first after settling, then every 30 seconds
		assertEquals(4, spoken.size());
		assertTrue(spoken.get(0), spoken.get(0).startsWith("15: 12 seconds slow. "));
		assertTrue(spoken.get(1), spoken.get(1).startsWith("45: "));
		assertCues(spoken, CoachCues.Situation.SLOW);
	}

	@Test
	public void onPace() {
		List<String> spoken = row(split(120), 120, Math.round(50000f / 120), 4);
		System.out.println("on pace " + spoken);

		// on pace is said less often, without a gap
		assertEquals(3, spoken.size());
		assertCues(spoken, CoachCues.Situation.ON_PACE);
	}

	@Test
	public void noTargetNoCues() {
		Segment segment = new Segment(Difficulty.MEDIUM);
		segment.setDistance(5000);
		assertEquals(0, row(segment, 120, 400, 4).size());
	}

	@Test
	public void switchedOff() {
		Preference.getBoolean(context, R.string.preference_audio_coach).set(false);
		assertEquals(0, row(split(120), 120, 300, 3).size());
		Preference.getBoolean(context, R.string.preference_audio_coach).set(true);
	}

	@Test
	public void raceBehind() throws Exception {
		Workout best = new Workout();
		best.distance.set(2000);
		best.duration.set(400);
		gym.pace = best;

		// the best did 5 m/s, now 4 m/s
		Segment segment = new Segment(Difficulty.MEDIUM);
		segment.setDistance(2000);
		List<String> spoken = row(segment, 60, 400, 4);
		System.out.println("race " + spoken);
		gym.pace = null;

		assertTrue(spoken.size() >= 2);
		assertTrue(spoken.get(0), spoken.get(0).startsWith("15: 15 meters behind. "));
		assertCues(spoken, CoachCues.Situation.RACE_BEHIND);
	}

	@Test
	public void freeRow() {
		gym.program = gym.getFreeRow();
		try {
			Segment segment = gym.program.getSegment(0);
			Gym.Progress progress = gym.new Progress(segment, new Measurement());
			Measurement measurement = new Measurement();

			motivator.onEvent(Event.PROGRAM_START, measurement, progress);
			String start = speech.getLastSpokenText();
			assertTrue(start, Arrays.asList(CoachCues.Voice.MALE.cues(context, CoachCues.Situation.FREE_START)).contains(start));

			// 4 m/s for 6 minutes: 1440 m
			List<String> spoken = new ArrayList<>();
			String last = start;
			for (int s = 1; s <= 360; s++) {
				measurement.setDuration(s);
				measurement.setSpeed(400);
				measurement.setDistance(s * 4);
				motivator.onEvent(Event.ACKNOWLEDGED, measurement, progress);

				String now = speech.getLastSpokenText();
				if (now != null && !now.equals(last)) {
					spoken.add(s + ": " + now);
					last = now;
				}
			}
			System.out.println("free " + spoken);

			assertEquals(2, spoken.size());
			assertTrue(spoken.get(0), spoken.get(0).startsWith("125: 500 meters. "));
			assertTrue(spoken.get(1), spoken.get(1).startsWith("250: 1000 meters. "));
			assertCues(spoken, CoachCues.Situation.FREE_500);
		} finally {
			gym.program = null;
		}
	}
}
