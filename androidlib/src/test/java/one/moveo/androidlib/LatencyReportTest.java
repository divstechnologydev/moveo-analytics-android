package one.moveo.androidlib;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.mockwebserver.RecordedRequest;

/**
 * What a prediction latency report records about the call it reports on: the predict timeout the
 * call used and the Remote Config version in effect for it, both as text holding a whole number.
 */
public class LatencyReportTest extends SdkTestCase {
    private static final String MODEL = "model-1";
    private static final String PREDICT_PATH = LocalServer.predictPath(MODEL);
    private static final String PREDICTION = "{\"prediction_probability\":0.83,\"prediction_binary\":true}";

    @Test
    public void theReportRecordsTheTimeoutAndTheVersionOfTheRemoteConfigInEffect() throws Exception {
        remoteConfigIs("{\"version\":3,\"predict_timeout_ms\":250}");
        initializeAndAwaitRemoteConfig(sdk, TOKEN);
        sdk.start("checkout");

        sdk.predict(MODEL).get(5, TimeUnit.SECONDS);

        JSONObject recorded = latencyDataOfTheOnlyReport();
        assertEquals("250", recorded.get("predict_timeout_ms"));
        assertEquals("3", recorded.get("remote_config_version"));
        assertEquals(2, recorded.length());
    }

