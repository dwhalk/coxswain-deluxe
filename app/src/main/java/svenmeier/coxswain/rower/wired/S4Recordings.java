package svenmeier.coxswain.rower.wired;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.Locale;

import propoid.util.content.Preference;
import svenmeier.coxswain.R;

/**
 * Recordings of everything the S4 sends, to compare the app with the monitor's display.
 */
public class S4Recordings {

	private static final String DIR = "s4";

	private static final String SUFFIX = ".trace";

	/**
	 * Keep the newest recordings only.
	 */
	private static final int KEEP = 20;

	public static boolean isEnabled(Context context) {
		return Preference.getBoolean(context, R.string.preference_s4_record).get();
	}

	public static void setEnabled(Context context, boolean enabled) {
		Preference.getBoolean(context, R.string.preference_s4_record).set(enabled);
	}

	public static File dir(Context context) {
		return new File(context.getFilesDir(), DIR);
	}

	/**
	 * A new file for a recording, the oldest ones are removed.
	 */
	public static File newFile(Context context) {
		File dir = dir(context);
		dir.mkdirs();

		File[] files = list(context);
		for (int f = KEEP - 1; f < files.length; f++) {
			files[f].delete();
		}

		String name = "s4-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + SUFFIX;
		return new File(dir, name);
	}

	/**
	 * Recordings, newest first, empty ones left out.
	 */
	public static File[] list(Context context) {
		File[] files = dir(context).listFiles();
		if (files == null) {
			return new File[0];
		}

		ArrayList<File> recordings = new ArrayList<>();
		for (File file : files) {
			if (file.getName().endsWith(SUFFIX) && file.length() > 0) {
				recordings.add(file);
			}
		}
		File[] sorted = recordings.toArray(new File[0]);
		Arrays.sort(sorted, new Comparator<File>() {
			@Override
			public int compare(File one, File two) {
				return two.getName().compareTo(one.getName());
			}
		});
		return sorted;
	}

	public static void deleteAll(Context context) {
		for (File file : list(context)) {
			file.delete();
		}
	}

	/**
	 * Share all recordings.
	 */
	public static void share(Context context) {
		File[] files = list(context);
		if (files.length == 0) {
			Toast.makeText(context, R.string.s4_record_none, Toast.LENGTH_LONG).show();
			return;
		}

		ArrayList<Uri> uris = new ArrayList<>();
		for (File file : files) {
			uris.add(FileProvider.getUriForFile(context, context.getPackageName() + ".files", file));
		}

		Intent send = new Intent(Intent.ACTION_SEND_MULTIPLE);
		send.setType("text/plain");
		send.putExtra(Intent.EXTRA_SUBJECT, "Coxswain Deluxe S4 recordings");
		send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
		send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

		Intent chooser = Intent.createChooser(send, context.getString(R.string.s4_record_share));
		chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
		context.startActivity(chooser);
	}
}
