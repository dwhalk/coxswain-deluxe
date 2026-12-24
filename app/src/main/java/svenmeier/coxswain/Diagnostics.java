/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package svenmeier.coxswain;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.io.RandomAccessFile;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * A small log of what the app does, to troubleshoot problems on a phone without a computer.
 * <p>
 * Written to {@code diagnostics.log} in the app's private files, added to every crash report
 * and shareable from Home's menu and Profile.
 */
public class Diagnostics {

	private static final String FILE = "diagnostics.log";

	private static final long MAX_SIZE = 256 * 1024;

	private static File file;

	public static synchronized void init(Context context) {
		file = new File(context.getFilesDir(), FILE);

		if (file.length() > MAX_SIZE) {
			// keep the newer half
			String tail = tail(MAX_SIZE / 2);
			file.delete();
			append(tail);
		}

		String version = "?";
		try {
			version = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
		} catch (Exception ignored) {
		}
		log("==== start " + context.getPackageName() + " " + version
				+ ", Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")"
				+ ", " + Build.MANUFACTURER + " " + Build.MODEL);
	}

	public static void log(String message) {
		try {
			Log.i(Coxswain.TAG, message);
		} catch (RuntimeException notOnAndroid) {
			// unit tests
		}

		String line = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date())
				+ " [" + Thread.currentThread().getName() + "] " + message + "\n";
		append(line);
	}

	public static void log(String message, Throwable throwable) {
		StringWriter text = new StringWriter();
		throwable.printStackTrace(new PrintWriter(text));
		log(message + "\n" + text);
	}

	private static synchronized void append(String text) {
		if (file == null) {
			return;
		}
		try {
			FileWriter writer = new FileWriter(file, true);
			writer.write(text);
			writer.close();
		} catch (Exception ignored) {
		}
	}

	/**
	 * The last part of the log.
	 */
	public static synchronized String tail(long bytes) {
		if (file == null || file.exists() == false) {
			return "";
		}
		try {
			RandomAccessFile in = new RandomAccessFile(file, "r");
			long start = Math.max(0, in.length() - bytes);
			byte[] buffer = new byte[(int) (in.length() - start)];
			in.seek(start);
			in.readFully(buffer);
			in.close();
			return new String(buffer, "UTF-8");
		} catch (Exception ex) {
			return "(log not readable: " + ex + ")";
		}
	}

	/**
	 * Share the log as text.
	 */
	public static void share(Context context) {
		log("sharing diagnostics");

		Intent send = new Intent(Intent.ACTION_SEND);
		send.setType("text/plain");
		send.putExtra(Intent.EXTRA_SUBJECT, "Coxswain Deluxe diagnostics");
		send.putExtra(Intent.EXTRA_TEXT, tail(100 * 1024));
		Intent chooser = Intent.createChooser(send, "Share diagnostics");
		chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
		context.startActivity(chooser);
	}
}
