package svenmeier.coxswain.analytics;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Export of the queued rows as newline delimited JSON, one file per BigQuery table, ready for
 * {@code bq load --source_format=NEWLINE_DELIMITED_JSON}.
 */
public class AnalyticsExport {

	private static final Charset UTF8 = Charset.forName("UTF-8");

	private static final int PAGE = 500;

	public static final String[] KINDS = {AnalyticsQueue.EVENTS, AnalyticsQueue.WORKOUTS, AnalyticsQueue.STROKES};

	public static class Result {

		public final Map<String, Integer> counts = new HashMap<>();

		public int count(String kind) {
			Integer count = counts.get(kind);
			return count == null ? 0 : count;
		}

		public int total() {
			int total = 0;
			for (Integer count : counts.values()) {
				total += count;
			}
			return total;
		}
	}

	private final Analytics analytics;

	public AnalyticsExport(Analytics analytics) {
		this.analytics = analytics;
	}

	/**
	 * Is there anything not exported yet.
	 */
	public boolean hasRows() {
		analytics.flush();
		return !analytics.getQueue().unexported(0, 1).isEmpty();
	}

	/**
	 * Write all rows not exported yet into a zip and mark them as exported.
	 */
	public Result write(OutputStream out) throws IOException {
		analytics.flush();

		AnalyticsQueue queue = analytics.getQueue();
		Result result = new Result();
		// rows queued while exporting wait for the next export
		final long last = queue.maxId();

		ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(out));
		try {
			for (String kind : KINDS) {
				zip.putNextEntry(new ZipEntry(kind + ".ndjson"));
				int count = 0;
				long after = 0;
				while (true) {
					List<AnalyticsQueue.Row> rows = queue.unexported(after, PAGE);
					if (rows.isEmpty()) {
						break;
					}
					boolean done = false;
					for (AnalyticsQueue.Row row : rows) {
						if (row.id > last) {
							done = true;
							break;
						}
						after = row.id;
						if (kind.equals(row.kind)) {
							zip.write(row.json.getBytes(UTF8));
							zip.write('\n');
							count++;
						}
					}
					if (done) {
						break;
					}
				}
				zip.closeEntry();
				result.counts.put(kind, count);
			}
			zip.finish();
			zip.flush();
		} finally {
			zip.close();
		}

		if (last > 0) {
			queue.exported(last);
		}
		// keep exported rows a while, e.g. to export again after a failed load
		queue.prune(Analytics.clock.now() - 30L * 24 * 60 * 60 * 1000, analytics.isUploading());

		return result;
	}
}
