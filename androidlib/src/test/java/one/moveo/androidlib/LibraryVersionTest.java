package one.moveo.androidlib;

import static org.junit.Assert.assertEquals;

import org.json.JSONObject;
import org.junit.Test;

import okhttp3.mockwebserver.RecordedRequest;

/** The library version the SDK reports is the version that is released. */
public class LibraryVersionTest extends SdkTestCase {
    private static final String RELEASED_VERSION = "1.1.0";

    @Test
    public void theRemoteConfigRequestReportsTheReleasedVersion() throws Exception {
        sdk.initialize(TOKEN);

        RecordedRequest request = server.awaitRequestTo(LocalServer.REMOTE_CONFIG_PATH, 5_000);

        assertEquals(RELEASED_VERSION, request.getRequestUrl().queryParameter("lib_version"));
    }

    @Test
    public void theSessionStartEventReportsTheReleasedVersion() throws Exception {
        sdk.initialize(TOKEN, false);
        sdk.setFlushInterval(1);
        sdk.start("checkout");
        sdk.track("checkout", tap("pay"));

        RecordedRequest flush = server.awaitRequestTo(LocalServer.EVENTS_PATH, 5_000);

        JSONObject sessionStart = bodyOf(flush).getJSONArray("events").getJSONObject(0);
        assertEquals("start_session", sessionStart.getString("type"));
        assertEquals(RELEASED_VERSION, sessionStart.getJSONObject("meta").getString("libVersion"));
    }
}
