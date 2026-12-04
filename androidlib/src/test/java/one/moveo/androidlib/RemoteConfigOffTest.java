package one.moveo.androidlib;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

import okhttp3.mockwebserver.RecordedRequest;

/**
 * What the SDK does when the Integrator turns Remote Config off at {@code initialize}: it never
 * asks for the Remote Config, and only Options and built-in defaults apply.
 */
public class RemoteConfigOffTest extends SdkTestCase {
    private static final String REMOTE_CONFIG_IS_OFF = "Remote Config is off";
    // Long enough for a fetch that was started to have reached the server.
    private static final long SETTLE_MS = 300;
    private static final String MODEL = "model-1";
    // Sets each of the five settings to a value that is neither its default nor the Option the
    // tests set.
    private static final String ALL_FIVE_SET = "{\"version\":3,\"predict_timeout_ms\":250,"
            + "\"max_buffer_size\":20,\"flush_interval_ms\":2000,\"logging_enabled\":false,"
            + "\"latency_tracking_enabled\":true}";
    // The same, with logging and latency tracking the other way round: both against their defaults.
    private static final String ALL_FIVE_SET_OTHERWISE = "{\"version\":3,\"predict_timeout_ms\":250,"
            + "\"max_buffer_size\":20,\"flush_interval_ms\":2000,\"logging_enabled\":true,"
            + "\"latency_tracking_enabled\":false}";
    private static final String REMOTE_CONFIG = "{\"version\":3,\"predict_timeout_ms\":250,\"max_buffer_size\":20}";

    @Test
    public void initializeTakingOnlyTheTokenIsStillAMethodOfItsOwnAndFetchesRemoteConfig() throws Exception {
        // Compiles only while a method taking the Token alone exists.
        BiConsumer<MoveoOne, String> initialize = MoveoOne::initialize;

        initialize.accept(sdk, TOKEN);

        RecordedRequest fetch = server.awaitRequestTo(LocalServer.REMOTE_CONFIG_PATH, 5_000);
        assertEquals(TOKEN, fetch.getHeader("Authorization"));
    }

    @Test
    public void initializeTakingWhetherRemoteConfigIsOnIsPublic() throws Exception {
        Method initialize = MoveoOne.class.getMethod("initialize", String.class, boolean.class);

        assertTrue(Modifier.isPublic(initialize.getModifiers()));
        assertEquals(void.class, initialize.getReturnType());
    }

    @Test
    public void initializeWithRemoteConfigOnFetchesAndObeysIt() throws Exception {
        remoteConfigIs(REMOTE_CONFIG);
        sdk.setLogging(true);

        sdk.initialize(TOKEN, true);

        awaitLogLines(REMOTE_CONFIG_RECEIVED, 1, 5_000);
        assertEquals(1, server.requestsTo(LocalServer.REMOTE_CONFIG_PATH).size());
        assertEquals(20, eventsInFirstForcedFlush());
    }

    @Test
    public void initializeWithRemoteConfigOffMakesNoRequestToTheRemoteConfigEndpoint() throws Exception {
        sdk.initialize(TOKEN, false);

        Thread.sleep(SETTLE_MS);
        assertEquals(Collections.emptyList(), server.requestsTo(LocalServer.REMOTE_CONFIG_PATH));
    }

    @Test
    public void withRemoteConfigOffEachOfTheFiveSettingsComesFromItsOption() throws Exception {
        remoteConfigIs(ALL_FIVE_SET);
        sdk.setPredictTimeout(150);
        sdk.setMaxBufferSize(40);
        sdk.setFlushInterval(7);
        sdk.calculateLatency(false);

        sdk.initialize(TOKEN, false);
        Thread.sleep(SETTLE_MS);

        // Turning logging on in code logs each effective value and its source.
        sdk.setLogging(true);
        assertEquals(Arrays.asList(
                "predict timeout: 150 ms (Option)",
                "max buffer size: 40 events (Option)",
                "flush interval: 7000 ms (Option)",
                "logging: on (Option)",
                "latency tracking: off (Option)"), lastEffectiveValues());
        assertEquals("Request timed out after 150 milliseconds", predictTimeoutMessage());
        assertEquals(40, eventsInFirstForcedFlush());
        Thread.sleep(SETTLE_MS);
        assertEquals(Collections.emptyList(), server.requestsTo(LocalServer.LATENCY_PATH));
    }

    @Test
    public void withRemoteConfigOffEachSettingWithNoOptionComesFromItsDefault() throws Exception {
        remoteConfigIs(ALL_FIVE_SET_OTHERWISE);
        // Built here so that no Option is set on it, not even the flush interval.
        MoveoOne untouched = new MoveoOne(server.eventServiceEndpoint(), server.dolphinBaseUrl(), RETRY_DELAY_MS);

        untouched.initialize(TOKEN, false);
        Thread.sleep(SETTLE_MS);

        // Logging is off by default, although the Remote Config would turn it on.
        assertEquals(Collections.emptyList(), logLines(MoveoOne.TAG));
        try {
            // Turning logging on in code is the only way to see the others.
            untouched.setLogging(true);
            assertEquals(Arrays.asList(
                    "predict timeout: 500 ms (default)",
                    "max buffer size: 500 events (default)",
                    "flush interval: 10000 ms (default)",
                    "logging: on (Option)",
                    "latency tracking: on (default)"), lastEffectiveValues());
        } finally {
            untouched.setLogging(false);
        }
    }

