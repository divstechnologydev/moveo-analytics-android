package one.moveo.androidlib;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import okhttp3.mockwebserver.RecordedRequest;

public class FlushTest extends SdkTestCase {

    @Test
    public void reachingTheMaxBufferSizeFlushesToTheEventServiceWithTheToken() throws Exception {
        sdk.initialize(TOKEN);
        sdk.start("checkout");
        // The session-start event is the first of the 500.
        for (int i = 0; i < 499; i++) {
            sdk.track("checkout", tap("button-" + i));
        }

        RecordedRequest flush = server.awaitRequestTo(LocalServer.EVENTS_PATH, 5_000);

        assertEquals("POST", flush.getMethod());
        assertEquals(TOKEN, flush.getHeader("Authorization"));
        assertEquals(500, bodyOf(flush).getJSONArray("events").length());
    }

    @Test
    public void eventsBelowTheMaxBufferSizeAreFlushedAfterTheFlushInterval() throws Exception {
        sdk.initialize(TOKEN);
        sdk.setFlushInterval(1);
        long startedAt = System.nanoTime();
        sdk.start("checkout");
        sdk.track("checkout", tap("pay"));

        RecordedRequest flush = server.awaitRequestTo(LocalServer.EVENTS_PATH, 5_000);
        long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;

        assertTrue("flushed after " + elapsedMs + " ms, before the 1 s interval", elapsedMs >= 900);
        assertEquals(TOKEN, flush.getHeader("Authorization"));
        assertEquals(2, bodyOf(flush).getJSONArray("events").length());
    }
}
