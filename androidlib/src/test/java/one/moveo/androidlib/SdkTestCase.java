package one.moveo.androidlib;

import static org.junit.Assert.assertEquals;

import android.os.Build;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.mockwebserver.RecordedRequest;

/**
 * Base for tests that drive the real SDK. Each test gets its own SDK instance pointed at its own
 * {@link LocalServer}, and runs twice: as the SDK runs below Android 7, where background work
 * goes through the single-thread fallback, and as it runs from Android 7.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {Build.VERSION_CODES.M, Build.VERSION_CODES.UPSIDE_DOWN_CAKE})
public abstract class SdkTestCase {
    static final String TOKEN = "test-token";
    static final String HTTP_LOG_TAG = "MoveoOneHttpService";
    static final int NO_TIMED_FLUSH_SECONDS = 3600;
    // Stands in for the 5 seconds Integrators get, so that tests do not wait that long.
    static final long RETRY_DELAY_MS = 300;
    static final String FETCH_FAILED = "Remote Config fetch failed: ";
    static final String REMOTE_CONFIG_RECEIVED = "Remote Config version ";
    // How many effective values the SDK logs, one line each, and how the last of them starts.
    static final int EFFECTIVE_VALUES = 5;
    static final String LAST_EFFECTIVE_VALUE = "latency tracking: ";

    LocalServer server;
    MoveoOne sdk;
    private final List<MoveoOne> sdks = new ArrayList<>();

    @Before
    public void startServerAndSdk() throws Exception {
        server = new LocalServer();
        server.start();
        sdk = newSdk(server.eventServiceEndpoint(), server.dolphinBaseUrl(), RETRY_DELAY_MS);
    }

    @After
    public void shutdownServer() throws Exception {
        // A fetch or a retry that outlives its test logs nothing into a later one.
        for (MoveoOne created : sdks) {
            created.setLogging(false);
        }
        server.shutdown();
    }

    /** An SDK instance like the one each test starts with, with its own retry delay. */
    MoveoOne newSdk(long retryDelayMs) {
        return newSdk(server.eventServiceEndpoint(), server.dolphinBaseUrl(), retryDelayMs);
    }

    MoveoOne newSdk(String eventServiceEndpoint, String dolphinBaseUrl, long retryDelayMs) {
        MoveoOne created = new MoveoOne(eventServiceEndpoint, dolphinBaseUrl, retryDelayMs);
        // No test leaves a flush timer that fires during a later test. Tests about the flush
        // interval set their own.
        created.setFlushInterval(NO_TIMED_FLUSH_SECONDS);
        sdks.add(created);
        return created;
    }

    /** Every later Remote Config request is answered with {@code body}. */
    void remoteConfigIs(String body) {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, LocalServer.json(200, body));
    }

    /**
     * Initializes {@code sdk} and waits until the Remote Config it fetched is in effect. It
     * leaves logging on, which is how the test sees the Remote Config arrive.
     */
    static void initializeAndAwaitRemoteConfig(MoveoOne sdk, String token) throws InterruptedException {
        int receivedBefore = linesStartingWith(REMOTE_CONFIG_RECEIVED).size();
        sdk.setLogging(true);
        sdk.initialize(token);
        awaitLogLines(REMOTE_CONFIG_RECEIVED, receivedBefore + 1, 5_000);
    }

    /**
     * The effective values a fresh SDK instance logs once it has received {@code body} as its
     * Remote Config: one line per setting, in the order predict timeout, max buffer size, flush
     * interval, logging, latency tracking. Logging is turned on in code to see them.
     */
    List<String> effectiveValuesAfterReceiving(String body) throws InterruptedException {
        return effectiveValuesAfterReceiving(newSdk(RETRY_DELAY_MS), body);
    }

    /** As {@link #effectiveValuesAfterReceiving(String)}, for an SDK the test has prepared. */
    List<String> effectiveValuesAfterReceiving(MoveoOne prepared, String body) throws InterruptedException {
        remoteConfigIs(body);
        // Logged once when logging is turned on and once more when the Remote Config arrives;
        // the latency tracking line is the last of each group.
        int groupsBefore = linesStartingWith(LAST_EFFECTIVE_VALUE).size();
        initializeAndAwaitRemoteConfig(prepared, TOKEN);
        awaitLogLines(LAST_EFFECTIVE_VALUE, groupsBefore + 2, 5_000);
        List<String> lines = logLines(MoveoOne.TAG);
        return new ArrayList<>(lines.subList(lines.size() - EFFECTIVE_VALUES, lines.size()));
    }

    /** The lines the SDK's main class has logged so far about a value it clamped. */
    static List<String> clampLines() {
        List<String> matching = new ArrayList<>();
        for (String line : logLines(MoveoOne.TAG)) {
            if (line.contains("outside the allowed range")) {
                matching.add(line);
            }
        }
        return matching;
    }

    /** The lines the SDK's main class has logged so far that start with {@code prefix}. */
    static List<String> linesStartingWith(String prefix) {
        List<String> matching = new ArrayList<>();
        for (String line : logLines(MoveoOne.TAG)) {
            if (line.startsWith(prefix)) {
                matching.add(line);
            }
        }
        return matching;
    }

    /**
     * Waits until the SDK's main class has logged {@code count} lines starting with
     * {@code prefix} and returns them; fails if fewer are logged within the timeout.
     */
    static List<String> awaitLogLines(String prefix, int count, long timeoutMs) throws InterruptedException {
        long deadline = System.nanoTime() + timeoutMs * 1_000_000;
        while (true) {
            List<String> matching = linesStartingWith(prefix);
            if (matching.size() >= count) {
                return matching;
            }
            if (System.nanoTime() >= deadline) {
                throw new AssertionError("Fewer than " + count + " log lines starting with \"" + prefix
                        + "\" within " + timeoutMs + " ms; logged: " + logLines(MoveoOne.TAG));
            }
            Thread.sleep(10);
        }
    }

    /**
     * Starts a session if none is started and tracks until a flush is forced, then returns how
     * many events that flush carried: the max buffer size in effect. Call it once per test.
     */
    int eventsInFirstForcedFlush() throws Exception {
        sdk.start("checkout");
        // Stops as soon as the buffer check forces a flush; 5000 is the largest allowed size.
        for (int i = 0; i < 5_001 && server.requestsTo(LocalServer.EVENTS_PATH).isEmpty(); i++) {
            sdk.track("checkout", tap("button-" + i));
            if (i % 5 == 4) {
                Thread.sleep(2);
            }
        }
        RecordedRequest flush = server.awaitRequestTo(LocalServer.EVENTS_PATH, 5_000);
        return bodyOf(flush).getJSONArray("events").length();
    }

    /** The message of a prediction that times out because Dolphin never answers. */
    String predictTimeoutMessage() throws Exception {
        server.respondTo(LocalServer.predictPath("model-1"), LocalServer.unanswered());
        sdk.start("checkout");
        PredictionResponse result = sdk.predict("model-1").get(15, TimeUnit.SECONDS);
        assertEquals("timeout", result.getStatus());
        return result.getMessage();
    }

    /** The latency data of the only latency report sent; fails if there is another. */
    JSONObject latencyDataOfTheOnlyReport() throws Exception {
        // A second report, if one were sent, is handed to the background as the first is.
        Thread.sleep(300);
        List<RecordedRequest> reports = server.awaitRequestsTo(LocalServer.LATENCY_PATH, 1, 5_000);
        assertEquals(1, reports.size());
        return bodyOf(reports.get(0)).getJSONObject("latency_data");
    }

    static MoveoOneData tap(String id) {
        return new MoveoOneData("group", id, Constants.MoveoOneType.BUTTON,
                Constants.MoveoOneAction.TAP, "value");
    }

    static JSONObject bodyOf(RecordedRequest request) throws JSONException {
        return new JSONObject(request.getBody().clone().readUtf8());
    }

    /** The lines the SDK has logged so far in this test under {@code tag}. */
    static List<String> logLines(String tag) {
        List<String> lines = new ArrayList<>();
        for (ShadowLog.LogItem item : ShadowLog.getLogsForTag(tag)) {
            lines.add(item.msg);
        }
        return lines;
    }
}