    @Test
    public void withRemoteConfigOffEventsAndPredictionsAreSentAsBefore() throws Exception {
        server.respondTo(LocalServer.predictPath(MODEL), LocalServer.json(200,
                "{\"prediction_probability\":0.83,\"prediction_binary\":true}"));
        sdk.setMaxBufferSize(10);
        sdk.initialize(TOKEN, false);
        sdk.start("checkout");

        PredictionResponse prediction = sdk.predict(MODEL).get(5, TimeUnit.SECONDS);
        int flushed = eventsInFirstForcedFlush();

        assertTrue(prediction.getMessage(), prediction.isSuccess());
        RecordedRequest predict = server.awaitRequestTo(LocalServer.predictPath(MODEL), 5_000);
        assertEquals(TOKEN, predict.getHeader("Authorization"));
        assertEquals(10, flushed);
        RecordedRequest flush = server.awaitRequestTo(LocalServer.EVENTS_PATH, 5_000);
        assertEquals(TOKEN, flush.getHeader("Authorization"));
        assertEquals("start_session", bodyOf(flush).getJSONArray("events").getJSONObject(0).getString("type"));
        assertEquals(Collections.emptyList(), server.requestsTo(LocalServer.REMOTE_CONFIG_PATH));
    }

    @Test
    public void withRemoteConfigOffTheLatencyReportRecordsVersion0() throws Exception {
        remoteConfigIs(REMOTE_CONFIG);
        sdk.initialize(TOKEN, false);
        sdk.start("checkout");

        sdk.predict(MODEL).get(5, TimeUnit.SECONDS);

        JSONObject recorded = latencyDataOfTheOnlyReport();
        assertEquals("0", recorded.get("remote_config_version"));
        assertEquals("500", recorded.get("predict_timeout_ms"));
    }

    @Test
    public void afterRemoteConfigIsTurnedOffTheLatencyReportRecordsVersion0() throws Exception {
        remoteConfigIs(REMOTE_CONFIG);
        initializeAndAwaitRemoteConfig(sdk, TOKEN);
        sdk.initialize(TOKEN, false);
        sdk.start("checkout");

        sdk.predict(MODEL).get(5, TimeUnit.SECONDS);

        JSONObject recorded = latencyDataOfTheOnlyReport();
        assertEquals("0", recorded.get("remote_config_version"));
        assertEquals("500", recorded.get("predict_timeout_ms"));
    }

    @Test
    public void thatRemoteConfigIsOffIsLoggedWhenLoggingIsEnabled() {
        sdk.setLogging(true);

        sdk.initialize(TOKEN, false);

        assertEquals(Collections.singletonList(REMOTE_CONFIG_IS_OFF), linesStartingWith("Remote Config"));
    }

    @Test
    public void nothingIsLoggedAboutRemoteConfigBeingOffWhenLoggingIsDisabled() throws Exception {
        sdk.initialize(TOKEN, false);
        sdk.start("checkout");

        Thread.sleep(SETTLE_MS);
        assertEquals(Collections.emptyList(), logLines(MoveoOne.TAG));
        assertEquals(Collections.emptyList(), logLines(HTTP_LOG_TAG));
    }

    @Test
    public void withRemoteConfigOnNothingSaysItIsOff() throws Exception {
        remoteConfigIs(REMOTE_CONFIG);
        initializeAndAwaitRemoteConfig(sdk, TOKEN);
        sdk.initialize(TOKEN, true);

        assertEquals(Collections.emptyList(), linesStartingWith(REMOTE_CONFIG_IS_OFF));
    }

    @Test
    public void turningRemoteConfigOnAfterItWasOffStartsAFetchAndPutsItsValuesIntoEffect() throws Exception {
        remoteConfigIs(REMOTE_CONFIG);
        sdk.setMaxBufferSize(40);
        sdk.initialize(TOKEN, false);
        Thread.sleep(SETTLE_MS);
        assertEquals(Collections.emptyList(), server.requestsTo(LocalServer.REMOTE_CONFIG_PATH));

        sdk.setLogging(true);
        sdk.initialize(TOKEN, true);

        awaitLogLines(REMOTE_CONFIG_RECEIVED, 1, 5_000);
        assertEquals(1, server.requestsTo(LocalServer.REMOTE_CONFIG_PATH).size());
        assertEquals(20, eventsInFirstForcedFlush());
    }

