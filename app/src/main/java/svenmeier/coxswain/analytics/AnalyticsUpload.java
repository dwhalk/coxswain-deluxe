package svenmeier.coxswain.analytics;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/**
 * Sends the queued rows to the collector in batches, as described in
 * {@code warehouse/collector/README.md}.
 * <p>
 * One call to {@link #run()} sends batch after batch until the queue is empty or something
 * stops it. Rows are only marked as sent after the collector accepted them, so nothing is lost
 * when the network or the collector fails. Resending is harmless, the warehouse drops duplicates.
 */
public class AnalyticsUpload {

	private static final Charset UTF8 = Charset.forName("UTF-8");

	/**
	 * The collector takes 5,000 rows per table and 5 MB per batch, stay a bit below.
	 */
	static final int MAX_ROWS = 5000;

	static final int MAX_BYTES = 4 * 1024 * 1024;

	/**
	 * Batches per run, so a broken collector can't keep the phone busy.
	 */
	static final int MAX_BATCHES = 50;

	private static final int PAGE = 500;

	private static final String[] KINDS = AnalyticsExport.KINDS;

	/**
	 * How a run ended.
	 */
	public enum Outcome {
		/** everything queued was sent */
		DONE,
		/** network, collector or BigQuery failed, try again later */
		RETRY,
		/** the collector refused the token */
		TOKEN,
		/** no collector at this URL */
		URL
	}

	/**
	 * Where the rows come from, see {@link AnalyticsQueue}.
	 */
	public interface Rows {

		/**
		 * Rows not sent yet, oldest first.
		 */
		List<AnalyticsQueue.Row> unsent(long afterId, int limit);

		void sent(List<Long> ids);

		/**
		 * Rows the collector refused: sending them again would fail the same way.
		 */
		void rejected(List<Long> ids);
	}

	/**
	 * Sends a body, see {@link Http}.
	 */
	public interface Transport {

		Response post(byte[] body) throws IOException;
	}

	public static class Response {

		public final int status;

		public final String body;

		public Response(int status, String body) {
			this.status = status;
			this.body = body;
		}
	}

	/**
	 * The result of a run.
	 */
	public static class Result {

		public Outcome outcome = Outcome.DONE;

		public int sent;

		public int rejected;

		/**
		 * What went wrong, short and without the token or any row content.
		 */
		public String error;
	}

	private final Rows rows;

	private final Transport transport;

	private int maxRows = MAX_ROWS;

	private int maxBytes = MAX_BYTES;

	public AnalyticsUpload(Rows rows, Transport transport) {
		this.rows = rows;
		this.transport = transport;
	}

	AnalyticsUpload limits(int maxRows, int maxBytes) {
		this.maxRows = maxRows;
		this.maxBytes = maxBytes;
		return this;
	}

	public Result run() {
		Result result = new Result();

		for (int b = 0; b < MAX_BATCHES; b++) {
			Batch batch = next();
			if (batch.isEmpty()) {
				result.outcome = Outcome.DONE;
				return result;
			}

			Response response;
			try {
				response = transport.post(batch.body());
			} catch (IOException ex) {
				result.outcome = Outcome.RETRY;
				result.error = ex.getClass().getSimpleName();
				return result;
			}

			int status = response.status;
			if (status >= 200 && status < 300) {
				rows.sent(batch.allIds());
				result.sent += batch.size();
				result.error = null;
			} else if (status == 400) {
				List<Long> refused = batch.refused(response.body);
				rows.rejected(refused);
				result.rejected += refused.size();
				result.error = "HTTP 400";
			} else if (status == 401 || status == 403) {
				result.outcome = Outcome.TOKEN;
				result.error = "HTTP " + status;
				return result;
			} else if (status == 404) {
				result.outcome = Outcome.URL;
				result.error = "HTTP 404";
				return result;
			} else if (status == 413) {
				if (batch.size() <= 1) {
					rows.rejected(batch.allIds());
					result.rejected += batch.size();
				} else {
					maxRows = Math.max(1, Math.min(maxRows, batch.maxKindSize()) / 2);
					maxBytes = Math.max(1, Math.min(maxBytes, batch.bytes) / 2);
				}
				result.error = "HTTP 413";
			} else {
				// 5xx and anything unexpected: keep the rows and try again later
				result.outcome = Outcome.RETRY;
				result.error = "HTTP " + status;
				return result;
			}
		}

		// more left, continue with the next run
		result.outcome = Outcome.RETRY;
		return result;
	}

	/**
	 * The next batch: the oldest rows not sent yet, within the limits.
	 */
	Batch next() {
		Batch batch = new Batch();

		long after = 0;
		fill:
		while (true) {
			List<AnalyticsQueue.Row> page = rows.unsent(after, PAGE);
			if (page.isEmpty()) {
				break;
			}
			for (AnalyticsQueue.Row row : page) {
				if (!batch.add(row)) {
					break fill;
				}
				after = row.id;
			}
		}

		if (!batch.unknown.isEmpty()) {
			rows.rejected(batch.unknown);
		}
		return batch;
	}

