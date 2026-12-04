package one.moveo.androidlib;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

public class RemoteConfigValuesTest extends SdkTestCase {

    @Test
    public void aRemotePredictTimeoutIsUsedInPreferenceToTheOption() throws Exception {
        remoteConfigIs("{\"version\":3,\"predict_timeout_ms\":150}");
        sdk.setPredictTimeout(3_000);
        initializeAndAwaitRemoteConfig(sdk, TOKEN);

        assertEquals("Request timed out after 150 milliseconds", predictTimeoutMessage());
    }

    @Test
    public void aRemoteMaxBufferSizeIsUsedInPreferenceToTheOption() throws Exception {
        remoteConfigIs("{\"version\":3,\"max_buffer_size\":20}");
        sdk.setMaxBufferSize(40);
        initializeAndAwaitRemoteConfig(sdk, TOKEN);

        assertEquals(20, eventsInFirstForcedFlush());
    }

    @Test
    public void anOptionSetAfterTheRemoteConfigArrivedDoesNotOverrideIt() throws Exception {
        remoteConfigIs("{\"version\":3,\"max_buffer_size\":20}");
        initializeAndAwaitRemoteConfig(sdk, TOKEN);
        sdk.setMaxBufferSize(40);

        assertEquals(20, eventsInFirstForcedFlush());
    }

    @Test
    public void aMaxBufferSizeMissingFromTheRemoteConfigLeavesTheOptionInEffectForThatValueOnly() throws Exception {
        remoteConfigIs("{\"version\":3,\"predict_timeout_ms\":150}");
        sdk.setPredictTimeout(3_000);
        sdk.setMaxBufferSize(40);
        initializeAndAwaitRemoteConfig(sdk, TOKEN);

        assertEquals("Request timed out after 150 milliseconds", predictTimeoutMessage());
        assertEquals(40, eventsInFirstForcedFlush());
    }

    @Test
    public void aPredictTimeoutMissingFromTheRemoteConfigLeavesTheOptionInEffectForThatValueOnly() throws Exception {
        remoteConfigIs("{\"version\":3,\"max_buffer_size\":20}");
        sdk.setPredictTimeout(150);
        sdk.setMaxBufferSize(40);
        initializeAndAwaitRemoteConfig(sdk, TOKEN);

        assertEquals("Request timed out after 150 milliseconds", predictTimeoutMessage());
        assertEquals(20, eventsInFirstForcedFlush());
    }

    @Test
    public void aRemoteConfigWithNothingSetLeavesTheDefaultsInEffect() throws Exception {
        remoteConfigIs("{\"version\":0}");
        initializeAndAwaitRemoteConfig(sdk, TOKEN);

        assertEquals("Request timed out after 500 milliseconds", predictTimeoutMessage());
        assertEquals(500, eventsInFirstForcedFlush());
    }

    @Test
    public void aReceivedPredictTimeoutBelowTheLowerLimitIsClampedBeforeUse() throws Exception {
        remoteConfigIs("{\"version\":3,\"predict_timeout_ms\":99}");
        initializeAndAwaitRemoteConfig(sdk, TOKEN);

        assertEquals("Request timed out after 100 milliseconds", predictTimeoutMessage());
    }

    @Test
    public void aReceivedMaxBufferSizeBelowTheLowerLimitIsClampedBeforeUse() throws Exception {
        remoteConfigIs("{\"version\":3,\"max_buffer_size\":9}");
        initializeAndAwaitRemoteConfig(sdk, TOKEN);

        assertEquals(10, eventsInFirstForcedFlush());
    }

    @Test
    public void aReceivedMaxBufferSizeAboveTheUpperLimitIsClampedBeforeUse() throws Exception {
        remoteConfigIs("{\"version\":3,\"max_buffer_size\":5001}");
        initializeAndAwaitRemoteConfig(sdk, TOKEN);

        assertEquals(5_000, eventsInFirstForcedFlush());
    }

    @Test
    public void receivedValuesAreClampedAtEachLimitAndOnePastIt() throws Exception {
        assertEquals(effective(100, 10), twoValuesAfterReceiving(99, 9));
        assertEquals(effective(100, 10), twoValuesAfterReceiving(100, 10));
        assertEquals(effective(101, 11), twoValuesAfterReceiving(101, 11));
        assertEquals(effective(4_999, 4_999), twoValuesAfterReceiving(4_999, 4_999));
        assertEquals(effective(5_000, 5_000), twoValuesAfterReceiving(5_000, 5_000));
        assertEquals(effective(5_000, 5_000), twoValuesAfterReceiving(5_001, 5_001));
        assertEquals(effective(100, 10), twoValuesAfterReceiving(-1, 0));
        assertEquals(effective(5_000, 5_000), twoValuesAfterReceiving(3_000_000_000L, 3_000_000_000L));
    }

