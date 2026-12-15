package svenmeier.coxswain.bluetooth;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothGattCharacteristic;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class HeartMonitorTest {

	private BluetoothGattCharacteristic measurement(int... bytes) {
		BluetoothGattCharacteristic characteristic = new BluetoothGattCharacteristic(BlueWriter.CHARACTERISTIC_HEART_RATE_MEASUREMENT,
				BluetoothGattCharacteristic.PROPERTY_NOTIFY, 0);
		byte[] value = new byte[bytes.length];
		for (int b = 0; b < bytes.length; b++) {
			value[b] = (byte) bytes[b];
		}
		characteristic.setValue(value);
		return characteristic;
	}

	@Test
	public void parse() {
		// 8 bit value
		assertEquals(72, HeartMonitor.parse(measurement(0x00, 72)));
		// 16 bit value
		assertEquals(300, HeartMonitor.parse(measurement(0x01, 0x2C, 0x01)));
	}

	@Test
	public void pulseAndStale() {
		shadowOf(BluetoothAdapter.getDefaultAdapter()).setEnabled(true);

		final List<Integer> pulses = new ArrayList<>();
		HeartMonitor monitor = new HeartMonitor(RuntimeEnvironment.getApplication(), "AA:BB:CC:DD:EE:FF", new HeartMonitor.Listener() {
			@Override
			public void onPulse(int pulse) {
				pulses.add(pulse);
			}
		});

		monitor.onCharacteristicChanged(null, measurement(0x00, 72));
		monitor.onCharacteristicChanged(null, measurement(0x00, 75));
		ShadowLooper.idleMainLooper();
		assertEquals(Arrays.asList(72, 75), pulses);
		assertEquals(75, monitor.getPulse());

		// no news for a while: no current pulse
		ShadowLooper.idleMainLooper(HeartMonitor.STALE_MILLIS + 100, TimeUnit.MILLISECONDS);
		assertEquals(Arrays.asList(72, 75, 0), pulses);

		// closed: nothing more
		monitor.close();
		monitor.onCharacteristicChanged(null, measurement(0x00, 80));
		ShadowLooper.idleMainLooper();
		assertEquals(Arrays.asList(72, 75, 0), pulses);
	}
}
