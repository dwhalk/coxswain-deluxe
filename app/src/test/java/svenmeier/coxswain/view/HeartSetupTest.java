package svenmeier.coxswain.view;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import propoid.util.content.Preference;
import svenmeier.coxswain.Heart;
import svenmeier.coxswain.R;
import svenmeier.coxswain.bluetooth.BluetoothHeart;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class HeartSetupTest {

	@Test
	public void device() {
		Context context = RuntimeEnvironment.getApplication();
		assertFalse(HeartSetup.isBluetooth(context));
		assertNull(HeartSetup.device(context));

		Preference.getString(context, R.string.preference_hardware_heart_sensor).set(BluetoothHeart.class.getName());
		assertTrue(HeartSetup.isBluetooth(context));
		// Bluetooth, but no monitor chosen yet
		assertNull(HeartSetup.device(context));

		Preference.getString(context, R.string.preference_bluetooth_heart_device).set("AA:BB:CC:DD:EE:FF");
		assertEquals("AA:BB:CC:DD:EE:FF", HeartSetup.device(context));

		Preference.getString(context, R.string.preference_bluetooth_heart_name).set("Galaxy Watch");
		assertEquals("Galaxy Watch", HeartSetup.device(context));

		// turned off
		Preference.getString(context, R.string.preference_hardware_heart_sensor).set(Heart.class.getName());
		assertNull(HeartSetup.device(context));
	}
}
