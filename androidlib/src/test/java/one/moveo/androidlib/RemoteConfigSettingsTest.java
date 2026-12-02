package one.moveo.androidlib;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * The flush interval, logging and latency tracking: for each, the Remote Config value if set,
 * otherwise the value set in code, otherwise the default.
 */
public class RemoteConfigSettingsTest extends SdkTestCase {
    private static final String MODEL = "model-1";
    private static final String PREDICT_PATH = LocalServer.predictPath(MODEL);

    // Flush interval

    @Test
    public void aRemoteFlushIntervalIsUsedInPreferenceToTheOneSetInCodeAndNeedNotBeWholeSeconds() throws Exception {
        remoteConfigIs("{\"version\":3,\"flush_interval_ms\":1500}");
        sdk.setFlushInterval(60);
        initializeAndAwaitRemoteConfig(sdk, TOKEN);

        long elapsedMs = msFromStartToFirstFlush();

        assertTrue("flushed after " + elapsedMs + " ms, before the 1500 ms interval", elapsedMs >= 1_400);
        assertTrue("flushed after " + elapsedMs + " ms, long after the 1500 ms interval", elapsedMs < 2_000);
    }

    @Test
    public void aFlushIntervalMissingFromTheRemoteConfigLeavesTheOneSetInCodeInEffect() throws Exception {
        remoteConfigIs("{\"version\":3,\"max_buffer_size\":20,\"logging_enabled\":true}");
        sdk.setFlushInterval(1);
        initializeAndAwaitRemoteConfig(sdk, TOKEN);

        long elapsedMs = msFromStartToFirstFlush();

        assertTrue("flushed after " + elapsedMs + " ms, before the 1 s interval", elapsedMs >= 900);
        assertTrue("flushed after " + elapsedMs + " ms, long after the 1 s interval", elapsedMs < 1_600);
    }

