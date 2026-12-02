package one.moveo.androidlib;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.os.Build;

import org.junit.Test;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.RecordedRequest;

public class RemoteConfigFailureTest extends SdkTestCase {
    private static final String NO_RESPONSE = FETCH_FAILED + "no response from the network";
    private static final String REMOTE_CONFIG = "{\"version\":3,\"max_buffer_size\":20}";

    @Test
    public void aFetchThatFailsWithA5xxStatusIsRetriedOnceAfterTheRetryDelay() throws Exception {
        server.respondInTurnTo(LocalServer.REMOTE_CONFIG_PATH,
                LocalServer.json(503, "{}"), LocalServer.json(200, REMOTE_CONFIG));
        sdk.setLogging(true);

        sdk.initialize(TOKEN);
        server.awaitRequestTo(LocalServer.REMOTE_CONFIG_PATH, 5_000);
        long firstAt = System.nanoTime();
        List<RecordedRequest> fetches = server.awaitRequestsTo(LocalServer.REMOTE_CONFIG_PATH, 2, 5_000);
        long betweenMs = (System.nanoTime() - firstAt) / 1_000_000;

        assertTrue("retried after " + betweenMs + " ms, before the retry delay", betweenMs >= RETRY_DELAY_MS - 50);
        assertEquals(TOKEN, fetches.get(1).getHeader("Authorization"));
        awaitLogLines(REMOTE_CONFIG_RECEIVED, 1, 5_000);
        assertEquals(Collections.singletonList(FETCH_FAILED + "status 503"), linesStartingWith(FETCH_FAILED));
        assertEquals(20, eventsInFirstForcedFlush());
    }

