package one.moveo.androidlib;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class RemoteConfigLoggingTest extends SdkTestCase {

    @Test
    public void theVersionReceivedAndEachEffectiveValueWithItsSourceAreLoggedWhenTheRemoteConfigArrives() throws Exception {
        remoteConfigIs("{\"version\":7,\"predict_timeout_ms\":250}");
        sdk.setMaxBufferSize(40);

        sdk.setLogging(true);
        sdk.initialize(TOKEN);

        assertEquals(
                Arrays.asList(
                        "Initialized",
                        "Remote Config version 7 received",
                        "predict timeout: 250 ms (Remote Config)",
                        "max buffer size: 40 events (Option)",
                        "flush interval: 3600000 ms (Option)",
                        "logging: on (Option)",
                        "latency tracking: on (default)"),
                linesAfterLoggingWasTurnedOn(awaitAllLogLines(EFFECTIVE_VALUES + 2 + EFFECTIVE_VALUES)));
    }

    @Test
    public void aRemoteConfigWithNothingSetIsLoggedAsVersion0WithEveryValueFromItsDefault() throws Exception {
        remoteConfigIs("{\"version\":0}");

        sdk.setLogging(true);
        sdk.initialize(TOKEN);

        assertEquals(
                Arrays.asList(
                        "Initialized",
                        "Remote Config version 0 received",
                        "predict timeout: 500 ms (default)",
                        "max buffer size: 500 events (default)",
                        "flush interval: 3600000 ms (Option)",
                        "logging: on (Option)",
                        "latency tracking: on (default)"),
                linesAfterLoggingWasTurnedOn(awaitAllLogLines(EFFECTIVE_VALUES + 2 + EFFECTIVE_VALUES)));
    }

    @Test
    public void eachEffectiveValueWithItsSourceIsLoggedWhenAnOptionChanges() throws Exception {
        sdk.setLogging(true);

        sdk.setPredictTimeout(250);
        sdk.setMaxBufferSize(40);

        assertEquals(
                Arrays.asList(
                        "predict timeout: 250 ms (Option)",
                        "max buffer size: 500 events (default)",
                        "flush interval: 3600000 ms (Option)",
                        "logging: on (Option)",
                        "latency tracking: on (default)",
                        "predict timeout: 250 ms (Option)",
                        "max buffer size: 40 events (Option)",
                        "flush interval: 3600000 ms (Option)",
                        "logging: on (Option)",
                        "latency tracking: on (default)"),
                linesAfterLoggingWasTurnedOn(logLines(MoveoOne.TAG)));
    }

    @Test
    public void anOptionChangedUnderARemoteValueIsLoggedWithTheRemoteValueStillInEffect() throws Exception {
        remoteConfigIs("{\"version\":7,\"predict_timeout_ms\":250}");
        initializeAndAwaitRemoteConfig(sdk, TOKEN);
        int loggedBefore = awaitAllLogLines(EFFECTIVE_VALUES + 2 + EFFECTIVE_VALUES).size();

        sdk.setPredictTimeout(5_001);

        List<String> lines = logLines(MoveoOne.TAG);
        assertEquals(
                Arrays.asList(
                        "predict timeout: requested 5001 ms is outside the allowed range, applied 5000 ms",
                        "predict timeout: 250 ms (Remote Config)",
                        "max buffer size: 500 events (default)",
                        "flush interval: 3600000 ms (Option)",
                        "logging: on (Option)",
                        "latency tracking: on (default)"),
                lines.subList(loggedBefore, lines.size()));
    }

    @Test
    public void droppingTheRemoteConfigOfThePreviousTokenIsLoggedWithTheValuesBackInEffect() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, request ->
                "token-a".equals(request.getHeader("Authorization"))
                        ? LocalServer.json(200, "{\"version\":7,\"predict_timeout_ms\":250}")
                        : LocalServer.unanswered());
        initializeAndAwaitRemoteConfig(sdk, "token-a");
        int loggedBefore = awaitAllLogLines(EFFECTIVE_VALUES + 2 + EFFECTIVE_VALUES).size();

        sdk.initialize("token-b");

        List<String> lines = logLines(MoveoOne.TAG);
        assertEquals(
                Arrays.asList(
                        "Initialized",
                        "Remote Config dropped",
                        "predict timeout: 500 ms (default)",
                        "max buffer size: 500 events (default)",
                        "flush interval: 3600000 ms (Option)",
                        "logging: on (Option)",
                        "latency tracking: on (default)"),
                lines.subList(loggedBefore, lines.size()));
    }

    @Test
    public void nothingAboutRemoteConfigIsLoggedWhileLoggingIsOff() throws Exception {
        remoteConfigIs("{\"version\":7,\"predict_timeout_ms\":250}");

        sdk.initialize(TOKEN);
        sdk.setMaxBufferSize(40);
        server.awaitRequestTo(LocalServer.REMOTE_CONFIG_PATH, 5_000);
        Thread.sleep(300);

        assertEquals(Collections.emptyList(), logLines(MoveoOne.TAG));
    }

    @Test
    public void eachEffectiveValueWithItsSourceIsLoggedWhenOneOfTheThreeExistingSettersIsCalled() {
        sdk.setLogging(true);
        sdk.setFlushInterval(20);
        sdk.calculateLatency(false);

        assertEquals(
                Arrays.asList(
                        "predict timeout: 500 ms (default)",
                        "max buffer size: 500 events (default)",
                        "flush interval: 3600000 ms (Option)",
                        "logging: on (Option)",
                        "latency tracking: on (default)",
                        "predict timeout: 500 ms (default)",
                        "max buffer size: 500 events (default)",
                        "flush interval: 20000 ms (Option)",
                        "logging: on (Option)",
                        "latency tracking: on (default)",
                        "predict timeout: 500 ms (default)",
                        "max buffer size: 500 events (default)",
                        "flush interval: 20000 ms (Option)",
                        "logging: on (Option)",
                        "latency tracking: off (Option)"),
                logLines(MoveoOne.TAG));
    }

    /** Waits until the SDK's main class has logged {@code count} lines and returns all of them. */
    private static List<String> awaitAllLogLines(int count) throws InterruptedException {
        return awaitLogLines("", count, 5_000);
    }

    /** {@code lines} without the effective values logged when logging was turned on in code. */
    private static List<String> linesAfterLoggingWasTurnedOn(List<String> lines) {
        return lines.subList(EFFECTIVE_VALUES, lines.size());
    }
}
