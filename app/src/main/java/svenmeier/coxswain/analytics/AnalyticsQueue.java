package svenmeier.coxswain.analytics;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * Rows waiting on the phone until they are exported or sent, one table for all kinds.
 * <p>
 * Kept apart from the gym database, so backups and the workout history are not affected.
 */
public class AnalyticsQueue extends SQLiteOpenHelper {

	public static final String NAME = "analytics";

	public static final String EVENTS = "events";

	public static final String WORKOUTS = "workouts";

	public static final String STROKES = "strokes";

	private static final int VERSION = 1;

	public AnalyticsQueue(Context context) {
		super(context, NAME, null, VERSION);
	}

	@Override
	public void onCreate(SQLiteDatabase db) {
		db.execSQL("CREATE TABLE queue (" +
				"id INTEGER PRIMARY KEY AUTOINCREMENT, " +
				"kind TEXT NOT NULL, " +
				"json TEXT NOT NULL, " +
				"created INTEGER NOT NULL, " +
				"exported INTEGER NOT NULL DEFAULT 0, " +
				"sent INTEGER NOT NULL DEFAULT 0)");
		db.execSQL("CREATE INDEX queue_exported ON queue (exported, kind)");
		db.execSQL("CREATE INDEX queue_sent ON queue (sent, kind)");
	}

	@Override
	public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
	}

	public void add(String kind, String json, long created) {
		ContentValues values = new ContentValues();
		values.put("kind", kind);
		values.put("json", json);
		values.put("created", created);
		getWritableDatabase().insert("queue", null, values);
	}

	public static class Row {
		public final long id;
		public final String kind;
		public final String json;

		Row(long id, String kind, String json) {
			this.id = id;
			this.kind = kind;
			this.json = json;
		}
	}

	/**
	 * Rows not exported yet, oldest first.
	 */
	public List<Row> unexported(long afterId, int limit) {
		List<Row> rows = new ArrayList<>();
		Cursor cursor = getReadableDatabase().rawQuery(
				"SELECT id, kind, json FROM queue WHERE exported = 0 AND id > ? ORDER BY id LIMIT ?",
				new String[]{String.valueOf(afterId), String.valueOf(limit)});
		try {
			while (cursor.moveToNext()) {
				rows.add(new Row(cursor.getLong(0), cursor.getString(1), cursor.getString(2)));
			}
		} finally {
			cursor.close();
		}
		return rows;
	}

	/**
	 * Mark all rows up to the given id as exported.
	 */
	public void exported(long upToId) {
		ContentValues values = new ContentValues();
		values.put("exported", 1);
		getWritableDatabase().update("queue", values, "exported = 0 AND id <= ?", new String[]{String.valueOf(upToId)});
	}

	public long maxId() {
		Cursor cursor = getReadableDatabase().rawQuery("SELECT max(id) FROM queue", null);
		try {
			return cursor.moveToFirst() && !cursor.isNull(0) ? cursor.getLong(0) : 0;
		} finally {
			cursor.close();
		}
	}

	public int count(String kind, boolean unexportedOnly) {
		Cursor cursor = getReadableDatabase().rawQuery(
				"SELECT count(*) FROM queue WHERE kind = ?" + (unexportedOnly ? " AND exported = 0" : ""),
				new String[]{kind});
		try {
			return cursor.moveToFirst() ? cursor.getInt(0) : 0;
		} finally {
			cursor.close();
		}
	}

	/**
	 * Remove rows that were exported and are older than the given time.
	 */
	public void prune(long before) {
		getWritableDatabase().delete("queue", "exported = 1 AND created < ?", new String[]{String.valueOf(before)});
	}

	public void clear() {
		getWritableDatabase().delete("queue", null, null);
	}
}
