package one.moveo.androidlib;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.os.Build;

import org.junit.Test;
import org.robolectric.annotation.Config;

import java.util.Collections;
import java.util.concurrent.TimeUnit;

public class PredictTimeoutOptionTest extends SdkTestCase {
    private static final String MODEL = "model-1";
    private static final String PREDICT_PATH = LocalServer.predictPath(MODEL);
    private static final String PREDICTION = "{\"prediction_probability\":0.83,\"prediction_binary\":true}";

    @Test
    public void aLongerPredictTimeoutLetsASlowPredictionSucceed() throws Exception {
        // Slower than the 500 ms default.
        server.respondTo(PREDICT_PATH, LocalServer.delayed(800, LocalServer.json(200, PREDICTION)));
        sdk.initialize(TOKEN);
        sdk.start("checkout");

        sdk.setPredictTimeout(3_000);
        PredictionResponse result = sdk.predict(MODEL).get(10, TimeUnit.SECONDS);

        assertTrue(result.getMessage(), result.isSuccess());
        assertEquals("success", result.getStatus());
    }

    @Test
    public void aShorterPredictTimeoutGivesUpSoonerAndTheMessageStatesIt() throws Exception {
        // Faster than the 500 ms default.
        server.respondTo(PREDICT_PATH, LocalServer.delayed(350, LocalServer.json(200, PREDICTION)));
        sdk.initialize(TOKEN);
        sdk.start("checkout");

        sdk.setPredictTimeout(150);
        PredictionResponse result = sdk.predict(MODEL).get(10, TimeUnit.SECONDS);

        assertFalse(result.isSuccess());
        assertEquals("timeout", result.getStatus());
        assertEquals("Request timed out after 150 milliseconds", result.getMessage());
    }

    @Test
    public void aPredictTimeoutSetBetweenCallsAppliesToTheNextCall() throws Exception {
        server.respondTo(PREDICT_PATH, LocalServer.delayed(800, LocalServer.json(200, PREDICTION)));
        sdk.initialize(TOKEN);
        sdk.start("checkout");

        PredictionResponse withDefault = sdk.predict(MODEL).get(10, TimeUnit.SECONDS);
        sdk.setPredictTimeout(3_000);
        PredictionResponse withOption = sdk.predict(MODEL).get(10, TimeUnit.SECONDS);

        assertEquals("timeout", withDefault.getStatus());
        assertEquals("success", withOption.getStatus());
    }

    @Test
    public void thePredictTimeoutIsAlsoTheLongestWaitToConnect() throws Exception {
        try (UnconnectableServer dolphin = UnconnectableServer.open()) {
            assumeTrue("this machine refuses connections instead of leaving them waiting",
                    dolphin != null);
            MoveoOne unreachable = new MoveoOne(server.eventServiceEndpoint(), dolphin.baseUrl());
            unreachable.setFlushInterval(NO_TIMED_FLUSH_SECONDS);
            unreachable.initialize(TOKEN);
            unreachable.start("checkout");

            unreachable.setPredictTimeout(300);
            long startedAt = System.nanoTime();
            PredictionResponse result = unreachable.predict(MODEL).get(10, TimeUnit.SECONDS);
            long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;

            assertEquals("timeout", result.getStatus());
            assertEquals("Request timed out after 300 milliseconds", result.getMessage());
            assertTrue("gave up after " + elapsedMs + " ms, before the 300 ms timeout", elapsedMs >= 300);
            assertTrue("gave up after " + elapsedMs + " ms, long after the 300 ms timeout", elapsedMs < 2_000);
        }
    }

    @Test
    public void aPredictTimeoutAtTheLowerLimitIsUsedUnchanged() throws Exception {
        assertEquals("Request timed out after 100 milliseconds", timeoutMessageAfterSetting(100));
        assertEquals(Collections.emptyList(), logLines(MoveoOne.TAG));
    }

    @Test
    public void aPredictTimeoutBelowTheLowerLimitIsClampedToItAndLogged() throws Exception {
        assertEquals("Request timed out after 100 milliseconds", timeoutMessageAfterSetting(99));
        assertEquals(
                Collections.singletonList(
                        "predict timeout: requested 99 ms is outside the allowed range, applied 100 ms"),
                logLines(MoveoOne.TAG));
    }

    // Waits out the full 5 seconds, so it runs once; clamping does not depend on the Android version.
    @Test
    @Config(sdk = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    public void aPredictTimeoutAtTheUpperLimitIsUsedUnchanged() throws Exception {
        assertEquals("Request timed out after 5000 milliseconds", timeoutMessageAfterSetting(5_000));
        assertEquals(Collections.emptyList(), logLines(MoveoOne.TAG));
    }

    // Waits out the full 5 seconds, so it runs once; clamping does not depend on the Android version.
    @Test
    @Config(sdk = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    public void aPredictTimeoutAboveTheUpperLimitIsClampedToItAndLogged() throws Exception {
        assertEquals("Request timed out after 5000 milliseconds", timeoutMessageAfterSetting(5_001));
        assertEquals(
                Collections.singletonList(
                        "predict timeout: requested 5001 ms is outside the allowed range, applied 5000 ms"),
                logLines(MoveoOne.TAG));
    }

    @Test
    public void aClampedPredictTimeoutIsNotLoggedWhileLoggingIsOff() {
        sdk.setPredictTimeout(99);

        assertEquals(Collections.emptyList(), logLines(MoveoOne.TAG));
    }

    @Test
    public void thePredictionHelperClampsATimeoutOutsideTheAllowedRangeAndLogsIt() throws Exception {
        server.respondTo(PREDICT_PATH, LocalServer.unanswered());

        PredictionResponse result = Util.performPredictionRequest(server.dolphinBaseUrl(), MODEL,
                "sid_1", Collections.<MoveoOneEntity>emptyList(), TOKEN, 99);

        assertEquals("timeout", result.getStatus());
        assertEquals("Request timed out after 100 milliseconds", result.getMessage());
        assertTrue(logLines(HTTP_LOG_TAG).contains(
                "predict timeout: requested 99 ms is outside the allowed range, applied 100 ms"));
    }

    /**
     * Sets the predict timeout with logging on and nothing else logged, then returns the message
     * of a prediction that timed out against a server that never answers.
     */
    private String timeoutMessageAfterSetting(int timeoutMs) throws Exception {
        server.respondTo(PREDICT_PATH, LocalServer.unanswered());
        sdk.initialize(TOKEN);
        sdk.start("checkout");
        sdk.setLogging(true);
        sdk.setPredictTimeout(timeoutMs);
        sdk.setLogging(false);

        PredictionResponse result = sdk.predict(MODEL).get(15, TimeUnit.SECONDS);

        assertEquals("timeout", result.getStatus());
        return result.getMessage();
    }
}
