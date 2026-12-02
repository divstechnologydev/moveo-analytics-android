package one.moveo.androidlib;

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
    private static final int NO_TIMED_FLUSH_SECONDS = 3600;

    LocalServer server;
    MoveoOne sdk;

    @Before
    public void startServerAndSdk() throws Exception {
        server = new LocalServer();
        server.start();
        sdk = new MoveoOne(server.eventServiceEndpoint(), server.dolphinBaseUrl());
        // No test leaves a flush timer that fires during a later test. Tests about the flush
        // interval set their own.
        sdk.setFlushInterval(NO_TIMED_FLUSH_SECONDS);
    }

    @After
    public void shutdownServer() throws Exception {
        server.shutdown();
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