    @Test
    public void turningRemoteConfigOffAndOnAgainFetchesAgain() throws Exception {
        remoteConfigIs(REMOTE_CONFIG);
        initializeAndAwaitRemoteConfig(sdk, TOKEN);
        sdk.initialize(TOKEN, false);

        sdk.initialize(TOKEN, true);

        awaitLogLines(REMOTE_CONFIG_RECEIVED, 2, 5_000);
        assertEquals(2, server.requestsTo(LocalServer.REMOTE_CONFIG_PATH).size());
    }

    @Test
    public void turningRemoteConfigOffDropsAllFiveRemoteValuesFromUseAtOnce() throws Exception {
        remoteConfigIs(ALL_FIVE_SET_OTHERWISE);
        sdk.setMaxBufferSize(40);
        initializeAndAwaitRemoteConfig(sdk, TOKEN);
        // The effective values are logged when logging is turned on and again on receipt; the
        // second group is awaited so that its lines do not fall among those asserted on below.
        awaitLogLines(LAST_EFFECTIVE_VALUE, 2, 5_000);
        assertEquals(Arrays.asList(
                "predict timeout: 250 ms (Remote Config)",
                "max buffer size: 20 events (Remote Config)",
                "flush interval: 2000 ms (Remote Config)",
                "logging: on (Remote Config)",
                "latency tracking: off (Remote Config)"), lastEffectiveValues());

        sdk.initialize(TOKEN, false);

        // Logged before initialize returns, so the values are out of use by then.
        assertEquals(Collections.singletonList("Remote Config dropped"), linesStartingWith("Remote Config dropped"));
        assertEquals(Arrays.asList(
                "predict timeout: 500 ms (default)",
                "max buffer size: 40 events (Option)",
                "flush interval: " + NO_TIMED_FLUSH_SECONDS * 1000L + " ms (Option)",
                "logging: on (Option)",
                "latency tracking: on (default)"), lastEffectiveValues());
        assertEquals("Request timed out after 500 milliseconds", predictTimeoutMessage());
        // Latency tracking is on again, so the prediction is reported.
        server.awaitRequestTo(LocalServer.LATENCY_PATH, 5_000);
        assertEquals(40, eventsInFirstForcedFlush());
        assertEquals(1, server.requestsTo(LocalServer.REMOTE_CONFIG_PATH).size());
    }

    @Test
    public void aResponseStillInFlightWhenRemoteConfigIsTurnedOffIsDiscarded() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH,
                LocalServer.delayed(600, LocalServer.json(200, REMOTE_CONFIG)));
        sdk.setLogging(true);
        sdk.setMaxBufferSize(40);
        sdk.initialize(TOKEN);
        server.awaitRequestTo(LocalServer.REMOTE_CONFIG_PATH, 5_000);

        sdk.initialize(TOKEN, false);
        // Until after the response has arrived.
        Thread.sleep(1_000);

        assertEquals(Collections.emptyList(), linesStartingWith(REMOTE_CONFIG_RECEIVED));
        assertEquals("Request timed out after 500 milliseconds", predictTimeoutMessage());
        assertEquals(40, eventsInFirstForcedFlush());
    }

    @Test
    public void changingTokenAndTurningRemoteConfigOffInOneCallDropsTheValuesAndFetchesNothing() throws Exception {
        remoteConfigIs(REMOTE_CONFIG);
        sdk.setMaxBufferSize(40);
        initializeAndAwaitRemoteConfig(sdk, "token-a");

        sdk.initialize("token-b", false);
        Thread.sleep(SETTLE_MS);

        List<String> fetchedFor = new ArrayList<>();
        for (RecordedRequest fetch : server.requestsTo(LocalServer.REMOTE_CONFIG_PATH)) {
            fetchedFor.add(fetch.getHeader("Authorization"));
        }
        assertEquals(Collections.singletonList("token-a"), fetchedFor);
        assertEquals(40, eventsInFirstForcedFlush());
        RecordedRequest flush = server.awaitRequestTo(LocalServer.EVENTS_PATH, 5_000);
        assertEquals("token-b", flush.getHeader("Authorization"));
    }

    @Test
    public void aRetryThatIsDueAfterRemoteConfigWasTurnedOffMakesNoRequest() throws Exception {
        server.respondInTurnTo(LocalServer.REMOTE_CONFIG_PATH,
                LocalServer.json(503, "{}"), LocalServer.json(200, REMOTE_CONFIG));
        sdk.setLogging(true);
        sdk.initialize(TOKEN);
        awaitLogLines(FETCH_FAILED, 1, 5_000);

        sdk.initialize(TOKEN, false);
        Thread.sleep(3 * RETRY_DELAY_MS);

        assertEquals(1, server.requestsTo(LocalServer.REMOTE_CONFIG_PATH).size());
        assertEquals(Collections.emptyList(), linesStartingWith(REMOTE_CONFIG_RECEIVED));
    }

    /** The effective values the SDK logged last: one line per setting. */
    private static List<String> lastEffectiveValues() {
        List<String> lines = logLines(MoveoOne.TAG);
        return new ArrayList<>(lines.subList(lines.size() - EFFECTIVE_VALUES, lines.size()));
    }
}
