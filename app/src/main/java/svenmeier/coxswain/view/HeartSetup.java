package svenmeier.coxswain.view;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.location.LocationManager;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import propoid.util.content.Preference;
import svenmeier.coxswain.Heart;
import svenmeier.coxswain.R;
import svenmeier.coxswain.bluetooth.BlueWriter;
import svenmeier.coxswain.bluetooth.BluetoothActivity;
import svenmeier.coxswain.bluetooth.BluetoothHeart;
import svenmeier.coxswain.util.PermissionBlock;

/**
 * Setting up a Bluetooth heart rate monitor, e.g. a watch broadcasting its heart rate, from Home.
 */
public class HeartSetup {

	private final Activity activity;

	private final Runnable changed;

	private BroadcastReceiver waiting;

	public HeartSetup(Activity activity, Runnable changed) {
		this.activity = activity;
		this.changed = changed;
	}

	public static boolean isBluetooth(Context context) {
		return BluetoothHeart.class.getName().equals(sensor(context).get());
	}

	/**
	 * The address of the chosen heart rate monitor, or {@code null} if none is set up.
	 */
	public static String address(Context context) {
		if (!isBluetooth(context)) {
			return null;
		}
		return Preference.getString(context, R.string.preference_bluetooth_heart_device).get();
	}

	/**
	 * The chosen heart rate monitor, or {@code null} if none is set up.
	 */
	public static String device(Context context) {
		if (!isBluetooth(context)) {
			return null;
		}
		String address = Preference.getString(context, R.string.preference_bluetooth_heart_device).get();
		if (address == null) {
			return null;
		}
		String name = Preference.getString(context, R.string.preference_bluetooth_heart_name).get();
		return name == null || name.isEmpty() ? address : name;
	}

	private static Preference<String> sensor(Context context) {
		return Preference.getString(context, R.string.preference_hardware_heart_sensor);
	}

	/**
	 * Tapped on the heart: explain and search, or show the monitor in use.
	 */
	public void show() {
		String device = device(activity);
		if (device == null) {
			new AlertDialog.Builder(activity)
					.setTitle(R.string.heart_setup_title)
					.setMessage(R.string.heart_setup_message)
					.setPositiveButton(R.string.heart_setup_search, (dialog, which) -> search())
					.setNegativeButton(android.R.string.cancel, null)
					.show();
		} else {
			new AlertDialog.Builder(activity)
					.setTitle(R.string.heart_setup_title)
					.setMessage(activity.getString(R.string.heart_ready_message, device))
					.setPositiveButton(R.string.heart_ready_change, (dialog, which) -> search())
					.setNeutralButton(R.string.heart_ready_off, (dialog, which) -> {
						sensor(activity).set(Heart.class.getName());
						changed.run();
					})
					.setNegativeButton(R.string.heart_ready_close, null)
					.show();
		}
	}

	public void destroy() {
		stopWaiting();
	}

	private void search() {
		new PermissionBlock(activity) {
			@Override
			protected void onPermissionsApproved() {
				checkLocation();
			}
		}.acquirePermissions(Manifest.permission.ACCESS_FINE_LOCATION);
	}

	private void checkLocation() {
		if (!locationOn()) {
			Toast.makeText(activity, R.string.bluetooth_heart_no_location, Toast.LENGTH_LONG).show();
			wait(new IntentFilter(LocationManager.MODE_CHANGED_ACTION), new Runnable() {
				@Override
				public void run() {
					if (locationOn()) {
						stopWaiting();
						checkBluetooth();
					}
				}
			});
			activity.startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
			return;
		}
		checkBluetooth();
	}

	/**
	 * Scanning needs location services on M and later.
	 */
	private boolean locationOn() {
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
			return true;
		}
		LocationManager manager = (LocationManager) activity.getSystemService(Context.LOCATION_SERVICE);
		return manager != null && (manager.isProviderEnabled(LocationManager.GPS_PROVIDER) || manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER));
	}

	private void checkBluetooth() {
		BluetoothManager manager = (BluetoothManager) activity.getSystemService(Context.BLUETOOTH_SERVICE);
		BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
		if (adapter == null) {
			Toast.makeText(activity, R.string.bluetooth_heart_no_bluetooth, Toast.LENGTH_LONG).show();
			return;
		}
		if (!adapter.isEnabled()) {
			wait(new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), new Runnable() {
				@Override
				public void run() {
					if (adapter.isEnabled()) {
						pick();
					}
				}
			});
			activity.startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
			return;
		}
		pick();
	}

	private void pick() {
		stopWaiting();

		IntentFilter filter = BluetoothActivity.start(activity, activity.getString(R.string.bluetooth_heart), BlueWriter.SERVICE_HEART_RATE.toString());
		waiting = new BroadcastReceiver() {
			@Override
			public void onReceive(Context context, Intent intent) {
				stopWaiting();

				String address = intent.getStringExtra(BluetoothActivity.DEVICE_ADDRESS);
				if (address != null) {
					chosen(address);
				}
			}
		};
		// the selection comes from within the app only
		waitingLocal = true;
		androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(activity).registerReceiver(waiting, filter);
	}

	private void chosen(String address) {
		String name = null;
		try {
			BluetoothManager manager = (BluetoothManager) activity.getSystemService(Context.BLUETOOTH_SERVICE);
			BluetoothDevice device = manager.getAdapter().getRemoteDevice(address);
			name = device.getName();
		} catch (Exception ignored) {
		}

		sensor(activity).set(BluetoothHeart.class.getName());
		Preference.getString(activity, R.string.preference_bluetooth_heart_device).set(address);
		Preference.getString(activity, R.string.preference_bluetooth_heart_name).set(name);

		Toast.makeText(activity, activity.getString(R.string.heart_ready_toast, name == null ? address : name), Toast.LENGTH_LONG).show();
		changed.run();
	}

	private void wait(IntentFilter filter, final Runnable then) {
		stopWaiting();

		waiting = new BroadcastReceiver() {
			@Override
			public void onReceive(Context context, Intent intent) {
				then.run();
			}
		};
		waitingLocal = false;
		activity.registerReceiver(waiting, filter);
	}

	/**
	 * Is {@link #waiting} registered within the app, or for the system's broadcasts.
	 */
	private boolean waitingLocal;

	private void stopWaiting() {
		if (waiting != null) {
			try {
				if (waitingLocal) {
					androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(activity).unregisterReceiver(waiting);
				} else {
					activity.unregisterReceiver(waiting);
				}
			} catch (IllegalArgumentException alreadyGone) {
			}
			waiting = null;
		}
	}
}
