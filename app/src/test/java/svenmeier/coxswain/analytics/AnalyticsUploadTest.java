package svenmeier.coxswain.analytics;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Upload to the collector, with responses as in {@code warehouse/collector/README.md}.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AnalyticsUploadTest {

	private AnalyticsQueue queue;

	private final List<JSONObject> bodies = new ArrayList<>();

	@Before
	public void setUp() {
		Context context = ApplicationProvider.getApplicationContext();
		queue = new AnalyticsQueue(context);
		queue.clear();
	}

	@After
	public void tearDown() {
		queue.close();
	}

	private void add(String kind, int n) {
		queue.add(kind, "{\"n\":" + n + "}", 1000L * n);
	}

	private AnalyticsUpload upload(final int... statuses) {
		return new AnalyticsUpload(queue, new AnalyticsUpload.Transport() {
			int call;

			@Override
			public AnalyticsUpload.Response post(byte[] body) throws IOException {
				try {
					bodies.add(new JSONObject(new String(body, "UTF-8")));
				} catch (Exception ex) {
					throw new AssertionError(ex);
				}
				int status = statuses[Math.min(call++, statuses.length - 1)];
				if (status == 0) {
					throw new IOException("no network");
				}
				return new AnalyticsUpload.Response(status, status == 400 ? "{\"rows\":[{\"table\":\"strokes\",\"index\":1,\"errors\":[\"x\"]}]}" : "{}");
			}
		});
	}

	@Test
	public void sendsEverythingOnce() throws Exception {
		add(AnalyticsQueue.EVENTS, 1);
		add(AnalyticsQueue.STROKES, 2);
		add(AnalyticsQueue.WORKOUTS, 3);
		add(AnalyticsQueue.STROKES, 4);

		AnalyticsUpload.Result result = upload(200).run();
		assertEquals(AnalyticsUpload.Outcome.DONE, result.outcome);
		assertEquals(4, result.sent);
		assertEquals(0, queue.countUnsent());

		JSONObject body = bodies.get(0);
		assertEquals(1, body.getJSONArray("events").length());
		assertEquals(1, body.getJSONArray("workouts").length());
		JSONArray strokes = body.getJSONArray("strokes");
		assertEquals(2, strokes.getJSONObject(0).getInt("n"));
		assertEquals(4, strokes.getJSONObject(1).getInt("n"));

		// nothing left: no request
		result = upload(200).run();
		assertEquals(AnalyticsUpload.Outcome.DONE, result.outcome);
		assertEquals(1, bodies.size());
	}

	@Test
	public void keepsRowsWhenSendingFails() {
		add(AnalyticsQueue.EVENTS, 1);

		assertEquals(AnalyticsUpload.Outcome.RETRY, upload(0).run().outcome);
		assertEquals(AnalyticsUpload.Outcome.RETRY, upload(502).run().outcome);
		assertEquals(AnalyticsUpload.Outcome.RETRY, upload(503).run().outcome);
		assertEquals(AnalyticsUpload.Outcome.TOKEN, upload(401).run().outcome);
		assertEquals(AnalyticsUpload.Outcome.URL, upload(404).run().outcome);
		assertEquals(1, queue.countUnsent());

		assertEquals(1, upload(200).run().sent);
		assertEquals(0, queue.countUnsent());
	}

	@Test
	public void dropsOnlyRefusedRows() throws Exception {
		add(AnalyticsQueue.STROKES, 1);
		add(AnalyticsQueue.STROKES, 2);
		add(AnalyticsQueue.STROKES, 3);

		AnalyticsUpload.Result result = upload(400, 200).run();
		assertEquals(AnalyticsUpload.Outcome.DONE, result.outcome);
		assertEquals(1, result.rejected);
		assertEquals(2, result.sent);

		JSONArray resent = bodies.get(1).getJSONArray("strokes");
		assertEquals(2, resent.length());
		assertEquals(1, resent.getJSONObject(0).getInt("n"));
		assertEquals(3, resent.getJSONObject(1).getInt("n"));
	}

	@Test
	public void splitsBatches() throws Exception {
		for (int n = 1; n <= 25; n++) {
			add(AnalyticsQueue.STROKES, n);
		}

		AnalyticsUpload.Result result = upload(413, 200).limits(10, 1_000_000).run();
		assertEquals(AnalyticsUpload.Outcome.DONE, result.outcome);
		assertEquals(25, result.sent);
		assertEquals(10, bodies.get(0).getJSONArray("strokes").length());
		// the collector doesn't say which limit was hit, so rows and bytes are both halved
		int second = bodies.get(1).getJSONArray("strokes").length();
		assertTrue(second > 0 && second <= 5);
		assertNull(bodies.get(1).optJSONArray("events"));
	}

	@Test
	public void pruneKeepsUnsentRowsWhileUploading() {
		add(AnalyticsQueue.EVENTS, 1);
		add(AnalyticsQueue.EVENTS, 2);
		queue.exported(queue.maxId());

		queue.prune(Long.MAX_VALUE, true);
		assertEquals(2, queue.countUnsent());

		upload(200).run();
		queue.prune(Long.MAX_VALUE, true);
		assertEquals(0, queue.count(AnalyticsQueue.EVENTS, false));
	}

	@Test
	public void backoff() {
		assertEquals(30_000, AnalyticsUploader.backoff(0, 0));
		assertEquals(60_000, AnalyticsUploader.backoff(1, 0));
		assertEquals(120_000, AnalyticsUploader.backoff(2, 0));
		assertEquals(AnalyticsUploader.BACKOFF_MAX, AnalyticsUploader.backoff(20, 0));
		assertEquals(36_000, AnalyticsUploader.backoff(0, 1));
	}

	@Test
	public void httpsOnly() {
		assertTrue(AnalyticsUploader.isValidUrl("https://coxswain-collector-abc-uc.a.run.app"));
		assertTrue(AnalyticsUploader.isValidUrl(" HTTPS://x.run.app/ "));
		assertFalse(AnalyticsUploader.isValidUrl("http://x.run.app"));
		assertFalse(AnalyticsUploader.isValidUrl("https://"));
		assertFalse(AnalyticsUploader.isValidUrl(null));
	}
}
