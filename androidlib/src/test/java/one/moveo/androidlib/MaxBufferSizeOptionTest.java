package one.moveo.androidlib;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.mockwebserver.RecordedRequest;

public class MaxBufferSizeOptionTest extends SdkTestCase {

    @Test
    public void aFlushIsForcedAtTheMaxBufferSizeThatWasSet() throws Exception {
        sdk.initialize(TOKEN);
        sdk.setMaxBufferSize(25);

        assertEquals(25, eventsInFirstFlushAfterTracking(40));
    }

    @Test
    public void aMaxBufferSizeSetDuringASessionAppliesFromTheNextBufferCheck() throws Exception {
        sdk.initialize(TOKEN);
        sdk.start("checkout");
        trackEvents(29);

        sdk.setMaxBufferSize(40);
        trackEvents(30);

        // 30 events were buffered when the size was set; the 40th forced the flush.
        assertEquals(40, eventsInFirstFlush());
    }

    @Test
    public void loweringTheMaxBufferSizeBelowTheBufferedEventsFlushesOnTheNextTrackedEvent() throws Exception {
        sdk.initialize(TOKEN);
        sdk.start("checkout");
        trackEvents(29);

        sdk.setMaxBufferSize(10);
        // Setting the size does not flush by itself.
        Thread.sleep(300);
        assertEquals(Collections.emptyList(), server.requests());

        trackEvents(1);

        // The 30 events buffered before, and the one that triggered the check.
        assertEquals(31, eventsInFirstFlush());
    }

    @Test
    public void aMaxBufferSizeAtTheLowerLimitIsUsedUnchanged() throws Exception {
        sdk.initialize(TOKEN);
        setMaxBufferSizeWithLoggingOn(10);

        assertEquals(10, eventsInFirstFlushAfterTracking(20));
        assertEquals(Collections.emptyList(), logLines(MoveoOne.TAG));
    }

    @Test
    public void aMaxBufferSizeBelowTheLowerLimitIsClampedToItAndLogged() throws Exception {
        sdk.initialize(TOKEN);
        setMaxBufferSizeWithLoggingOn(9);

        assertEquals(10, eventsInFirstFlushAfterTracking(20));
        assertEquals(
                Collections.singletonList(
                        "max buffer size: requested 9 events is outside the allowed range, applied 10 events"),
                logLines(MoveoOne.TAG));
    }

    @Test
    public void aMaxBufferSizeAtTheUpperLimitIsUsedUnchanged() throws Exception {
        sdk.initialize(TOKEN);
        setMaxBufferSizeWithLoggingOn(5_000);

        assertEquals(5_000, eventsInFirstFlushAfterTracking(5_010));
        assertEquals(Collections.emptyList(), logLines(MoveoOne.TAG));
    }

    @Test
    public void aMaxBufferSizeAboveTheUpperLimitIsClampedToItAndLogged() throws Exception {
        sdk.initialize(TOKEN);
        setMaxBufferSizeWithLoggingOn(5_001);

        assertEquals(5_000, eventsInFirstFlushAfterTracking(5_010));
        assertEquals(
                Collections.singletonList(
                        "max buffer size: requested 5001 events is outside the allowed range, applied 5000 events"),
                logLines(MoveoOne.TAG));
    }

    @Test
    public void aClampedMaxBufferSizeIsNotLoggedWhileLoggingIsOff() {
        sdk.setMaxBufferSize(9);

        assertEquals(Collections.emptyList(), logLines(MoveoOne.TAG));
    }

    @Test
    public void theOptionsCanBeChangedFromAnotherThreadWhileEventsAreTracked() throws Exception {
        sdk.initialize(TOKEN);
        AtomicBoolean stop = new AtomicBoolean();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread changer = new Thread(() -> {
            try {
                while (!stop.get()) {
                    sdk.setMaxBufferSize(10);
                    sdk.setPredictTimeout(100);
                    sdk.setMaxBufferSize(20);
                    sdk.setPredictTimeout(5_000);
                }
            } catch (Throwable t) {
                failure.set(t);
            }
        });
        changer.start();
        try {
            sdk.start("checkout");
            trackEvents(1_999);
        } finally {
            stop.set(true);
            changer.join(5_000);
        }

        assertFalse("the thread changing the Options did not finish", changer.isAlive());
        assertNull(failure.get());
        // Every buffer check saw one of the two sizes, so no flush is smaller than 10 or larger
        // than 20, and at most 19 events are still buffered.
        List<RecordedRequest> flushes = awaitFlushedEvents(2_000 - 19);
        for (RecordedRequest flush : flushes) {
            int events = bodyOf(flush).getJSONArray("events").length();
            assertTrue("a flush carried " + events + " events", events >= 10 && events <= 20);
        }
    }

    /** Turns logging on only around the setter, so the clamp line is the only one logged. */
    private void setMaxBufferSizeWithLoggingOn(int size) {
        sdk.setLogging(true);
        sdk.setMaxBufferSize(size);
        sdk.setLogging(false);
    }

    /**
     * Starts a session and tracks until {@code total} events have been buffered, the session-start
     * event included, then returns how many the first flush carried. A flush empties the buffer,
     * so that number is the buffer size at which the flush was forced.
     */
    private int eventsInFirstFlushAfterTracking(int total) throws Exception {
        sdk.start("checkout");
        trackEvents(total - 1);
        return eventsInFirstFlush();
    }

    private int eventsInFirstFlush() throws Exception {
        RecordedRequest flush = server.awaitRequestTo(LocalServer.EVENTS_PATH, 5_000);
        return bodyOf(flush).getJSONArray("events").length();
    }

    private void trackEvents(int count) {
        for (int i = 0; i < count; i++) {
            sdk.track("checkout", tap("button-" + i));
        }
    }

    /** Waits until the flushes received carry at least {@code atLeast} events, and returns them. */
    private List<RecordedRequest> awaitFlushedEvents(int atLeast) throws Exception {
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (true) {
            List<RecordedRequest> flushes = server.requestsTo(LocalServer.EVENTS_PATH);
            int events = 0;
            for (RecordedRequest flush : flushes) {
                events += bodyOf(flush).getJSONArray("events").length();
            }
            if (events >= atLeast) {
                return flushes;
            }
            if (System.nanoTime() >= deadline) {
                throw new AssertionError("Only " + events + " events flushed, expected at least " + atLeast);
            }
            Thread.sleep(20);
        }
    }
}