    @Test
    public void aFetchWhoseConnectionIsDroppedIsRetriedOnce() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, LocalServer.droppedConnection());
        sdk.setLogging(true);

        sdk.initialize(TOKEN);

        // The requests are not counted: the platform's HTTP client may itself send a dropped
        // request again within one attempt.
        awaitLogLines(FETCH_FAILED, 2, 5_000);
        Thread.sleep(3 * RETRY_DELAY_MS);
        assertEquals(Arrays.asList(NO_RESPONSE, NO_RESPONSE), linesStartingWith(FETCH_FAILED));
    }

    @Test
    public void aRetryThatFailsIsNotRetriedAgain() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, LocalServer.json(500, "{}"));
        sdk.setLogging(true);

        sdk.initialize(TOKEN);

        awaitLogLines(FETCH_FAILED, 2, 5_000);
        Thread.sleep(3 * RETRY_DELAY_MS);
        assertEquals(2, server.requestsTo(LocalServer.REMOTE_CONFIG_PATH).size());
        assertEquals(Arrays.asList(FETCH_FAILED + "status 500", FETCH_FAILED + "status 500"),
                linesStartingWith(FETCH_FAILED));
    }

    @Test
    public void aRejectedTokenIsNotRetriedAndLeavesTheOptionsInEffect() throws Exception {
        assertNotRetriedAndOptionsKept(LocalServer.json(401, "{\"message\":\"Unauthorized\"}"), "status 401");
    }

    @Test
    public void a4xxStatusIsNotRetriedAndLeavesTheOptionsInEffect() throws Exception {
        assertNotRetriedAndOptionsKept(LocalServer.json(404, "{}"), "status 404");
    }

    @Test
    public void aStatusOtherThan200IsAFailureEvenWithARemoteConfigInTheBody() throws Exception {
        assertNotRetriedAndOptionsKept(LocalServer.json(201, REMOTE_CONFIG), "status 201");
    }

    @Test
    public void aBodyThatIsNotJsonIsNotRetriedAndLeavesTheOptionsInEffect() throws Exception {
        assertNotRetriedAndOptionsKept(LocalServer.json(200, "<html>gateway</html>"), "undecodable body");
    }

    @Test
    public void aBodyThatIsNotAJsonObjectIsNotRetriedAndLeavesTheOptionsInEffect() throws Exception {
        assertNotRetriedAndOptionsKept(LocalServer.json(200, "[{\"max_buffer_size\":20}]"), "undecodable body");
    }

    @Test
    public void anEmptyBodyIsNotRetriedAndLeavesTheOptionsInEffect() throws Exception {
        assertNotRetriedAndOptionsKept(new MockResponse().setResponseCode(200), "undecodable body");
    }

    @Test
    public void aFailedFetchLogsNothingWhileLoggingIsOff() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, LocalServer.json(500, "{}"));

        sdk.initialize(TOKEN);

        server.awaitRequestsTo(LocalServer.REMOTE_CONFIG_PATH, 2, 5_000);
        Thread.sleep(200);
        assertEquals(Collections.emptyList(), logLines(MoveoOne.TAG));
    }

    @Test
    public void aRetryThatIsDueAfterTheTokenHasChangedMakesNoRequest() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, request ->
                "token-a".equals(request.getHeader("Authorization"))
                        ? LocalServer.json(503, "{}")
                        : LocalServer.json(200, REMOTE_CONFIG));
        sdk.setLogging(true);
        sdk.initialize("token-a");
        awaitLogLines(FETCH_FAILED, 1, 5_000);

        initializeAndAwaitRemoteConfig(sdk, "token-b");
        Thread.sleep(3 * RETRY_DELAY_MS);

        int forPreviousToken = 0;
        for (RecordedRequest fetch : server.requestsTo(LocalServer.REMOTE_CONFIG_PATH)) {
            if ("token-a".equals(fetch.getHeader("Authorization"))) {
                forPreviousToken++;
            }
        }
        assertEquals(1, forPreviousToken);
        assertEquals(20, eventsInFirstForcedFlush());
    }

    @Test
    public void aRetryThatIsDueAfterRemoteValuesArrivedForTheTokenMakesNoRequest() throws Exception {
        // Long enough for a second initialize to fetch successfully during the wait.
        long retryDelayMs = 1_500;
        sdk = newSdk(retryDelayMs);
        server.respondInTurnTo(LocalServer.REMOTE_CONFIG_PATH,
                LocalServer.json(503, "{}"), LocalServer.json(200, REMOTE_CONFIG));
        sdk.setLogging(true);
        sdk.initialize(TOKEN);
        awaitLogLines(FETCH_FAILED, 1, 5_000);

        initializeAndAwaitRemoteConfig(sdk, TOKEN);
        Thread.sleep(2 * retryDelayMs);

        assertEquals(2, server.requestsTo(LocalServer.REMOTE_CONFIG_PATH).size());
        assertEquals(20, eventsInFirstForcedFlush());
    }

    @Test
    public void trackingAndPredictDoNotWaitForTheRetryAndItsThreadDoesNotKeepTheProcessAlive() throws Exception {
        long retryDelayMs = 3_000;
        sdk = newSdk(retryDelayMs);
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, LocalServer.json(503, "{}"));
        sdk.setLogging(true);
        sdk.setMaxBufferSize(10);
        sdk.initialize(TOKEN);
        awaitLogLines(FETCH_FAILED, 1, 5_000);

        long startedAt = System.nanoTime();
        assertEquals(10, eventsInFirstForcedFlush());
        assertEquals("Request timed out after 500 milliseconds", predictTimeoutMessage());
        long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;

        assertTrue("took " + elapsedMs + " ms, as long as the retry delay", elapsedMs < retryDelayMs);
        assertEquals(1, server.requestsTo(LocalServer.REMOTE_CONFIG_PATH).size());
        // Only threads that are not daemons keep a process alive.
        int waiting = 0;
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (thread.getName().equals("MoveoOneRemoteConfig") && thread.isAlive()) {
                waiting++;
                assertTrue("the thread waiting for the retry is not a daemon", thread.isDaemon());
            }
        }
        assertTrue("no thread is waiting for the retry", waiting >= 1);
    }

    // Waits out the full 10 seconds, so it runs once; the time limit does not depend on the Android version.
    @Test
    @Config(sdk = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    public void aFetchGivesUpAfter10SecondsWaitingForDataAndIsRetriedAsATimeout() throws Exception {
        server.respondInTurnTo(LocalServer.REMOTE_CONFIG_PATH,
                LocalServer.unanswered(), LocalServer.json(200, REMOTE_CONFIG));
        sdk.setLogging(true);

        long startedAt = System.nanoTime();
        sdk.initialize(TOKEN);
        awaitLogLines(FETCH_FAILED, 1, 15_000);
        long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;

        assertTrue("gave up after " + elapsedMs + " ms, before the 10 s limit", elapsedMs >= 10_000);
        assertTrue("gave up after " + elapsedMs + " ms, long after the 10 s limit", elapsedMs < 12_000);
        assertEquals(Collections.singletonList(NO_RESPONSE), linesStartingWith(FETCH_FAILED));
        awaitLogLines(REMOTE_CONFIG_RECEIVED, 1, 5_000);
        assertEquals(2, server.requestsTo(LocalServer.REMOTE_CONFIG_PATH).size());
    }

    // Waits out the full 10 seconds, so it runs once; the time limit does not depend on the Android version.
    @Test
    @Config(sdk = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    public void aFetchGivesUpAfter10SecondsWaitingToConnect() throws Exception {
        try (UnconnectableServer eventService = UnconnectableServer.open()) {
            assumeTrue("this machine refuses connections instead of leaving them waiting",
                    eventService != null);
            // Longer than the test, so that only the first attempt is seen.
            MoveoOne unreachable = newSdk(eventService.baseUrl() + LocalServer.EVENTS_PATH,
                    server.dolphinBaseUrl(), 60_000);
            unreachable.setLogging(true);

            long startedAt = System.nanoTime();
            unreachable.initialize(TOKEN);
            awaitLogLines(FETCH_FAILED, 1, 15_000);
            long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;

            assertEquals(Collections.singletonList(NO_RESPONSE), linesStartingWith(FETCH_FAILED));
            assertTrue("gave up after " + elapsedMs + " ms, long after the 10 s limit", elapsedMs < 12_000);
            assumeTrue("this machine itself gave up connecting after " + elapsedMs
                    + " ms, before the SDK's 10 s limit could be seen", elapsedMs >= 10_000);
        }
    }

    @Test
    public void anEventServiceThatCannotBeReachedIsRetriedOnceAndNothingReachesTheCaller() throws Exception {
        // Nothing listens at this address once the server is shut down.
        LocalServer gone = new LocalServer();
        gone.start();
        String endpoint = gone.eventServiceEndpoint();
        gone.shutdown();
        MoveoOne offline = newSdk(endpoint, server.dolphinBaseUrl(), RETRY_DELAY_MS);
        offline.setLogging(true);

        offline.initialize(TOKEN);

        awaitLogLines(FETCH_FAILED, 2, 5_000);
        Thread.sleep(3 * RETRY_DELAY_MS);
        assertEquals(Arrays.asList(NO_RESPONSE, NO_RESPONSE), linesStartingWith(FETCH_FAILED));
    }

    /**
     * Shows that a fetch answered with {@code response} is logged as {@code failure}, is not
     * tried again, and leaves the Options in effect with the SDK working as before.
     */
    private void assertNotRetriedAndOptionsKept(MockResponse response, String failure) throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, response);
        sdk.setLogging(true);
        sdk.setMaxBufferSize(40);
        sdk.setPredictTimeout(150);

        sdk.initialize(TOKEN);

        awaitLogLines(FETCH_FAILED, 1, 5_000);
        Thread.sleep(3 * RETRY_DELAY_MS);
        assertEquals(1, server.requestsTo(LocalServer.REMOTE_CONFIG_PATH).size());
        assertEquals(Collections.singletonList(FETCH_FAILED + failure), linesStartingWith(FETCH_FAILED));
        assertEquals("Request timed out after 150 milliseconds", predictTimeoutMessage());
        assertEquals(40, eventsInFirstForcedFlush());
    }
}
