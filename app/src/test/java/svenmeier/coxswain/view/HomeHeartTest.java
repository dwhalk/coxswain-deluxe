package svenmeier.coxswain.view;

import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import svenmeier.coxswain.Gym;
import svenmeier.coxswain.MainActivity;
import svenmeier.coxswain.R;
import svenmeier.coxswain.gym.Measurement;

import static org.junit.Assert.assertEquals;

/**
 * The heart on Home shows the pulse from whatever is connected, rowing or not.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class HomeHeartTest {

	@Test
	public void pulseFromConnection() {
		Gym gym = Gym.instance(org.robolectric.RuntimeEnvironment.getApplication());
		MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
		ShadowLooper.idleMainLooper();
		TextView heart = activity.findViewById(R.id.home_heart);
		assertEquals("", heart.getText().toString());

		// connected, no program selected, no Bluetooth monitor set up: e.g. the rower's own heart rate input
		gym.setConnection("WaterRower S4", false);
		Measurement measurement = new Measurement();
		measurement.setPulse(88);
		gym.onMeasured(measurement);
		ShadowLooper.idleMainLooper();
		assertEquals("88", heart.getText().toString());

		measurement.setPulse(91);
		gym.onMeasured(measurement);
		ShadowLooper.idleMainLooper();
		assertEquals("91", heart.getText().toString());

		// disconnected: no pulse
		gym.setConnection(null, false);
		ShadowLooper.idleMainLooper();
		assertEquals("", heart.getText().toString());
	}
}
