package svenmeier.coxswain;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.PrintWriter;
import java.io.StringWriter;

/**
 * Shows why the app stopped, instead of it just disappearing.
 * <p>
 * Runs in its own process (see the manifest) and uses only plain Android classes,
 * so it still works when the app itself fails while starting.
 */
public class CrashActivity extends Activity {

	private static final String EXTRA_REPORT = "report";

	/**
	 * Catch every uncaught exception of this process and show it in {@link CrashActivity}.
	 */
	public static void install(final Context context) {
		final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();

		Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
			@Override
			public void uncaughtException(Thread thread, Throwable throwable) {
				try {
					Diagnostics.log("CRASH in thread " + thread.getName(), throwable);
				} catch (Throwable ignored) {
				}
				try {
					Intent intent = new Intent(context, CrashActivity.class);
					intent.putExtra(EXTRA_REPORT, report(context, thread, throwable));
					intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
					context.startActivity(intent);
				} catch (Throwable ignored) {
					if (previous != null) {
						previous.uncaughtException(thread, throwable);
					}
				}

				Process.killProcess(Process.myPid());
				System.exit(10);
			}
		});
	}

	private static String report(Context context, Thread thread, Throwable throwable) {
		StringWriter text = new StringWriter();
		PrintWriter writer = new PrintWriter(text);

		String version = "?";
		try {
			version = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
		} catch (Exception ignored) {
		}

		writer.println("Coxswain Deluxe " + version);
		writer.println("Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
		writer.println("Device " + Build.MANUFACTURER + " " + Build.MODEL);
		writer.println("Thread " + thread.getName());
		writer.println();
		throwable.printStackTrace(writer);
		writer.println();
		writer.println("---- recent diagnostics ----");
		writer.println(Diagnostics.tail(16 * 1024));
		writer.flush();

		return text.toString();
	}

	/**
	 * Is the current process the one {@link CrashActivity} runs in?
	 */
	public static boolean isCrashProcess() {
		String name = null;
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
			name = android.app.Application.getProcessName();
		} else {
			try {
				java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.FileReader("/proc/self/cmdline"));
				name = reader.readLine();
				reader.close();
			} catch (Exception ignored) {
			}
		}
		return name != null && name.trim().endsWith(":crash");
	}

	@Override
	protected void onCreate(Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);

		final String report = getIntent().getStringExtra(EXTRA_REPORT) == null ? "" : getIntent().getStringExtra(EXTRA_REPORT);

		int padding = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 16, getResources().getDisplayMetrics());

		LinearLayout layout = new LinearLayout(this);
		layout.setOrientation(LinearLayout.VERTICAL);
		layout.setPadding(padding, padding, padding, padding);

		TextView title = new TextView(this);
		title.setText("Coxswain Deluxe stopped. Please share or copy this report:");
		title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
		layout.addView(title);

		LinearLayout buttons = new LinearLayout(this);
		buttons.setOrientation(LinearLayout.HORIZONTAL);

		Button share = new Button(this);
		share.setText("Share");
		share.setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				Intent send = new Intent(Intent.ACTION_SEND);
				send.setType("text/plain");
				send.putExtra(Intent.EXTRA_SUBJECT, "Coxswain Deluxe crash");
				send.putExtra(Intent.EXTRA_TEXT, report);
				startActivity(Intent.createChooser(send, "Share report"));
			}
		});
		buttons.addView(share);

		Button copy = new Button(this);
		copy.setText("Copy");
		copy.setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
				clipboard.setPrimaryClip(ClipData.newPlainText("Coxswain Deluxe crash", report));
				Toast.makeText(CrashActivity.this, "Copied", Toast.LENGTH_SHORT).show();
			}
		});
		buttons.addView(copy);

		layout.addView(buttons);

		TextView text = new TextView(this);
		text.setText(report);
		text.setTextIsSelectable(true);
		text.setTypeface(android.graphics.Typeface.MONOSPACE);
		text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);

		ScrollView scroll = new ScrollView(this);
		scroll.addView(text);
		layout.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

		setContentView(layout);
	}
}