    @Test
    public void aReceivedNumberThatIsNotWholeIsIgnoredForThatFieldOnly() throws Exception {
        remoteConfigIs("{\"version\":3,\"predict_timeout_ms\":150.5,\"max_buffer_size\":20}");
        initializeAndAwaitRemoteConfig(sdk, TOKEN);

        assertEquals("Request timed out after 500 milliseconds", predictTimeoutMessage());
        assertEquals(20, eventsInFirstForcedFlush());
    }

    @Test
    public void aReceivedWholeNumberWrittenWithADecimalPointIsUsed() throws Exception {
        remoteConfigIs("{\"version\":3,\"predict_timeout_ms\":150.0,\"max_buffer_size\":2e1}");
        initializeAndAwaitRemoteConfig(sdk, TOKEN);

        assertEquals("Request timed out after 150 milliseconds", predictTimeoutMessage());
        assertEquals(20, eventsInFirstForcedFlush());
    }

    @Test
    public void trueOrFalseWhereANumberIsExpectedIsIgnoredForThatFieldOnly() throws Exception {
        remoteConfigIs("{\"version\":3,\"predict_timeout_ms\":150,\"max_buffer_size\":true}");
        sdk.setMaxBufferSize(40);
        initializeAndAwaitRemoteConfig(sdk, TOKEN);

        assertEquals("Request timed out after 150 milliseconds", predictTimeoutMessage());
        assertEquals(40, eventsInFirstForcedFlush());
    }

    @Test
    public void textWhereANumberIsExpectedIsIgnoredForThatFieldOnly() throws Exception {
        remoteConfigIs("{\"version\":3,\"predict_timeout_ms\":\"150\",\"max_buffer_size\":20}");
        initializeAndAwaitRemoteConfig(sdk, TOKEN);

        assertEquals("Request timed out after 500 milliseconds", predictTimeoutMessage());
        assertEquals(20, eventsInFirstForcedFlush());
    }

    @Test
    public void unknownFieldsAreIgnored() throws Exception {
        remoteConfigIs("{\"version\":3,\"something_new\":{\"predict_timeout_ms\":4000},"
                + "\"hostname\":\"elsewhere.example\",\"flush_interval\":5000,"
                + "\"max_buffer_size\":20,\"another\":[1,2]}");
        initializeAndAwaitRemoteConfig(sdk, TOKEN);

        assertEquals("Request timed out after 500 milliseconds", predictTimeoutMessage());
        assertEquals(20, eventsInFirstForcedFlush());
    }

    @Test
    public void aRemoteConfigThatArrivesMidSessionAppliesToTheNextPredict() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, LocalServer.delayed(1_200,
                LocalServer.json(200, "{\"version\":3,\"predict_timeout_ms\":150}")));
        sdk.setLogging(true);
        sdk.initialize(TOKEN);

        String before = predictTimeoutMessage();
        awaitLogLines(REMOTE_CONFIG_RECEIVED, 1, 5_000);
        String after = predictTimeoutMessage();

        assertEquals("Request timed out after 500 milliseconds", before);
        assertEquals("Request timed out after 150 milliseconds", after);
    }

    @Test
    public void aRemoteConfigThatArrivesMidSessionAppliesToTheNextBufferCheck() throws Exception {
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, LocalServer.delayed(600,
                LocalServer.json(200, "{\"version\":3,\"max_buffer_size\":10}")));
        sdk.setLogging(true);
        sdk.initialize(TOKEN);
        sdk.start("checkout");
        for (int i = 0; i < 29; i++) {
            sdk.track("checkout", tap("early-" + i));
        }
        awaitLogLines(REMOTE_CONFIG_RECEIVED, 1, 5_000);

        // The 30 events buffered under the default, and the one that triggered the check.
        assertEquals(31, eventsInFirstForcedFlush());
    }

    @Test
    public void aNewSdkInstanceStartsWithNoRemoteConfigEvenAfterAnEarlierOneFetchedIt() throws Exception {
        remoteConfigIs("{\"version\":3,\"max_buffer_size\":20,\"predict_timeout_ms\":150}");
        initializeAndAwaitRemoteConfig(sdk, TOKEN);

        // The next launch has no network.
        server.respondTo(LocalServer.REMOTE_CONFIG_PATH, LocalServer.unanswered());
        sdk = newSdk(RETRY_DELAY_MS);
        sdk.setMaxBufferSize(40);
        sdk.initialize(TOKEN);

        assertEquals("Request timed out after 500 milliseconds", predictTimeoutMessage());
        assertEquals(40, eventsInFirstForcedFlush());
    }

    private static List<String> effective(int predictTimeoutMs, int maxBufferSize) {
        return Arrays.asList(
                "predict timeout: " + predictTimeoutMs + " ms (Remote Config)",
                "max buffer size: " + maxBufferSize + " events (Remote Config)");
    }

    /** The two values a fresh SDK instance logs as in effect once it has received them. */
    private List<String> twoValuesAfterReceiving(long predictTimeoutMs, long maxBufferSize) throws Exception {
        return effectiveValuesAfterReceiving("{\"version\":3,\"predict_timeout_ms\":" + predictTimeoutMs
                + ",\"max_buffer_size\":" + maxBufferSize + "}").subList(0, 2);
    }
}
