package one.moveo.androidlib;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Collections;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import okhttp3.mockwebserver.RecordedRequest;

public class PredictTest extends SdkTestCase {
    private static final String MODEL = "model-1";
    private static final String PREDICT_PATH = LocalServer.predictPath(MODEL);

    @Test
    public void predictAsksDolphinWithTheTokenAndReturnsItsPrediction() throws Exception {
        server.respondTo(PREDICT_PATH, LocalServer.json(200,
                "{\"prediction_probability\":0.83,\"prediction_binary\":true}"));
        sdk.initialize(TOKEN);
        sdk.start("checkout");

        PredictionResponse result = sdk.predict(MODEL).get(5, TimeUnit.SECONDS);

        assertTrue(result.isSuccess());
        assertEquals("success", result.getStatus());
        assertEquals(0.83, result.getPredictionProbability(), 0.0001);
        assertEquals(Boolean.TRUE, result.getPredictionBinary());

        RecordedRequest request = server.awaitRequestTo(PREDICT_PATH, 1_000);
        assertEquals("POST", request.getMethod());
        assertEquals(TOKEN, request.getHeader("Authorization"));
        JSONObject body = bodyOf(request);
        assertTrue(body.getString("session_id").startsWith("sid_"));
        assertEquals("start_session", body.getJSONArray("events").getJSONObject(0).getString("type"));
    }

    @Test
    public void predictReturnsTimeoutWhenTheResponseDoesNotArriveInTime() throws Exception {
        server.respondTo(PREDICT_PATH, LocalServer.delayed(1_500, LocalServer.json(200, "{}")));
        sdk.initialize(TOKEN);
        sdk.start("checkout");

        long startedAt = System.nanoTime();
        PredictionResponse result = sdk.predict(MODEL).get(5, TimeUnit.SECONDS);
        long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;

        assertFalse(result.isSuccess());
        assertEquals("timeout", result.getStatus());
        assertEquals("Request timed out after 500 milliseconds", result.getMessage());
        assertTrue("gave up after " + elapsedMs + " ms, before the 500 ms timeout", elapsedMs >= 500);
        assertTrue("gave up after " + elapsedMs + " ms, long after the 500 ms timeout", elapsedMs < 1_400);
    }

    @Test
    public void predictReturnsNetworkErrorWhenTheConnectionIsDropped() throws Exception {
        server.respondTo(PREDICT_PATH, LocalServer.droppedConnection());
        sdk.initialize(TOKEN);
        sdk.start("checkout");

        PredictionResponse result = sdk.predict(MODEL).get(5, TimeUnit.SECONDS);

        assertFalse(result.isSuccess());
        assertEquals("network_error", result.getStatus());
    }

    @Test
    public void predictReturnsServerErrorOnA500() throws Exception {
        server.respondTo(PREDICT_PATH, LocalServer.json(500, "{}"));
        sdk.initialize(TOKEN);
        sdk.start("checkout");

        PredictionResponse result = sdk.predict(MODEL).get(5, TimeUnit.SECONDS);

        assertFalse(result.isSuccess());
        assertEquals("server_error", result.getStatus());
    }

    @Test
    public void predictBeforeInitializeReturnsNotInitializedWithoutAnyRequest() throws Exception {
        CompletableFuture<PredictionResponse> future = sdk.predict(MODEL);

        assertTrue(future.isDone());
        assertFalse(future.get().isSuccess());
        assertEquals("not_initialized", future.get().getStatus());
        assertEquals(Collections.emptyList(), server.requests());
    }

    @Test
    public void predictBeforeStartReturnsNoSessionWithoutAnyRequest() throws Exception {
        sdk.initialize(TOKEN);

        CompletableFuture<PredictionResponse> future = sdk.predict(MODEL);

        assertTrue(future.isDone());
        assertFalse(future.get().isSuccess());
        assertEquals("no_session", future.get().getStatus());
        assertEquals(Collections.emptyList(), server.requestsOtherThanRemoteConfig());
    }

    @Test
    public void aLatencyReportIsSentAfterPredictWhenLatencyTrackingIsLeftOn() throws Exception {
        sdk.initialize(TOKEN);
        sdk.start("checkout");

        sdk.predict(MODEL).get(5, TimeUnit.SECONDS);

        RecordedRequest report = server.awaitRequestTo(LocalServer.LATENCY_PATH, 5_000);
        assertEquals("POST", report.getMethod());
        assertEquals(TOKEN, report.getHeader("Authorization"));
        JSONObject body = bodyOf(report);
        assertEquals(MODEL, body.getString("model_id"));
        assertEquals("android", body.getString("client"));
        assertTrue(body.getString("session_id").startsWith("sid_"));
        assertTrue(body.getInt("total_execution_time_ms") >= 0);
    }

    @Test
    public void noLatencyReportIsSentWhenLatencyTrackingIsTurnedOff() throws Exception {
        sdk.initialize(TOKEN);
        sdk.calculateLatency(false);
        sdk.start("checkout");

        sdk.predict(MODEL).get(5, TimeUnit.SECONDS);

        // A report, if one were sent, is handed to the background before predict completes.
        Thread.sleep(500);
        assertEquals(Collections.emptyList(), server.requestsTo(LocalServer.LATENCY_PATH));
    }
}
