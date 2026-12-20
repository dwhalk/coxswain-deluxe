package svenmeier.coxswain.view;

import android.app.Activity;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.ProgressBar;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import svenmeier.coxswain.Backup;
import svenmeier.coxswain.Diagnostics;
import svenmeier.coxswain.Gym;
import svenmeier.coxswain.MainActivity;
import svenmeier.coxswain.R;

/**
 * Backup and restore of all data from the settings.
 */
public class BackupUi {

	public static final String MIME = "application/zip";

	private final Activity activity;

	private final Gym gym;

	private final Handler handler = new Handler(Looper.getMainLooper());

	private AlertDialog progress;

	private boolean undoing;

	public BackupUi(Activity activity) {
		this.activity = activity;
		this.gym = Gym.instance(activity);
	}

	/**
	 * Request for the file to write the backup to.
	 */
	public static Intent backupRequest() {
		Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
		intent.addCategory(Intent.CATEGORY_OPENABLE);
		intent.setType(MIME);
		String date = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
		intent.putExtra(Intent.EXTRA_TITLE, "coxswain-deluxe-backup-" + date + ".zip");
		return intent;
	}

	/**
	 * Request for the backup file to restore.
	 */
	public static Intent restoreRequest() {
		Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
		intent.addCategory(Intent.CATEGORY_OPENABLE);
		intent.setType("*/*");
		intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{MIME, "application/x-zip-compressed", "application/octet-stream"});
		return intent;
	}

	/**
	 * Request for the file to export analytics data to.
	 */
	public static Intent analyticsRequest() {
		Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
		intent.addCategory(Intent.CATEGORY_OPENABLE);
		intent.setType(MIME);
		String date = new SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(new Date());
		intent.putExtra(Intent.EXTRA_TITLE, "coxswain-analytics-" + date + ".zip");
		return intent;
	}

	public void exportAnalytics(final Uri uri) {
		showProgress(R.string.analytics_export_running);

		new Thread(new Runnable() {
			@Override
			public void run() {
				try {
					OutputStream out = activity.getContentResolver().openOutputStream(uri, "w");
					if (out == null) {
						throw new IOException("no stream");
					}
					final svenmeier.coxswain.analytics.AnalyticsExport.Result result;
					try {
						result = new svenmeier.coxswain.analytics.AnalyticsExport(svenmeier.coxswain.analytics.Analytics.get(activity)).write(out);
					} finally {
						out.close();
					}
					Diagnostics.log("analytics export " + result.total() + " rows");

					post(new Runnable() {
						@Override
						public void run() {
							message(R.string.analytics_export_title, activity.getString(R.string.analytics_export_finished,
									result.count(svenmeier.coxswain.analytics.AnalyticsQueue.EVENTS),
									result.count(svenmeier.coxswain.analytics.AnalyticsQueue.WORKOUTS),
									result.count(svenmeier.coxswain.analytics.AnalyticsQueue.STROKES)), null);
						}
					});
				} catch (final Exception ex) {
					Diagnostics.log("analytics export failed", ex);
					post(new Runnable() {
						@Override
						public void run() {
							message(R.string.analytics_export_title, activity.getString(R.string.analytics_export_failed, reason(ex)), null);
						}
					});
				}
			}
		}).start();
	}

	public boolean checkIdle() {
		if (gym.isBusy()) {
			Toast.makeText(activity, R.string.backup_busy, Toast.LENGTH_LONG).show();
			return false;
		}
		return true;
	}

	public void backup(final Uri uri) {
		showProgress(R.string.backup_running);

		new Thread(new Runnable() {
			@Override
			public void run() {
				try {
					OutputStream out = activity.getContentResolver().openOutputStream(uri, "w");
					if (out == null) {
						throw new IOException("no stream");
					}
					final Backup.Info info;
					try {
						info = gym.backup(out);
					} finally {
						out.close();
					}
					Diagnostics.log("backup " + info.workouts + " workouts, " + info.programs + " programs");
					svenmeier.coxswain.analytics.Analytics.get(activity).track("Backup Created", svenmeier.coxswain.analytics.Analytics.props("workouts", info.workouts, "programs", info.programs));

					post(new Runnable() {
						@Override
						public void run() {
							message(R.string.backup_title, activity.getString(R.string.backup_finished, info.workouts, info.programs), null);
						}
					});
				} catch (final Exception ex) {
					Diagnostics.log("backup failed", ex);
					post(new Runnable() {
						@Override
						public void run() {
							message(R.string.backup_title, activity.getString(R.string.backup_failed, reason(ex)), null);
						}
					});
				}
			}
		}).start();
	}

	public void restore(final Uri uri) {
		read(new Source() {
			@Override
			public InputStream open() throws IOException {
				InputStream in = activity.getContentResolver().openInputStream(uri);
				if (in == null) {
					throw new IOException("no stream");
				}
				return in;
			}
		}, R.string.restore_confirm_message);
	}

	public void undo() {
		undoing = true;
		final File safety = Backup.safety(activity);
		if (!safety.exists()) {
			Toast.makeText(activity, R.string.restore_undo_none, Toast.LENGTH_LONG).show();
			return;
		}

		read(new Source() {
			@Override
			public InputStream open() throws IOException {
				return new FileInputStream(safety);
			}
		}, R.string.restore_undo_message);
	}

	private interface Source {
		InputStream open() throws IOException;
	}

	private void read(final Source source, final int confirmMessage) {
		showProgress(R.string.restore_reading);

		new Thread(new Runnable() {
			@Override
			public void run() {
				try {
					InputStream in = source.open();
					final Backup.Restore restore;
					try {
						restore = gym.readBackup(in);
					} finally {
						in.close();
					}
					final int workouts = (int) gym.getAllWorkouts().count();
					final int programs = (int) gym.getPrograms().count();

					post(new Runnable() {
						@Override
						public void run() {
							confirm(restore, workouts, programs, confirmMessage);
						}
					});
				} catch (final Exception ex) {
					Diagnostics.log("restore read failed", ex);
					post(new Runnable() {
						@Override
						public void run() {
							message(R.string.restore_title, activity.getString(R.string.restore_failed, reason(ex)), null);
						}
					});
				}
			}
		}).start();
	}

	private void confirm(final Backup.Restore restore, int workouts, int programs, int confirmMessage) {
		String created;
		if (restore.info.created > 0) {
			created = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(restore.info.created));
		} else {
			created = "?";
		}

		new AlertDialog.Builder(activity)
				.setTitle(R.string.restore_title)
				.setMessage(activity.getString(confirmMessage, created, restore.info.workouts, restore.info.programs, workouts, programs))
				.setPositiveButton(R.string.restore_confirm_ok, new DialogInterface.OnClickListener() {
					@Override
					public void onClick(DialogInterface dialog, int which) {
						apply(restore);
					}
				})
				.setNegativeButton(android.R.string.cancel, new DialogInterface.OnClickListener() {
					@Override
					public void onClick(DialogInterface dialog, int which) {
						Backup.discard(activity);
					}
				})
				.setCancelable(false)
				.show();
	}

	private void apply(final Backup.Restore restore) {
		if (!checkIdle()) {
			return;
		}

		showProgress(R.string.restore_running);

		new Thread(new Runnable() {
			@Override
			public void run() {
				try {
					final File staged = gym.prepareRestore(restore);

					post(new Runnable() {
						@Override
						public void run() {
							try {
								gym.restore(restore, staged);
							} catch (Exception ex) {
								failed(ex);
								return;
							}
							svenmeier.coxswain.analytics.Analytics.get(activity).track("Backup Restored", svenmeier.coxswain.analytics.Analytics.props(
									"workouts", restore.info.workouts, "programs", restore.info.programs, "undo", undoing));

							message(R.string.restore_title, activity.getString(R.string.restore_finished, restore.info.workouts, restore.info.programs), new Runnable() {
								@Override
								public void run() {
									restart();
								}
							});
						}
					});
				} catch (final Exception ex) {
					post(new Runnable() {
						@Override
						public void run() {
							failed(ex);
						}
					});
				}
			}
		}).start();
	}

	private void failed(Exception ex) {
		Diagnostics.log("restore failed", ex);
		message(R.string.restore_title, activity.getString(R.string.restore_failed, reason(ex)), null);
	}

	/**
	 * Start over, so every screen shows the restored data and settings.
	 */
	private void restart() {
		Intent intent = new Intent(activity, MainActivity.class);
		intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
		activity.startActivity(intent);
		activity.finish();
	}

	private String reason(Exception ex) {
		if (ex instanceof Backup.BackupException) {
			return activity.getString(((Backup.BackupException) ex).reason);
		}
		String message = ex.getMessage();
		return message == null ? ex.getClass().getSimpleName() : message;
	}

	private void showProgress(int message) {
		hideProgress();

		ProgressBar bar = new ProgressBar(activity);
		bar.setIndeterminate(true);
		int padding = (int) (24 * activity.getResources().getDisplayMetrics().density);
		bar.setPadding(padding, padding, padding, padding);

		progress = new AlertDialog.Builder(activity)
				.setTitle(message)
				.setView(bar)
				.setCancelable(false)
				.show();
	}

	private void hideProgress() {
		if (progress != null) {
			try {
				progress.dismiss();
			} catch (RuntimeException ignore) {
			}
			progress = null;
		}
	}

	private void message(int title, String message, final Runnable then) {
		hideProgress();

		if (activity.isFinishing()) {
			if (then != null) {
				then.run();
			}
			return;
		}

		new AlertDialog.Builder(activity)
				.setTitle(title)
				.setMessage(message)
				.setPositiveButton(android.R.string.ok, null)
				.setOnDismissListener(new DialogInterface.OnDismissListener() {
					@Override
					public void onDismiss(DialogInterface dialog) {
						if (then != null) {
							then.run();
						}
					}
				})
				.show();
	}

	private void post(Runnable runnable) {
		handler.post(runnable);
	}
}
