package svenmeier.coxswain;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import androidx.preference.PreferenceManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import propoid.db.Repository;

/**
 * Backup of all data into a single zip file: the database with every workout, program and
 * snapshot, plus the settings.
 * <p>
 * A restore never touches the current data until the backup was read completely and checked.
 */
public class Backup {

	public static final String DATABASE = "gym.db";

	public static final String WAL = "gym.db-wal";

	public static final String PREFERENCES = "preferences.json";

	public static final String INFO = "backup.json";

	public static final int FORMAT = 1;

	private static final Charset UTF8 = Charset.forName("UTF-8");

	private static final byte[] SQLITE = "SQLite format 3\u0000".getBytes(UTF8);

	/**
	 * Settings that belong to this device and are kept as they are.
	 */
	private static final Set<String> KEEP = new HashSet<>(Arrays.asList(
			"preference_data_external",
			// the app session belongs to this phone, the anonymous user comes with the backup
			"analytics_session_id",
			"analytics_session_start",
			"analytics_last_active",
			// the upload state belongs to this phone
			"analytics_upload_state",
			"analytics_upload_time",
			"analytics_upload_rows",
			"analytics_upload_error",
			"preference_analytics_upload_token"
	));

	/**
	 * Secrets never written into a backup file.
	 */
	private static final Set<String> SECRET = new HashSet<>(Arrays.asList(
			"preference_analytics_upload_token"
	));

	/**
	 * Where the data before the last restore is kept, to undo it.
	 */
	public static File safety(Context context) {
		return new File(new File(context.getFilesDir(), "backups"), "before-restore.zip");
	}

	public static class Info {

		public long created;

		public String app = "";

		public int workouts;

		public int programs;

		public int version;
	}

	/**
	 * A backup that was read and checked, ready to replace the current data.
	 */
	public static class Restore {

		public final Info info;

		final File database;

		final JSONObject preferences;

		Restore(Info info, File database, JSONObject preferences) {
			this.info = info;
			this.database = database;
			this.preferences = preferences;
		}
	}

	public static class BackupException extends IOException {

		public final int reason;

		public BackupException(int reason) {
			this.reason = reason;
		}
	}

	/**
	 * Write a backup of the repository's database and the settings.
	 */
	public static Info write(Context context, Repository repository, OutputStream out) throws IOException {
		// make sure all tables exist, even if nothing was stored yet
		repository.query(new svenmeier.coxswain.gym.Program()).count();
		repository.query(new svenmeier.coxswain.gym.Segment()).count();
		repository.query(new svenmeier.coxswain.gym.Workout()).count();
		repository.query(new svenmeier.coxswain.gym.Snapshot()).count();

		SQLiteDatabase db = repository.getDatabase();
		File file = new File(db.getPath());

		checkpoint(db);

		Info info = new Info();
		info.created = System.currentTimeMillis();
		info.app = BuildConfig.VERSION_NAME;

		ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(out));
		try {
			// no one can write while the files are copied
			db.beginTransaction();
			try {
				info.version = db.getVersion();
				info.workouts = count(db, "Workout");
				info.programs = count(db, "Program");

				entry(zip, DATABASE, file);

				File wal = new File(file.getPath() + "-wal");
				if (wal.length() > 0) {
					entry(zip, WAL, wal);
				}
			} finally {
				db.endTransaction();
			}

			entry(zip, PREFERENCES, preferences(context).toString().getBytes(UTF8));
			entry(zip, INFO, toJson(info).toString().getBytes(UTF8));

			zip.finish();
			zip.flush();
		} catch (JSONException ex) {
			throw new IOException(ex);
		} finally {
			zip.close();
		}

