package svenmeier.coxswain.bluetooth;

import android.annotation.TargetApi;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.os.Build;
import android.util.Log;

import androidx.annotation.CallSuper;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.UUID;

import svenmeier.coxswain.Coxswain;

@TargetApi(Build.VERSION_CODES.JELLY_BEAN_MR2)
public class BlueWriter extends BluetoothGattCallback {

	public static final UUID SERVICE_HEART_RATE = uuid(0x180D);
	public static final UUID CHARACTERISTIC_HEART_RATE_MEASUREMENT = uuid(0x2A37);

	public static final UUID SERVICE_DEVICE_INFORMATION = uuid(0x180A);
	public static final UUID CHARACTERISTIC_SOFTWARE_REVISION = uuid(0x2A28);
	public static final UUID CHARACTERISTIC_MANUFACTURER_NAME = uuid(0x2A29);

	public static final UUID SERVICE_FITNESS_MACHINE = uuid(0x1826);
	public static final UUID CHARACTERISTIC_ROWER_DATA = uuid(0x2AD1);
	public static final UUID CHARACTERISTIC_CONTROL_POINT = uuid(0x2AD9);

	public static final UUID SERVICE_BATTERY = uuid(0x180F);
	public static final UUID CHARACTERISTIC_BATTERY_LEVEL = uuid(0x2A19);

	public static final UUID CLIENT_CHARACTERISTIC_DESCRIPTOR = uuid(0x2902);

	/**
	 * Milliseconds to wait for the answer to a request before going on.
	 */
	private static final long REQUEST_TIMEOUT = 3000;

	/**
	 * Milliseconds before a request refused by a busy stack is tried again.
	 */
	private static final long RETRY_DELAY = 300;

	private static final int RETRIES = 5;

	private final Queue<Request> requests = new ArrayDeque<>();

	private Request current = null;

	private int tries;

	private final android.os.Handler requestHandler = new android.os.Handler(android.os.Looper.getMainLooper());

	private final Runnable retryCurrent = new Runnable() {
		@Override
		public void run() {
			issue();
		}
	};

	private final Runnable timeout = new Runnable() {
		@Override
		public void run() {
			synchronized (BlueWriter.this) {
				Log.d(Coxswain.TAG, "bluetooth request timed out");
				done();
			}
		}
	};

	private interface Request {

		/**
		 * @return {@code false} if the stack refused it, e.g. because it is busy
		 */
		boolean request();
	}

	private synchronized void request(Request request) {
		requests.add(request);

		requestNext();
	}

	private synchronized void requestNext() {
		if (current != null) {
			return;
		}

		current = requests.poll();
		tries = 0;
		issue();
	}

	private synchronized void issue() {
		if (current == null) {
			return;
		}

		boolean issued;
		try {
			issued = current.request();
		} catch (RuntimeException ex) {
			Log.d(Coxswain.TAG, "bluetooth request failed " + ex);
			issued = false;
		}

		if (issued) {
			requestHandler.removeCallbacks(timeout);
			requestHandler.postDelayed(timeout, REQUEST_TIMEOUT);
		} else if (++tries < RETRIES) {
			requestHandler.postDelayed(retryCurrent, RETRY_DELAY);
		} else {
			Log.d(Coxswain.TAG, "bluetooth request given up");
			done();
		}
	}

	/**
	 * The current request is answered (or given up), go on with the next.
	 */
	private synchronized void done() {
		requestHandler.removeCallbacks(timeout);
		requestHandler.removeCallbacks(retryCurrent);
		current = null;
		requestNext();
	}

	/**
	 * Forget all requests, e.g. when the connection is lost.
	 */
	public synchronized void clearRequests() {
		requestHandler.removeCallbacks(timeout);
		requestHandler.removeCallbacks(retryCurrent);
		requests.clear();
		current = null;
	}

