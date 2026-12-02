package one.moveo.androidlib;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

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