    @Test
    public void withNoRemoteConfigAndNoOptionTheReportRecordsTheDefaultTimeoutAndVersionZero() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, LocalServer.json(500, "{}"));
        sdk.initialize(TOKEN);
        sdk.start("checkout");

        sdk.predict(MODEL).get(5, TimeUnit.SECONDS);

        JSONObject recorded = latencyDataOfTheOnlyReport();
        assertEquals("500", recorded.get("predict_timeout_ms"));
        assertEquals("0", recorded.get("remote_config_version"));
    }

    @Test
    public void theReportRecordsATimeoutSetAsAnOption() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, LocalServer.json(500, "{}"));
        sdk.setPredictTimeout(3_000);
        sdk.initialize(TOKEN);
        sdk.start("checkout");

        sdk.predict(MODEL).get(5, TimeUnit.SECONDS);

        JSONObject recorded = latencyDataOfTheOnlyReport();
        assertEquals("3000", recorded.get("predict_timeout_ms"));
        assertEquals("0", recorded.get("remote_config_version"));
    }

    @Test
    public void aRemoteConfigThatSetsNoTimeoutIsRecordedBesideTheTimeoutSetAsAnOption() throws Exception {
        remoteConfigIs("{\"version\":7,\"max_buffer_size\":20}");
        sdk.setPredictTimeout(3_000);
        initializeAndAwaitRemoteConfig(sdk, TOKEN);
        sdk.start("checkout");

        sdk.predict(MODEL).get(5, TimeUnit.SECONDS);

        JSONObject recorded = latencyDataOfTheOnlyReport();
        assertEquals("3000", recorded.get("predict_timeout_ms"));
        assertEquals("7", recorded.get("remote_config_version"));
    }

    @Test
    public void theRecordedTimeoutIsTheClampedOneTheCallUsed() throws Exception {
        remoteConfigIs("{\"version\":3,\"predict_timeout_ms\":60000}");
        initializeAndAwaitRemoteConfig(sdk, TOKEN);
        sdk.start("checkout");

        sdk.predict(MODEL).get(5, TimeUnit.SECONDS);

        assertEquals("5000", latencyDataOfTheOnlyReport().get("predict_timeout_ms"));
    }

    @Test
    public void aReportBeforeTheRemoteConfigArrivesRecordsVersionZeroAndTheNextRecordsTheVersionReceived() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, LocalServer.delayed(800,
                LocalServer.json(200, "{\"version\":3,\"predict_timeout_ms\":250}")));
        sdk.setLogging(true);
        sdk.initialize(TOKEN);
        sdk.start("checkout");

        sdk.predict(MODEL).get(5, TimeUnit.SECONDS);
        server.awaitRequestsTo(LocalServer.LATENCY_PATH, 1, 5_000);
        awaitLogLines(REMOTE_CONFIG_RECEIVED, 1, 5_000);
        sdk.predict(MODEL).get(5, TimeUnit.SECONDS);

        List<RecordedRequest> reports = server.awaitRequestsTo(LocalServer.LATENCY_PATH, 2, 5_000);
        JSONObject before = bodyOf(reports.get(0)).getJSONObject("latency_data");
        JSONObject after = bodyOf(reports.get(1)).getJSONObject("latency_data");
        assertEquals("500", before.get("predict_timeout_ms"));
        assertEquals("0", before.get("remote_config_version"));
        assertEquals("250", after.get("predict_timeout_ms"));
        assertEquals("3", after.get("remote_config_version"));
    }

    @Test
    public void aRemoteConfigArrivingDuringACallChangesNeitherItsTimeoutNorWhatItsReportRecords() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, LocalServer.delayed(400,
                LocalServer.json(200, "{\"version\":3,\"predict_timeout_ms\":250}")));
        server.respondTo(PREDICT_PATH, LocalServer.delayed(1_500, LocalServer.json(200, PREDICTION)));
        sdk.setPredictTimeout(4_000);
        sdk.setLogging(true);
        sdk.initialize(TOKEN);
        sdk.start("checkout");

        // Starts under version 0 and the Option, and finishes after version 3 has arrived.
        PredictionResponse result = sdk.predict(MODEL).get(8, TimeUnit.SECONDS);

        assertEquals(1, linesStartingWith(REMOTE_CONFIG_RECEIVED).size());
        // It waited the 1500 ms, so the request was sent with the 4000 ms recorded, not 250 ms.
        assertTrue(result.getMessage(), result.isSuccess());
        JSONObject recorded = latencyDataOfTheOnlyReport();
        assertEquals("4000", recorded.get("predict_timeout_ms"));
        assertEquals("0", recorded.get("remote_config_version"));
    }

    @Test
    public void theReportAfterATimedOutPredictionRecordsBoth() throws Exception {
        remoteConfigIs("{\"version\":3,\"predict_timeout_ms\":250}");
        server.respondTo(PREDICT_PATH, LocalServer.unanswered());
        initializeAndAwaitRemoteConfig(sdk, TOKEN);
        sdk.start("checkout");

        PredictionResponse result = sdk.predict(MODEL).get(5, TimeUnit.SECONDS);

        assertEquals("timeout", result.getStatus());
        assertEquals("Request timed out after 250 milliseconds", result.getMessage());
        JSONObject recorded = latencyDataOfTheOnlyReport();
        assertEquals("250", recorded.get("predict_timeout_ms"));
        assertEquals("3", recorded.get("remote_config_version"));
    }

    @Test
    public void theReportAfterAFailedPredictionRecordsBoth() throws Exception {
        remoteConfigIs("{\"version\":3,\"predict_timeout_ms\":250}");
        server.respondTo(PREDICT_PATH, LocalServer.json(500, "{}"));
        initializeAndAwaitRemoteConfig(sdk, TOKEN);
        sdk.start("checkout");

        PredictionResponse result = sdk.predict(MODEL).get(5, TimeUnit.SECONDS);

        assertEquals("server_error", result.getStatus());
        JSONObject recorded = latencyDataOfTheOnlyReport();
        assertEquals("250", recorded.get("predict_timeout_ms"));
        assertEquals("3", recorded.get("remote_config_version"));
    }

    @Test
    public void theRestOfTheReportIsUnchanged() throws Exception {
        remoteConfigIs("{\"version\":3,\"predict_timeout_ms\":250}");
        initializeAndAwaitRemoteConfig(sdk, TOKEN);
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
        // The four above and latency_data.
        assertEquals(5, body.length());
    }

    @Test
    public void whenLatencyTrackingIsTurnedOffRemotelyNothingTheSdkSendsRecordsTheTwoValues() throws Exception {
        remoteConfigIs("{\"version\":3,\"predict_timeout_ms\":250,\"latency_tracking_enabled\":false}");
        initializeAndAwaitRemoteConfig(sdk, TOKEN);

        assertNothingSentRecordsTheTwoValues();
    }

    @Test
    public void whenLatencyTrackingIsTurnedOffInCodeNothingTheSdkSendsRecordsTheTwoValues() throws Exception {
        remoteConfigIs("{\"version\":3,\"predict_timeout_ms\":250}");
        sdk.calculateLatency(false);
        initializeAndAwaitRemoteConfig(sdk, TOKEN);

        assertNothingSentRecordsTheTwoValues();
    }

    /** Runs a session with a prediction and a flush, and checks every request it led to. */
    private void assertNothingSentRecordsTheTwoValues() throws Exception {
        sdk.start("checkout");
        sdk.predict(MODEL).get(5, TimeUnit.SECONDS);
        fillTheBufferAndReturnTheFirstEventFlushed();

        // A report, if one were sent, is handed to the background before predict completes.
        Thread.sleep(500);
        assertEquals(Collections.emptyList(), server.requestsTo(LocalServer.LATENCY_PATH));
        List<RecordedRequest> sent = server.requestsOtherThanRemoteConfig();
        // The prediction request and the flush of the events.
        assertEquals(2, sent.size());
        for (RecordedRequest request : sent) {
            String body = request.getBody().clone().readUtf8();
            assertFalse(body, body.contains("remote_config_version"));
            assertFalse(body, body.contains("predict_timeout_ms"));
        }
    }

    @Test
    public void theSessionStartEventRecordsNeither() throws Exception {
        remoteConfigIs("{\"version\":3,\"predict_timeout_ms\":250}");
        initializeAndAwaitRemoteConfig(sdk, TOKEN);
        sdk.start("checkout");

        JSONObject sessionStart = fillTheBufferAndReturnTheFirstEventFlushed();

        assertEquals("start_session", sessionStart.getString("type"));
        String sent = sessionStart.toString();
        assertFalse(sent, sent.contains("remote_config_version"));
        assertFalse(sent, sent.contains("predict_timeout_ms"));
    }

    /**
     * Lowers the max buffer size to 10 and tracks until the started session is flushed, then
     * returns the first event of that flush: the session start.
     */
    private JSONObject fillTheBufferAndReturnTheFirstEventFlushed() throws Exception {
        sdk.setMaxBufferSize(10);
        for (int i = 0; i < 9; i++) {
            sdk.track("checkout", tap("button-" + i));
        }
        return bodyOf(server.awaitRequestTo(LocalServer.EVENTS_PATH, 5_000))
                .getJSONArray("events").getJSONObject(0);
    }

    private JSONObject latencyDataOfTheOnlyReport() throws Exception {
        // A second report, if one were sent, is handed to the background as the first is.
        Thread.sleep(300);
        List<RecordedRequest> reports = server.awaitRequestsTo(LocalServer.LATENCY_PATH, 1, 5_000);
        assertEquals(1, reports.size());
        return bodyOf(reports.get(0)).getJSONObject("latency_data");
    }
}