    @Test
    public void aRemoteFlushIntervalThatArrivesMidSessionAppliesFromTheNextTimeTheTimerIsScheduled() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, LocalServer.delayed(500,
                LocalServer.json(200, "{\"version\":3,\"flush_interval_ms\":1000}")));
        sdk.setFlushInterval(2);
        sdk.setLogging(true);
        sdk.initialize(TOKEN);

        // Scheduled before the fetch returns, under the value set in code, and left to fire.
        long firstMs = msFromStartToFirstFlush();
        awaitLogLines(REMOTE_CONFIG_RECEIVED, 1, 5_000);
        long trackedAt = System.nanoTime();
        sdk.track("checkout", tap("pay"));
        server.awaitRequestsTo(LocalServer.EVENTS_PATH, 2, 8_000);
        long secondMs = (System.nanoTime() - trackedAt) / 1_000_000;

        assertTrue("first flush after " + firstMs + " ms, before the 2 s set in code", firstMs >= 1_900);
        assertTrue("second flush after " + secondMs + " ms, before the remote 1000 ms", secondMs >= 900);
        assertTrue("second flush after " + secondMs + " ms, not under the remote 1000 ms", secondMs < 1_700);
    }

    @Test
    public void aReceivedFlushIntervalIsClampedAtEachLimitAndOnePastIt() throws Exception {
        assertEquals("flush interval: 1000 ms (Remote Config)", flushIntervalAfterReceiving("999"));
        assertEquals("flush interval: 1000 ms (Remote Config)", flushIntervalAfterReceiving("1000"));
        assertEquals("flush interval: 1001 ms (Remote Config)", flushIntervalAfterReceiving("1001"));
        assertEquals("flush interval: 299999 ms (Remote Config)", flushIntervalAfterReceiving("299999"));
        assertEquals("flush interval: 300000 ms (Remote Config)", flushIntervalAfterReceiving("300000"));
        assertEquals("flush interval: 300000 ms (Remote Config)", flushIntervalAfterReceiving("300001"));
        assertEquals("flush interval: 1000 ms (Remote Config)", flushIntervalAfterReceiving("-5"));
        assertEquals("flush interval: 300000 ms (Remote Config)", flushIntervalAfterReceiving("3000000000"));
    }

    @Test
    public void aReceivedFlushIntervalBelowTheLowerLimitFlushesAfterOneSecond() throws Exception {
        remoteConfigIs("{\"version\":3,\"flush_interval_ms\":1}");
        initializeAndAwaitRemoteConfig(sdk, TOKEN);

        long elapsedMs = msFromStartToFirstFlush();

        assertTrue("flushed after " + elapsedMs + " ms, before the 1000 ms lower limit", elapsedMs >= 900);
        assertTrue("flushed after " + elapsedMs + " ms, long after the 1000 ms lower limit", elapsedMs < 1_600);
    }

    @Test
    public void aFlushIntervalSetInCodeIsNotClamped() throws Exception {
        sdk.setLogging(true);
        sdk.setFlushInterval(400);
        assertEquals("flush interval: 400000 ms (Option)", lastLineStartingWith("flush interval: "));

        sdk.setFlushInterval(0);
        long elapsedMs = msFromStartToFirstFlush();

        assertTrue("flushed after " + elapsedMs + " ms, not at once", elapsedMs < 700);
    }

    // Logging

    @Test
    public void loggingTurnedOnRemotelyLogsAsIfTurnedOnInCodeFromTheMomentTheResponseArrives() throws Exception {
        remoteConfigIs("{\"version\":3,\"logging_enabled\":true}");
        sdk.setLogging(false);

        sdk.initialize(TOKEN);
        awaitLogLines(REMOTE_CONFIG_RECEIVED, 1, 5_000);
        sdk.start("checkout");
        sdk.predict(MODEL).get(5, TimeUnit.SECONDS);

        List<String> sdkLines = logLines(MoveoOne.TAG);
        // Logging was off, as in code, until the response arrived.
        assertFalse(sdkLines.toString(), sdkLines.contains("Initialized"));
        assertTrue(sdkLines.toString(), sdkLines.contains("logging: on (Remote Config)"));
        assertTrue(sdkLines.toString(), sdkLines.contains("start"));
        List<String> httpLines = logLines(HTTP_LOG_TAG);
        assertTrue(httpLines.toString(), httpLines.contains(
                "Attempting prediction request for model: model-1 with 1 events"));
    }

    @Test
    public void loggingTurnedOffRemotelyStopsTheLogEvenThoughItIsTurnedOnInCode() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, LocalServer.delayed(400,
                LocalServer.json(200, "{\"version\":3,\"logging_enabled\":false}")));
        sdk.setLogging(true);
        sdk.initialize(TOKEN);
        // Until the fetch returns, logging follows the value set in code.
        assertTrue(logLines(MoveoOne.TAG).toString(), logLines(MoveoOne.TAG).contains("Initialized"));
        awaitTheLogToStop();
        List<String> sdkLinesBefore = logLines(MoveoOne.TAG);
        List<String> httpLinesBefore = logLines(HTTP_LOG_TAG);

        sdk.setLogging(true);
        aSessionWithEventsAFlushAPredictionAndAFailedRequest();

        assertEquals(sdkLinesBefore, logLines(MoveoOne.TAG));
        assertEquals(httpLinesBefore, logLines(HTTP_LOG_TAG));
    }

    @Test
    public void withLoggingOffAndNothingSetRemotelyAWholeSessionPrintsNothing() throws Exception {
        remoteConfigIs("{\"version\":0}");
        sdk.initialize(TOKEN);
        server.awaitRequestTo(LocalServer.REMOTE_CONFIG_PATH, 5_000);

        aSessionWithEventsAFlushAPredictionAndAFailedRequest();

        assertEquals(Collections.emptyList(), logLines(MoveoOne.TAG));
        assertEquals(Collections.emptyList(), logLines(HTTP_LOG_TAG));
    }

    @Test
    public void withLoggingOnTheSameSessionPrintsItsRequestBodiesAndFailuresUnderTheSameTags() throws Exception {
        sdk.setLogging(true);
        sdk.initialize(TOKEN);

        aSessionWithEventsAFlushAPredictionAndAFailedRequest();

        List<String> sdkLines = logLines(MoveoOne.TAG);
        assertTrue(sdkLines.toString(), sdkLines.contains("flushing"));
        List<String> httpLines = logLines(HTTP_LOG_TAG);
        assertTrue(httpLines.toString(), anyStartsWith(httpLines, "Request body: {\"events\":["));
        assertTrue(httpLines.toString(), anyStartsWith(httpLines, "Prediction request body: {\"events\":["));
        assertTrue(httpLines.toString(), httpLines.contains("Request failed, attempt 3 of 3"));
        assertTrue(httpLines.toString(), httpLines.contains("Prediction request failed"));
    }

    @Test
    public void thePublicHttpHelperPrintsOnlyWhileLoggingIsOnForTheSharedInstance() throws Exception {
        List<MoveoOneEntity> noEvents = Collections.emptyList();

        Util.performPostRequest(server.eventServiceEndpoint(), noEvents, TOKEN);
        assertEquals(Collections.emptyList(), logLines(HTTP_LOG_TAG));

        MoveoOne.getInstance().setLogging(true);
        try {
            Util.performPostRequest(server.eventServiceEndpoint(), noEvents, TOKEN);
        } finally {
            MoveoOne.getInstance().setLogging(false);
        }
        assertTrue(logLines(HTTP_LOG_TAG).toString(),
                logLines(HTTP_LOG_TAG).contains("Request body: {\"events\":[]}"));
    }

    // Latency tracking

    @Test
    public void latencyTrackingTurnedOffRemotelySendsNoReportEvenThoughItIsTurnedOnInCode() throws Exception {
        remoteConfigIs("{\"version\":3,\"latency_tracking_enabled\":false}");
        sdk.calculateLatency(true);
        initializeAndAwaitRemoteConfig(sdk, TOKEN);
        sdk.start("checkout");

        sdk.predict(MODEL).get(5, TimeUnit.SECONDS);

        // A report, if one were sent, is handed to the background before predict completes.
        Thread.sleep(500);
        assertEquals(Collections.emptyList(), server.requestsTo(LocalServer.LATENCY_PATH));
    }

    @Test
    public void latencyTrackingTurnedOnRemotelySendsAReportEvenThoughItIsTurnedOffInCode() throws Exception {
        remoteConfigIs("{\"version\":3,\"latency_tracking_enabled\":true}");
        sdk.calculateLatency(false);
        initializeAndAwaitRemoteConfig(sdk, TOKEN);
        sdk.start("checkout");

        sdk.predict(MODEL).get(5, TimeUnit.SECONDS);

        server.awaitRequestTo(LocalServer.LATENCY_PATH, 5_000);
    }

    @Test
    public void latencyTrackingMissingFromTheRemoteConfigLeavesTheValueSetInCodeInEffect() throws Exception {
        remoteConfigIs("{\"version\":3,\"flush_interval_ms\":5000}");
        sdk.calculateLatency(false);
        initializeAndAwaitRemoteConfig(sdk, TOKEN);
        sdk.start("checkout");

        sdk.predict(MODEL).get(5, TimeUnit.SECONDS);

        Thread.sleep(500);
        assertEquals(Collections.emptyList(), server.requestsTo(LocalServer.LATENCY_PATH));
    }

    @Test
    public void latencyTrackingTurnedOffRemotelyMidSessionAppliesToTheNextPredict() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, LocalServer.delayed(800,
                LocalServer.json(200, "{\"version\":3,\"latency_tracking_enabled\":false}")));
        sdk.setLogging(true);
        sdk.initialize(TOKEN);
        sdk.start("checkout");

        // Before the fetch returns, latency tracking follows the default: on.
        sdk.predict(MODEL).get(5, TimeUnit.SECONDS);
        server.awaitRequestTo(LocalServer.LATENCY_PATH, 5_000);
        awaitLogLines(REMOTE_CONFIG_RECEIVED, 1, 5_000);
        sdk.predict(MODEL).get(5, TimeUnit.SECONDS);

        Thread.sleep(500);
        assertEquals(1, server.requestsTo(LocalServer.LATENCY_PATH).size());
    }

    @Test
    public void theSettingIsReadWhenThePredictCallFinishesNotWhenItStarts() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, LocalServer.delayed(400,
                LocalServer.json(200, "{\"version\":3,\"latency_tracking_enabled\":false}")));
        server.respondTo(PREDICT_PATH, LocalServer.delayed(1_500, LocalServer.json(200, "{}")));
        sdk.setPredictTimeout(4_000);
        sdk.setLogging(true);
        sdk.initialize(TOKEN);
        sdk.start("checkout");

        // Starts while latency tracking is on, and finishes after it was turned off.
        sdk.predict(MODEL).get(8, TimeUnit.SECONDS);

        assertEquals(1, linesStartingWith(REMOTE_CONFIG_RECEIVED).size());
        Thread.sleep(500);
        assertEquals(Collections.emptyList(), server.requestsTo(LocalServer.LATENCY_PATH));
    }

    // Each setting on its own

    @Test
    public void withNothingSetAnywhereTheThreeSettingsFollowTheirDefaults() {
        // Not from newSdk, which sets a flush interval of its own.
        MoveoOne untouched = new MoveoOne(server.eventServiceEndpoint(), server.dolphinBaseUrl());
        try {
            // Nothing is logged about an Option while logging is off, which is the default.
            untouched.setPredictTimeout(500);
            assertEquals(Collections.emptyList(), logLines(MoveoOne.TAG));

            untouched.setLogging(true);

            List<String> lines = logLines(MoveoOne.TAG);
            assertEquals(
                    Arrays.asList(
                            "flush interval: 10000 ms (default)",
                            "logging: on (Option)",
                            "latency tracking: on (default)"),
                    lines.subList(2, EFFECTIVE_VALUES));
        } finally {
            untouched.setLogging(false);
        }
    }

    @Test
    public void eachOfTheThreeSettingsTakesTheRemoteValueTheValueSetInCodeOrTheDefaultOnItsOwn() throws Exception {
        MoveoOne flushRemote = newSdk(RETRY_DELAY_MS);
        flushRemote.calculateLatency(false);
        assertEquals(
                Arrays.asList(
                        "flush interval: 2500 ms (Remote Config)",
                        "logging: on (Option)",
                        "latency tracking: off (Option)"),
                theThreeSettingsAfterReceiving(flushRemote, "{\"version\":3,\"flush_interval_ms\":2500}"));

        MoveoOne latencyRemote = newSdk(RETRY_DELAY_MS);
        latencyRemote.setFlushInterval(7);
        latencyRemote.calculateLatency(true);
        assertEquals(
                Arrays.asList(
                        "flush interval: 7000 ms (Option)",
                        "logging: on (Option)",
                        "latency tracking: off (Remote Config)"),
                theThreeSettingsAfterReceiving(latencyRemote, "{\"version\":3,\"latency_tracking_enabled\":false}"));

        MoveoOne loggingRemote = newSdk(RETRY_DELAY_MS);
        loggingRemote.setFlushInterval(7);
        assertEquals(
                Arrays.asList(
                        "flush interval: 7000 ms (Option)",
                        "logging: on (Remote Config)",
                        "latency tracking: on (default)"),
                theThreeSettingsAfterReceiving(loggingRemote, "{\"version\":3,\"logging_enabled\":true}"));
    }

    // Wrongly typed values

    @Test
    public void aWronglyTypedValueIsIgnoredForThatSettingWithoutDiscardingTheRest() throws Exception {
        MoveoOne first = newSdk(RETRY_DELAY_MS);
        first.setFlushInterval(7);
        first.calculateLatency(false);
        assertEquals(
                Arrays.asList(
                        "predict timeout: 500 ms (default)",
                        "max buffer size: 20 events (Remote Config)",
                        "flush interval: 7000 ms (Option)",
                        "logging: on (Option)",
                        "latency tracking: off (Option)"),
                effectiveValuesAfterReceiving(first, "{\"version\":3,\"flush_interval_ms\":1500.5,"
                        + "\"logging_enabled\":0,\"latency_tracking_enabled\":\"true\",\"max_buffer_size\":20}"));

        MoveoOne second = newSdk(RETRY_DELAY_MS);
        second.setFlushInterval(7);
        assertEquals(
                Arrays.asList(
                        "predict timeout: 250 ms (Remote Config)",
                        "max buffer size: 500 events (default)",
                        "flush interval: 7000 ms (Option)",
                        "logging: on (Option)",
                        "latency tracking: on (default)"),
                effectiveValuesAfterReceiving(second, "{\"version\":3,\"flush_interval_ms\":\"1500\","
                        + "\"logging_enabled\":\"false\",\"latency_tracking_enabled\":1,\"predict_timeout_ms\":250}"));

        MoveoOne third = newSdk(RETRY_DELAY_MS);
        assertEquals(
                Arrays.asList(
                        "predict timeout: 500 ms (default)",
                        "max buffer size: 500 events (default)",
                        "flush interval: 1500 ms (Remote Config)",
                        "logging: on (Option)",
                        "latency tracking: off (Remote Config)"),
                effectiveValuesAfterReceiving(third, "{\"version\":3,\"flush_interval_ms\":1500,"
                        + "\"logging_enabled\":null,\"latency_tracking_enabled\":false,\"predict_timeout_ms\":true}"));
    }

    @Test
    public void theNumberZeroForLoggingDoesNotTurnTheLogOff() throws Exception {
        remoteConfigIs("{\"version\":3,\"logging_enabled\":0}");
        initializeAndAwaitRemoteConfig(sdk, TOKEN);
        int loggedBefore = logLines(MoveoOne.TAG).size();

        sdk.start("checkout");

        assertTrue(logLines(MoveoOne.TAG).size() > loggedBefore);
    }

    // Helpers

    /** Starts a session, which schedules the flush timer, and returns how long the flush took. */
    private long msFromStartToFirstFlush() throws InterruptedException {
        long startedAt = System.nanoTime();
        sdk.start("checkout");
        server.awaitRequestTo(LocalServer.EVENTS_PATH, 8_000);
        return (System.nanoTime() - startedAt) / 1_000_000;
    }

    private String flushIntervalAfterReceiving(String flushIntervalMs) throws InterruptedException {
        return effectiveValuesAfterReceiving("{\"version\":3,\"flush_interval_ms\":" + flushIntervalMs + "}").get(2);
    }

    private List<String> theThreeSettingsAfterReceiving(MoveoOne prepared, String body) throws InterruptedException {
        return effectiveValuesAfterReceiving(prepared, body).subList(2, EFFECTIVE_VALUES);
    }

    private static String lastLineStartingWith(String prefix) {
        List<String> matching = linesStartingWith(prefix);
        return matching.get(matching.size() - 1);
    }

    private static boolean anyStartsWith(List<String> lines, String prefix) {
        for (String line : lines) {
            if (line.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** Waits until a call that logs when logging is on, and does nothing else, logs nothing. */
    private void awaitTheLogToStop() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (true) {
            int before = logLines(MoveoOne.TAG).size();
            sdk.updateSessionMetadata(new HashMap<>());
            if (logLines(MoveoOne.TAG).size() == before) {
                return;
            }
            if (System.nanoTime() >= deadline) {
                throw new AssertionError("The SDK was still logging after 5 s: " + logLines(MoveoOne.TAG));
            }
            Thread.sleep(10);
        }
    }

    /**
     * Runs a session in which the SDK does everything it logs about: events, a forced flush that
     * the Event Service refuses three times, a prediction whose connection is dropped, and its
     * latency report. Returns once all of it has been sent and had time to be logged.
     */
    private void aSessionWithEventsAFlushAPredictionAndAFailedRequest() throws Exception {
        server.respondTo(LocalServer.EVENTS_PATH, LocalServer.json(500, "{\"error\":\"refused\"}"));
        server.respondTo(PREDICT_PATH, LocalServer.droppedConnection());
        sdk.setMaxBufferSize(10);
        sdk.start("checkout");
        sdk.track("checkout", tap("first"));
        assertEquals("network_error", sdk.predict(MODEL).get(5, TimeUnit.SECONDS).getStatus());
        for (int i = 0; i < 8; i++) {
            sdk.tick(tap("button-" + i));
        }
        server.awaitRequestsTo(LocalServer.EVENTS_PATH, 3, 5_000);
        server.awaitRequestTo(LocalServer.LATENCY_PATH, 5_000);
        Thread.sleep(300);
    }
}
