package one.moveo.androidlib;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.net.CacheRequest;
import java.net.CacheResponse;
import java.net.ResponseCache;
import java.net.URI;
import java.net.URLConnection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import okhttp3.mockwebserver.MockResponse;

import okhttp3.mockwebserver.RecordedRequest;

public class RemoteConfigFetchTest extends SdkTestCase {

    @Test
    public void initializeAsksTheEventServiceForTheRemoteConfigOfTheToken() throws Exception {
        sdk.initialize(TOKEN);

        RecordedRequest request = server.awaitRequestTo(LocalServer.REMOTE_CONFIG_PATH, 5_000);

        assertEquals("GET", request.getMethod());
        assertEquals(TOKEN, request.getHeader("Authorization"));
        assertEquals("android", request.getRequestUrl().queryParameter("platform"));
        // Its value is LibraryVersionTest's concern.
        assertTrue(request.getRequestUrl().queryParameterNames().contains("lib_version"));
        assertEquals(2, request.getRequestUrl().querySize());
    }

    @Test
    public void initializeWithAnEmptyTokenStartsNoRequest() throws Exception {
        sdk.initialize("");

        Thread.sleep(300);
        assertEquals(Collections.emptyList(), server.requests());
    }

    @Test
    public void initializeReturnsBeforeTheResponseArrives() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH,
                LocalServer.delayed(1_000, LocalServer.json(200, "{\"version\":1}")));

        long startedAt = System.nanoTime();
        sdk.initialize(TOKEN);
        long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;

        assertTrue("initialize took " + elapsedMs + " ms", elapsedMs < 500);
        server.awaitRequestTo(LocalServer.REMOTE_CONFIG_PATH, 5_000);
    }

    @Test
    public void theRequestNeitherReadsFromNorWritesToAnHttpResponseCacheInstalledByTheApp() throws Exception {
        List<URI> consulted = new CopyOnWriteArrayList<>();
        ResponseCache installedBefore = ResponseCache.getDefault();
        ResponseCache.setDefault(new ResponseCache() {
            @Override
            public CacheResponse get(URI uri, String method, Map<String, List<String>> headers) {
                record(uri);
                return null;
            }

            @Override
            public CacheRequest put(URI uri, URLConnection connection) {
                record(uri);
                return null;
            }

            private void record(URI uri) {
                // Only this test's requests; a cache is installed for the whole process.
                if (server.eventServiceEndpoint().startsWith("http://" + uri.getAuthority() + "/")) {
                    consulted.add(uri);
                }
            }
        });
        try {
            sdk.initialize(TOKEN);
            server.awaitRequestTo(LocalServer.REMOTE_CONFIG_PATH, 5_000);
            // Time for the response to be read, which is when a cache would be offered it.
            Thread.sleep(300);
        } finally {
            ResponseCache.setDefault(installedBefore);
        }

        assertEquals(Collections.emptyList(), consulted);
    }

    @Test
    public void aRedirectInTheResponseIsNotFollowed() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, new MockResponse()
                .setResponseCode(302)
                .setHeader("Location", "/elsewhere"));

        sdk.initialize(TOKEN);
        server.awaitRequestTo(LocalServer.REMOTE_CONFIG_PATH, 5_000);

        Thread.sleep(300);
        assertEquals(Collections.emptyList(), server.requestsTo("/elsewhere"));
    }

    @Test
    public void aFetchThatIsStillWaitingDoesNotDelayAFlush() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, LocalServer.unanswered());
        sdk.initialize(TOKEN);
        server.awaitRequestTo(LocalServer.REMOTE_CONFIG_PATH, 5_000);
        sdk.setMaxBufferSize(10);

        sdk.start("checkout");
        for (int i = 0; i < 9; i++) {
            sdk.track("checkout", tap("button-" + i));
        }

        RecordedRequest flush = server.awaitRequestTo(LocalServer.EVENTS_PATH, 2_000);
        assertEquals(10, bodyOf(flush).getJSONArray("events").length());
    }

    @Test
    public void predictDoesNotWaitForTheFetchAndUsesTheDefaultMeanwhile() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, LocalServer.unanswered());
        server.respondTo(LocalServer.predictPath("model-1"), LocalServer.unanswered());
        sdk.initialize(TOKEN);
        server.awaitRequestTo(LocalServer.REMOTE_CONFIG_PATH, 5_000);
        sdk.start("checkout");

        PredictionResponse result = sdk.predict("model-1").get(3, TimeUnit.SECONDS);

        assertEquals("Request timed out after 500 milliseconds", result.getMessage());
    }

    @Test
    public void initializeAgainWithTheSameTokenAfterASuccessStartsNoRequestAndKeepsTheValues() throws Exception {
        remoteConfigIs("{\"version\":3,\"max_buffer_size\":20}");
        initializeAndAwaitRemoteConfig(sdk, TOKEN);

        sdk.initialize(TOKEN);
        sdk.initialize(TOKEN);

        Thread.sleep(300);
        assertEquals(1, server.requestsTo(LocalServer.REMOTE_CONFIG_PATH).size());
        assertEquals(20, eventsInFirstForcedFlush());
    }

    @Test
    public void initializeAgainWithTheSameTokenAfterAFailureStartsOneNewRequestWithItsOwnRetry() throws Exception {
        server.respondInTurnTo(LocalServer.REMOTE_CONFIG_PATH,
                LocalServer.json(404, "{}"),
                LocalServer.json(503, "{}"),
                LocalServer.json(200, "{\"version\":3,\"max_buffer_size\":20}"));
        sdk.setLogging(true);
        sdk.initialize(TOKEN);
        awaitLogLines(FETCH_FAILED, 1, 5_000);
        // A 404 is not retried, so the first initialize is over.
        Thread.sleep(2 * RETRY_DELAY_MS);
        assertEquals(1, server.requestsTo(LocalServer.REMOTE_CONFIG_PATH).size());

        sdk.initialize(TOKEN);

        awaitLogLines(REMOTE_CONFIG_RECEIVED, 1, 5_000);
        assertEquals(3, server.requestsTo(LocalServer.REMOTE_CONFIG_PATH).size());
        assertEquals(20, eventsInFirstForcedFlush());
    }

    @Test
    public void aRepeatedInitializeBeforeTheFirstResponseLeadsToTheSameValues() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, LocalServer.delayed(400,
                LocalServer.json(200, "{\"version\":3,\"max_buffer_size\":20}")));
        sdk.setLogging(true);

        sdk.initialize(TOKEN);
        sdk.initialize(TOKEN);

        // A second request may have been started, since nothing was held yet; either way the
        // same values are in effect.
        awaitLogLines(REMOTE_CONFIG_RECEIVED, 1, 5_000);
        Thread.sleep(300);
        int fetches = server.requestsTo(LocalServer.REMOTE_CONFIG_PATH).size();
        assertTrue(fetches + " requests", fetches == 1 || fetches == 2);
        // The default was logged once, when logging was turned on.
        assertEquals(Arrays.asList("max buffer size: 500 events (default)", "max buffer size: 20 events (Remote Config)"),
                new ArrayList<>(new LinkedHashSet<>(linesStartingWith("max buffer size: "))));
        assertEquals(20, eventsInFirstForcedFlush());
    }

    @Test
    public void initializeWithADifferentTokenDropsTheRemoteValuesAtOnceAndFetchesForTheNewToken() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, request ->
                "token-a".equals(request.getHeader("Authorization"))
                        ? LocalServer.json(200, "{\"version\":3,\"max_buffer_size\":20}")
                        : LocalServer.unanswered());
        sdk.setMaxBufferSize(40);
        initializeAndAwaitRemoteConfig(sdk, "token-a");

        sdk.initialize("token-b");

        List<RecordedRequest> fetches = server.awaitRequestsTo(LocalServer.REMOTE_CONFIG_PATH, 2, 5_000);
        assertEquals("token-b", fetches.get(1).getHeader("Authorization"));
        // The Option is back in effect although nothing has arrived for the new Token.
        assertEquals(40, eventsInFirstForcedFlush());
        assertEquals("token-b",
                server.requestsTo(LocalServer.EVENTS_PATH).get(0).getHeader("Authorization"));
    }

    @Test
    public void theRemoteValuesOfTheNewTokenReplaceThoseOfThePreviousOne() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, request ->
                "token-a".equals(request.getHeader("Authorization"))
                        ? LocalServer.json(200, "{\"version\":3,\"max_buffer_size\":20,\"predict_timeout_ms\":150}")
                        : LocalServer.json(200, "{\"version\":8,\"max_buffer_size\":30}"));
        initializeAndAwaitRemoteConfig(sdk, "token-a");

        initializeAndAwaitRemoteConfig(sdk, "token-b");

        // Replaced as a whole: the previous Token's predict timeout is gone too.
        assertEquals("Request timed out after 500 milliseconds", predictTimeoutMessage());
        assertEquals(30, eventsInFirstForcedFlush());
    }

    @Test
    public void aLateResponseForThePreviousTokenIsDiscarded() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, request ->
                "token-a".equals(request.getHeader("Authorization"))
                        ? LocalServer.delayed(600, LocalServer.json(200, "{\"version\":3,\"max_buffer_size\":20}"))
                        : LocalServer.json(200, "{\"version\":8,\"max_buffer_size\":30}"));
        sdk.initialize("token-a");
        server.awaitRequestTo(LocalServer.REMOTE_CONFIG_PATH, 5_000);

        initializeAndAwaitRemoteConfig(sdk, "token-b");
        // Until after the response for the previous Token has arrived.
        Thread.sleep(1_000);

        assertEquals(Collections.singletonList("Remote Config version 8 received"),
                linesStartingWith(REMOTE_CONFIG_RECEIVED));
        assertEquals(30, eventsInFirstForcedFlush());
    }

    @Test
    public void nothingOtherThanInitializeStartsARemoteConfigRequest() throws Exception {
        initializeAndAwaitRemoteConfig(sdk, TOKEN);

        sdk.setPredictTimeout(300);
        sdk.setMaxBufferSize(10);
        sdk.setFlushInterval(1);
        sdk.calculateLatency(true);
        sdk.start("checkout");
        for (int i = 0; i < 25; i++) {
            sdk.track("checkout", tap("button-" + i));
        }
        sdk.tick(tap("tick"));
        sdk.updateSessionMetadata(Collections.singletonMap("k", "v"));
        sdk.updateAdditionalMetadata(Collections.singletonMap("k", "v"));
        sdk.predict("model-1").get(5, TimeUnit.SECONDS);
        // Past a timed flush as well.
        Thread.sleep(1_500);

        assertEquals(1, server.requestsTo(LocalServer.REMOTE_CONFIG_PATH).size());
    }

    @Test
    public void initializeFromSeveralThreadsWithDifferentTokensLeavesOneTokenForRequestsAndRemoteConfigAlike() throws Exception {
        // Each Token's Remote Config sets a max buffer size that tells the Tokens apart.
        int threads = 8;
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, request -> {
            int index = Integer.parseInt(request.getHeader("Authorization").substring("token-".length()));
            return LocalServer.json(200, "{\"version\":1,\"max_buffer_size\":" + (20 + index) + "}");
        });
        CountDownLatch go = new CountDownLatch(1);
        List<Thread> callers = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            String token = "token-" + i;
            Thread caller = new Thread(() -> {
                try {
                    go.await();
                    for (int round = 0; round < 20; round++) {
                        sdk.initialize(token);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            callers.add(caller);
            caller.start();
        }
        go.countDown();
        for (Thread caller : callers) {
            caller.join(5_000);
            assertFalse("a thread calling initialize did not finish", caller.isAlive());
        }
        // Every response that is still on its way arrives; all but one Token's are discarded.
        Thread.sleep(1_000);

        int flushedAt = eventsInFirstForcedFlush();
        String tokenOnRequests = server.requestsTo(LocalServer.EVENTS_PATH).get(0).getHeader("Authorization");
        PredictionResponse prediction = sdk.predict("model-1").get(5, TimeUnit.SECONDS);
        RecordedRequest predict = server.awaitRequestTo(LocalServer.predictPath("model-1"), 5_000);
        RecordedRequest latency = server.awaitRequestTo(LocalServer.LATENCY_PATH, 5_000);

        assertTrue(prediction.getMessage(), prediction.isSuccess());
        assertEquals(tokenOnRequests, predict.getHeader("Authorization"));
        assertEquals(tokenOnRequests, latency.getHeader("Authorization"));
        assertEquals("token-" + (flushedAt - 20), tokenOnRequests);
    }
}
