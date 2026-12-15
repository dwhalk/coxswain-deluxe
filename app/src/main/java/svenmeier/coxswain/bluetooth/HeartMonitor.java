package svenmeier.coxswain.bluetooth;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import svenmeier.coxswain.Coxswain;

/**
 * A quiet connection to a known heart rate monitor, to show the pulse without the rower.
 * <p>
 * Unlike {@link BluetoothHeart} it never asks anything: no toasts, no device selection, no
 * permission or settings prompts. It keeps reconnecting until it is closed.
 */
public class HeartMonitor extends BlueWriter {

	/**
	 * Milliseconds after which a pulse is no longer current.
	 */
	public static final long STALE_MILLIS = 5000;

	private static final long RETRY_MILLIS = 5000;

	public interface Listener {
		/**
		 * The pulse changed, on the main thread.
		 *
		 * @param pulse beats per minute, 0 if there is no current pulse
		 */
		void onPulse(int pulse);
	}

	private final Context context;

	private final String address;

	private final Listener listener;

	private final Handler handler = new Handler(Looper.getMainLooper());

	private BluetoothGatt gatt;

	private volatile boolean closed;

	private volatile int pulse;

	private volatile long pulseAt;

	private final Runnable retry = new Runnable() {
		@Override
		public void run() {
			connect();
		}
	};

	private final Runnable stale = new Runnable() {
		@Override
		public void run() {
			if (pulse > 0 && SystemClock.elapsedRealtime() - pulseAt >= STALE_MILLIS) {
				pulse = 0;
				listener.onPulse(0);
			}
		}
	};

	public HeartMonitor(Context context, String address, Listener listener) {
		this.context = context.getApplicationContext();
		this.address = address;
		this.listener = listener;

		connect();
	}

	public int getPulse() {
		return pulse;
	}

	private synchronized void connect() {
		if (closed) {
			return;
		}

		try {
			BluetoothManager manager = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
			BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
			if (adapter == null || !adapter.isEnabled()) {
				// Bluetooth off: look again later
				handler.postDelayed(retry, RETRY_MILLIS);
				return;
			}

			BluetoothDevice device = adapter.getRemoteDevice(address);
			// autoConnect: connects whenever the monitor is in range, and again after it was lost
			gatt = device.connectGatt(context, true, this);
		} catch (RuntimeException ex) {
			Log.d(Coxswain.TAG, "heart monitor cannot connect " + ex);
			handler.postDelayed(retry, RETRY_MILLIS);
		}
	}

	public synchronized void close() {
		closed = true;

		handler.removeCallbacks(retry);
		handler.removeCallbacks(stale);

		if (gatt != null) {
			try {
				gatt.disconnect();
				gatt.close();
			} catch (RuntimeException ignored) {
			}
			gatt = null;
		}
	}

	@Override
	public synchronized void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
		if (closed || gatt != this.gatt) {
			return;
		}

		if (newState == BluetoothProfile.STATE_CONNECTED) {
			gatt.discoverServices();
		} else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
			report(0);
		}
	}

	@Override
	public synchronized void onServicesDiscovered(BluetoothGatt gatt, int status) {
		if (closed || gatt != this.gatt) {
			return;
		}

		BluetoothGattCharacteristic measurement = get(gatt, SERVICE_HEART_RATE, CHARACTERISTIC_HEART_RATE_MEASUREMENT);
		if (measurement != null) {
			enableNotification(gatt, measurement);
		}
	}

	@Override
	public void onCharacteristicChanged(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic) {
		if (closed || !CHARACTERISTIC_HEART_RATE_MEASUREMENT.equals(characteristic.getUuid())) {
			return;
		}

		report(parse(characteristic));
	}

	/**
	 * The beats per minute in a heart rate measurement.
	 */
	public static int parse(BluetoothGattCharacteristic characteristic) {
		Fields fields = new Fields(characteristic, Fields.UINT8);
		if (fields.isSet(0)) {
			return fields.get(Fields.UINT16);
		} else {
			return fields.get(Fields.UINT8);
		}
	}

	private void report(final int pulse) {
		this.pulseAt = SystemClock.elapsedRealtime();
		this.pulse = pulse;

		handler.post(new Runnable() {
			@Override
			public void run() {
				if (closed) {
					return;
				}
				listener.onPulse(pulse);

				handler.removeCallbacks(stale);
				if (pulse > 0) {
					handler.postDelayed(stale, STALE_MILLIS);
				}
			}
		});
	}
}