		return info;
	}

	/**
	 * Read and check a backup.
	 *
	 * @param version the highest database version this app understands
	 */
	public static Restore read(Context context, InputStream in, int version) throws IOException {
		File dir = new File(context.getCacheDir(), "restore");
		clear(dir);
		dir.mkdirs();

		File database = new File(dir, DATABASE);
		File wal = new File(dir, DATABASE + "-wal");
		JSONObject preferences = null;
		long created = 0;
		boolean found = false;

		ZipInputStream zip = new ZipInputStream(in);
		try {
			ZipEntry entry;
			while ((entry = zip.getNextEntry()) != null) {
				// only known names, nothing can be written outside
				String name = entry.getName();
				if (DATABASE.equals(name)) {
					copy(zip, database);
					found = true;
				} else if (WAL.equals(name)) {
					copy(zip, wal);
				} else if (PREFERENCES.equals(name)) {
					try {
						preferences = new JSONObject(new String(readAll(zip), UTF8));
					} catch (JSONException ex) {
						preferences = null;
					}
				} else if (INFO.equals(name)) {
					try {
						created = new JSONObject(new String(readAll(zip), UTF8)).optLong("created", 0);
					} catch (JSONException ex) {
						created = 0;
					}
				}
			}
		} catch (IllegalArgumentException ex) {
			throw new BackupException(R.string.restore_invalid);
		} finally {
			zip.close();
		}

		if (!found || !isSqlite(database)) {
			clear(dir);
			throw new BackupException(R.string.restore_invalid);
		}

		Info info = new Info();
		SQLiteDatabase db;
		try {
			db = SQLiteDatabase.openDatabase(database.getPath(), null, SQLiteDatabase.OPEN_READWRITE);
		} catch (RuntimeException ex) {
			clear(dir);
			throw new BackupException(R.string.restore_invalid);
		}
		try {
			if (!"ok".equalsIgnoreCase(string(db, "PRAGMA integrity_check")) || !hasTable(db, "Program") || !hasTable(db, "Workout")) {
				throw new BackupException(R.string.restore_invalid);
			}

			info.version = db.getVersion();
			if (info.version > version) {
				throw new BackupException(R.string.restore_newer);
			}

			info.workouts = count(db, "Workout");
			info.programs = count(db, "Program");
			info.created = created;
		} catch (BackupException ex) {
			db.close();
			clear(dir);
			throw ex;
		} catch (RuntimeException ex) {
			db.close();
			clear(dir);
			throw new BackupException(R.string.restore_invalid);
		}
		checkpoint(db);
		// closing the last connection merges a write-ahead log into the file
		db.close();
		new File(dir, DATABASE + "-wal").delete();
		new File(dir, DATABASE + "-shm").delete();
		new File(dir, DATABASE + "-journal").delete();

		return new Restore(info, database, preferences);
	}

	/**
	 * Copy the backup's database next to the repository's database, so the swap is a rename.
	 */
	public static File stage(Repository repository, Restore restore) throws IOException {
		File target = new File(repository.getDatabase().getPath());
		File staged = new File(target.getPath() + ".restore");

		FileInputStream in = new FileInputStream(restore.database);
		try {
			copy(in, staged);
		} finally {
			in.close();
		}

		if (!isSqlite(staged) || staged.length() != restore.database.length()) {
			staged.delete();
			throw new IOException("staging failed");
		}

		return staged;
	}

	/**
	 * Replace the repository's database with the staged one. The repository is open again
	 * afterwards, on the old data if anything failed.
	 */
	public static void swap(Repository repository, File staged) throws IOException {
		File target = new File(repository.getDatabase().getPath());

		repository.close();
		try {
			if (!staged.renameTo(target)) {
				throw new IOException("rename failed");
			}

			// left-overs of the old database must not be applied to the new one
			new File(target.getPath() + "-wal").delete();
			new File(target.getPath() + "-shm").delete();
			new File(target.getPath() + "-journal").delete();
		} finally {
			staged.delete();
			repository.open();
		}
	}

	/**
	 * Restore the settings of the backup.
	 */
	public static void restorePreferences(Context context, Restore restore) {
		if (restore.preferences == null) {
			return;
		}

		SharedPreferences.Editor editor = PreferenceManager.getDefaultSharedPreferences(context).edit();

		Iterator<String> keys = restore.preferences.keys();
		while (keys.hasNext()) {
			String key = keys.next();
			if (KEEP.contains(key)) {
				continue;
			}

			JSONObject entry = restore.preferences.optJSONObject(key);
			if (entry == null) {
				continue;
			}

			String type = entry.optString("type");
			try {
				if ("boolean".equals(type)) {
					editor.putBoolean(key, entry.getBoolean("value"));
				} else if ("int".equals(type)) {
					editor.putInt(key, entry.getInt("value"));
				} else if ("long".equals(type)) {
					editor.putLong(key, entry.getLong("value"));
				} else if ("float".equals(type)) {
					editor.putFloat(key, (float) entry.getDouble("value"));
				} else if ("string".equals(type)) {
					editor.putString(key, entry.getString("value"));
				} else if ("set".equals(type)) {
					JSONArray array = entry.getJSONArray("value");
					Set<String> set = new HashSet<>();
					for (int i = 0; i < array.length(); i++) {
						set.add(array.getString(i));
					}
					editor.putStringSet(key, set);
				}
			} catch (JSONException ignore) {
			}
		}

		editor.commit();
	}

	public static void discard(Context context) {
		clear(new File(context.getCacheDir(), "restore"));
	}

	private static JSONObject preferences(Context context) throws JSONException {
		JSONObject json = new JSONObject();

		for (Map.Entry<String, ?> entry : PreferenceManager.getDefaultSharedPreferences(context).getAll().entrySet()) {
			if (SECRET.contains(entry.getKey())) {
				continue;
			}
			Object value = entry.getValue();

			JSONObject item = new JSONObject();
			if (value instanceof Boolean) {
				item.put("type", "boolean");
				item.put("value", value);
			} else if (value instanceof Integer) {
				item.put("type", "int");
				item.put("value", value);
			} else if (value instanceof Long) {
				item.put("type", "long");
				item.put("value", value);
			} else if (value instanceof Float) {
				item.put("type", "float");
				item.put("value", ((Float) value).doubleValue());
			} else if (value instanceof String) {
				item.put("type", "string");
				item.put("value", value);
			} else if (value instanceof Set) {
				item.put("type", "set");
				JSONArray array = new JSONArray();
				for (Object element : (Set<?>) value) {
					array.put(String.valueOf(element));
				}
				item.put("value", array);
			} else {
				continue;
			}
			json.put(entry.getKey(), item);
		}

		return json;
	}

	private static JSONObject toJson(Info info) throws JSONException {
		JSONObject json = new JSONObject();
		json.put("format", FORMAT);
		json.put("created", info.created);
		json.put("app", info.app);
		json.put("version", info.version);
		json.put("workouts", info.workouts);
		json.put("programs", info.programs);
		return json;
	}

	private static void checkpoint(SQLiteDatabase db) {
		try {
			Cursor cursor = db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null);
			try {
				cursor.moveToFirst();
			} finally {
				cursor.close();
			}
		} catch (RuntimeException ignore) {
			// not in write-ahead mode
		}
	}

	private static boolean hasTable(SQLiteDatabase db, String table) {
		Cursor cursor = db.rawQuery("SELECT count(*) FROM sqlite_master WHERE type='table' AND name=?", new String[]{table});
		try {
			return cursor.moveToFirst() && cursor.getInt(0) > 0;
		} finally {
			cursor.close();
		}
	}

	private static int count(SQLiteDatabase db, String table) {
		if (!hasTable(db, table)) {
			return 0;
		}
		Cursor cursor = db.rawQuery("SELECT count(*) FROM \"" + table + "\"", null);
		try {
			return cursor.moveToFirst() ? cursor.getInt(0) : 0;
		} finally {
			cursor.close();
		}
	}

	private static String string(SQLiteDatabase db, String sql) {
		Cursor cursor = db.rawQuery(sql, null);
		try {
			return cursor.moveToFirst() ? cursor.getString(0) : null;
		} finally {
			cursor.close();
		}
	}

	private static boolean isSqlite(File file) throws IOException {
		if (file.length() < SQLITE.length) {
			return false;
		}
		byte[] header = new byte[SQLITE.length];
		FileInputStream in = new FileInputStream(file);
		try {
			int read = 0;
			while (read < header.length) {
				int r = in.read(header, read, header.length - read);
				if (r < 0) {
					return false;
				}
				read += r;
			}
		} finally {
			in.close();
		}
		return Arrays.equals(header, SQLITE);
	}

	private static void entry(ZipOutputStream zip, String name, File file) throws IOException {
		zip.putNextEntry(new ZipEntry(name));
		FileInputStream in = new FileInputStream(file);
		try {
			byte[] buffer = new byte[64 * 1024];
			int read;
			while ((read = in.read(buffer)) >= 0) {
				zip.write(buffer, 0, read);
			}
		} finally {
			in.close();
		}
		zip.closeEntry();
	}

	private static void entry(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
		zip.putNextEntry(new ZipEntry(name));
		zip.write(bytes);
		zip.closeEntry();
	}

	private static void copy(InputStream in, File file) throws IOException {
		OutputStream out = new FileOutputStream(file);
		try {
			byte[] buffer = new byte[64 * 1024];
			int read;
			while ((read = in.read(buffer)) >= 0) {
				out.write(buffer, 0, read);
			}
			out.flush();
			if (out instanceof FileOutputStream) {
				((FileOutputStream) out).getFD().sync();
			}
		} finally {
			out.close();
		}
	}

	private static byte[] readAll(InputStream in) throws IOException {
		java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
		byte[] buffer = new byte[8 * 1024];
		int read;
		while ((read = in.read(buffer)) >= 0) {
			out.write(buffer, 0, read);
			if (out.size() > 1024 * 1024) {
				throw new BackupException(R.string.restore_invalid);
			}
		}
		return out.toByteArray();
	}

	private static void clear(File dir) {
		File[] files = dir.listFiles();
		if (files != null) {
			for (File file : files) {
				file.delete();
			}
		}
	}
}