	class Batch {

		final List<List<Long>> ids = new ArrayList<>();

		final List<StringBuilder> json = new ArrayList<>();

		final List<Long> unknown = new ArrayList<>();

		int bytes = 2;

		Batch() {
			for (int k = 0; k < KINDS.length; k++) {
				ids.add(new ArrayList<Long>());
				json.add(new StringBuilder());
			}
		}

		/**
		 * @return {@code false} if the row doesn't fit anymore
		 */
		boolean add(AnalyticsQueue.Row row) {
			int k = kind(row.kind);
			if (k < 0) {
				unknown.add(row.id);
				return true;
			}

			int length = row.json.getBytes(UTF8).length + 1;
			if (size() > 0 && (ids.get(k).size() >= maxRows || bytes + length > maxBytes)) {
				return false;
			}

			StringBuilder builder = json.get(k);
			if (builder.length() > 0) {
				builder.append(',');
			}
			builder.append(row.json);
			ids.get(k).add(row.id);
			bytes += length;
			return true;
		}

		boolean isEmpty() {
			return size() == 0;
		}

		int size() {
			int size = 0;
			for (List<Long> list : ids) {
				size += list.size();
			}
			return size;
		}

		int maxKindSize() {
			int max = 0;
			for (List<Long> list : ids) {
				max = Math.max(max, list.size());
			}
			return max;
		}

		List<Long> allIds() {
			List<Long> all = new ArrayList<>();
			for (List<Long> list : ids) {
				all.addAll(list);
			}
			return all;
		}

		byte[] body() {
			StringBuilder body = new StringBuilder(bytes + 64);
			body.append('{');
			boolean first = true;
			for (int k = 0; k < KINDS.length; k++) {
				if (ids.get(k).isEmpty()) {
					continue;
				}
				if (!first) {
					body.append(',');
				}
				first = false;
				body.append('"').append(KINDS[k]).append("\":[").append(json.get(k)).append(']');
			}
			body.append('}');
			return body.toString().getBytes(UTF8);
		}

		/**
		 * The rows a 400 names. If it names none, e.g. the body was no valid JSON, the whole
		 * batch, since sending it again would fail the same way.
		 */
		List<Long> refused(String response) {
			List<Long> refused = new ArrayList<>();
			try {
				JSONArray errors = new JSONObject(response).optJSONArray("rows");
				if (errors != null) {
					for (int i = 0; i < errors.length(); i++) {
						JSONObject error = errors.getJSONObject(i);
						int k = kind(error.optString("table"));
						int index = error.optInt("index", -1);
						if (k >= 0 && index >= 0 && index < ids.get(k).size()) {
							Long id = ids.get(k).get(index);
							if (!refused.contains(id)) {
								refused.add(id);
							}
						}
					}
				}
			} catch (Exception ignore) {
			}

			if (refused.isEmpty()) {
				refused = allIds();
			}
			return refused;
		}
	}

	private static int kind(String kind) {
		for (int k = 0; k < KINDS.length; k++) {
			if (KINDS[k].equals(kind)) {
				return k;
			}
		}
		return -1;
	}

	/**
	 * POST to {@code <url>/v1/batch} with the ingest token.
	 */
	public static class Http implements Transport {

		private static final int TIMEOUT = 30 * 1000;

		private final URL url;

		private final String token;

		public Http(String collector, String token) throws IOException {
			String base = collector.trim();
			while (base.endsWith("/")) {
				base = base.substring(0, base.length() - 1);
			}
			if (!base.endsWith("/v1/batch")) {
				base = base + "/v1/batch";
			}
			this.url = new URL(base);
			this.token = token.trim();
		}

		@Override
		public Response post(byte[] body) throws IOException {
			HttpURLConnection connection = (HttpURLConnection) url.openConnection();
			try {
				connection.setInstanceFollowRedirects(false);
				connection.setConnectTimeout(TIMEOUT);
				connection.setReadTimeout(TIMEOUT);
				connection.setRequestMethod("POST");
				connection.setDoOutput(true);
				connection.setFixedLengthStreamingMode(body.length);
				connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
				connection.setRequestProperty("Authorization", "Bearer " + token);

				OutputStream out = connection.getOutputStream();
				try {
					out.write(body);
				} finally {
					out.close();
				}

				int status = connection.getResponseCode();
				InputStream in = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
				return new Response(status, read(in));
			} finally {
				connection.disconnect();
			}
		}

		private static String read(InputStream in) throws IOException {
			if (in == null) {
				return "";
			}
			try {
				ByteArrayOutputStream out = new ByteArrayOutputStream();
				byte[] buffer = new byte[4096];
				int total = 0;
				int count;
				// a 400 lists at most 100 row errors, more is not needed
				while ((count = in.read(buffer)) != -1 && total < 256 * 1024) {
					out.write(buffer, 0, count);
					total += count;
				}
				return new String(out.toByteArray(), UTF8);
			} finally {
				in.close();
			}
		}
	}
}