	/**
	 * Connect over Bluetooth Low Energy: watches and phones also speak classic Bluetooth, which fails for GATT.
	 */
	public static android.bluetooth.BluetoothGatt connect(android.bluetooth.BluetoothDevice device, android.content.Context context, boolean autoConnect, BluetoothGattCallback callback) {
		if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
			return device.connectGatt(context, autoConnect, callback, android.bluetooth.BluetoothDevice.TRANSPORT_LE);
		}
		return device.connectGatt(context, autoConnect, callback);
	}

	public BluetoothGattCharacteristic get(BluetoothGatt gatt, UUID service, UUID characteristic) {
		BluetoothGattService s = gatt.getService(service);
		if (s == null) {
			return null;
		}

		BluetoothGattCharacteristic c = s.getCharacteristic(characteristic);
		return c;
	}

	@CallSuper
	@Override
	public void onDescriptorWrite(BluetoothGatt gatt, BluetoothGattDescriptor descriptor, int status) {
		synchronized (this) {
			if (current != null) {
				done();
			}
		}
	}

	@CallSuper
	@Override
	public void onCharacteristicWrite(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
		synchronized (this) {
			if (current != null) {
				done();
			}
		}
	}

	@CallSuper
	@Override
	public void onCharacteristicRead(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
		synchronized (this) {
			if (current != null) {
				done();
			}
		}
	}

	public void enableNotification(final BluetoothGatt gatt, final BluetoothGattCharacteristic characteristic) {

		request(new Request() {
			@Override
			public boolean request() {
				gatt.setCharacteristicNotification(characteristic, true);

				BluetoothGattDescriptor descriptor = characteristic.getDescriptor(CLIENT_CHARACTERISTIC_DESCRIPTOR);
				if (descriptor == null) {
					// nothing to write, notifications are on with the above
					requestHandler.post(new Runnable() {
						@Override
						public void run() {
							done();
						}
					});
					return true;
				}
				descriptor.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
				if (gatt.writeDescriptor(descriptor) == false) {
					Log.e(Coxswain.TAG, "bluetooth enabled notification refused");
					return false;
				}
				return true;
			}
		});
	}

	public void enableIndication(final BluetoothGatt gatt, final BluetoothGattCharacteristic characteristic) {

		request(new Request() {
			@Override
			public boolean request() {
				gatt.setCharacteristicNotification(characteristic, true);

				BluetoothGattDescriptor descriptor = characteristic.getDescriptor(CLIENT_CHARACTERISTIC_DESCRIPTOR);
				if (descriptor == null) {
					// nothing to write, notifications are on with the above
					requestHandler.post(new Runnable() {
						@Override
						public void run() {
							done();
						}
					});
					return true;
				}
				descriptor.setValue(BluetoothGattDescriptor.ENABLE_INDICATION_VALUE);
				if (gatt.writeDescriptor(descriptor) == false) {
					Log.e(Coxswain.TAG, "bluetooth enabled indication refused");
					return false;
				}
				return true;
			}
		});
	}

	public void write(final BluetoothGatt gatt, final BluetoothGattCharacteristic characteristic, final byte value) {

		request(new Request() {
			@Override
			public boolean request() {
				characteristic.setValue(value, BluetoothGattCharacteristic.FORMAT_UINT8, 0);
				if (gatt.writeCharacteristic(characteristic) == false) {
					Log.e(Coxswain.TAG, "bluetooth write refused");
					return false;
				}
				return true;
			}
		});
	}

	public void read(final BluetoothGatt gatt, final BluetoothGattCharacteristic characteristic) {
		request(new Request() {
			@Override
			public boolean request() {
				if (gatt.readCharacteristic(characteristic) == false) {
					Log.e(Coxswain.TAG, "bluetooth read refused");
					return false;
				}
				return true;
			}
		});
	}

	public static final UUID uuid(int id) {
		return UUID.fromString(String.format("%08X-0000-1000-8000-00805f9b34fb", id));
	}
}