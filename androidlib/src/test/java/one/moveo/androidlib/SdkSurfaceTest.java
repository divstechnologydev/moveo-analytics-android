package one.moveo.androidlib;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.concurrent.TimeUnit;

public class SdkSurfaceTest extends SdkTestCase {

    @Test
    public void getInstanceReturnsTheSameSharedInstance() {
        assertSame(MoveoOne.getInstance(), MoveoOne.getInstance());
    }

    @Test
    public void theSdkCannotBeConstructedFromOutsideItsPackage() {
        assertEquals(0, MoveoOne.class.getConstructors().length);
    }

    @Test
    public void theProductionAddressesKeepTheirNamesAndValues() {
        assertEquals("https://api.moveo.one/api/analytic/event", MoveoOne.API_ENDPOINT);
        assertEquals("https://dolphin-prod-229920351162.europe-west1.run.app", Constants.DOLPHIN_BASE_URL);
    }

    @Test
    public void thePredictTimeoutAndMaxBufferSizeSettersArePublic() throws Exception {
        assertPublicVoid(MoveoOne.class.getMethod("setPredictTimeout", int.class));
        assertPublicVoid(MoveoOne.class.getMethod("setMaxBufferSize", int.class));
    }

    @Test
    public void theExistingInitializeAndSettersKeepTheirSignatures() throws Exception {
        assertPublicVoid(MoveoOne.class.getMethod("initialize", String.class));
        assertPublicVoid(MoveoOne.class.getMethod("setFlushInterval", int.class));
        assertPublicVoid(MoveoOne.class.getMethod("setLogging", boolean.class));
        assertPublicVoid(MoveoOne.class.getMethod("calculateLatency", boolean.class));
    }

    @Test
    public void thePublicPredictionHelperKeepsItsSignatureAndGainsAFormThatTakesTheTimeout() throws Exception {
        Method existing = Util.class.getMethod("performPredictionRequest",
                String.class, String.class, List.class, String.class);
        Method withTimeout = Util.class.getMethod("performPredictionRequest",
                String.class, String.class, List.class, String.class, int.class);

        for (Method helper : new Method[] {existing, withTimeout}) {
            assertTrue(helper.toString(), Modifier.isPublic(helper.getModifiers()));
            assertTrue(helper.toString(), Modifier.isStatic(helper.getModifiers()));
            assertEquals(PredictionResponse.class, helper.getReturnType());
        }
    }

    private static void assertPublicVoid(Method method) {
        assertTrue(method.toString(), Modifier.isPublic(method.getModifiers()));
        assertEquals(void.class, method.getReturnType());
    }

    @Test
    public void withLoggingOnTheSdkLogsWhatItDoesAndTheRequestsItSends() throws Exception {
        sdk.setLogging(true);

        sdk.initialize(TOKEN);
        sdk.start("checkout");
        sdk.predict("model-1").get(5, TimeUnit.SECONDS);

        List<String> sdkLines = logLines(MoveoOne.TAG);
        assertTrue(sdkLines.toString(), sdkLines.contains("Initialized"));
        List<String> httpLines = logLines(HTTP_LOG_TAG);
        assertTrue(httpLines.toString(), httpLines.contains(
                "Attempting prediction request for model: model-1 with 1 events"));
    }
}
