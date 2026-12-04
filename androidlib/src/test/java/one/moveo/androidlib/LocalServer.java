package one.moveo.androidlib;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.mockwebserver.SocketPolicy;

/**
 * An HTTP server inside the test process that stands in for both the Event Service and Dolphin.
 * It records every request it receives and answers each path with the response configured for
 * it, or with an empty 200 when none is.
 */
final class LocalServer {
    static final String EVENTS_PATH = "/api/analytic/event";
    static final String LATENCY_PATH = "/api/prediction-latency";
    static final String REMOTE_CONFIG_PATH = "/api/remote-config";

    /** Chooses the response to one request. */
    interface Responder {
        MockResponse respond(RecordedRequest request);
    }

    private static final long POLL_MS = 10;

    private final MockWebServer server = new MockWebServer();
    private final List<RecordedRequest> requests = new CopyOnWriteArrayList<>();
    private final Map<String, Responder> responders = new ConcurrentHashMap<>();

    void start() throws IOException {
        server.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                requests.add(request);
                Responder responder = responders.get(request.getRequestUrl().encodedPath());
                return responder != null ? responder.respond(request) : json(200, "{}");
            }
        });
        server.start();
    }

    void shutdown() throws IOException {
        server.shutdown();
    }

    /** The address to give the SDK as the Event Service's event endpoint. */
    String eventServiceEndpoint() {
        return baseUrl() + EVENTS_PATH;
    }

    /** The address to give the SDK as Dolphin. */
    String dolphinBaseUrl() {
        return baseUrl();
    }

    static String predictPath(String modelId) {
        return "/api/models/" + modelId + "/predict";
    }

    /** Every later request to {@code path} is answered with {@code response}. */
    void respondTo(String path, MockResponse response) {
        responders.put(path, request -> response.clone());
    }

    /** Every later request to {@code path} is answered with what {@code responder} chooses. */
    void respondTo(String path, Responder responder) {
        responders.put(path, responder);
    }

    /**
     * Later requests to {@code path} are answered with {@code responses} in turn, and with the
     * last of them from then on.
     */
    void respondInTurnTo(String path, MockResponse... responses) {
        AtomicInteger next = new AtomicInteger();
        responders.put(path, request ->
                responses[Math.min(next.getAndIncrement(), responses.length - 1)].clone());
    }

    static MockResponse json(int status, String body) {
        return new MockResponse()
                .setResponseCode(status)
                .setHeader("Content-Type", "application/json")
                .setBody(body);
    }

    static MockResponse delayed(long delayMs, MockResponse response) {
        return response.setHeadersDelay(delayMs, TimeUnit.MILLISECONDS);
    }

    /** The request is read and no response is ever sent; the connection stays open. */
    static MockResponse unanswered() {
        return new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE);
    }

    /** The request is read and the connection is then closed without a response. */
    static MockResponse droppedConnection() {
        return new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST);
    }

    List<RecordedRequest> requests() {
        return new ArrayList<>(requests);
    }

    List<RecordedRequest> requestsTo(String path) {
        List<RecordedRequest> matching = new ArrayList<>();
        for (RecordedRequest request : requests) {
            if (path.equals(request.getRequestUrl().encodedPath())) {
                matching.add(request);
            }
        }
        return matching;
    }

    /** Every request received so far except those for the Remote Config. */
    List<RecordedRequest> requestsOtherThanRemoteConfig() {
        List<RecordedRequest> others = new ArrayList<>();
        for (RecordedRequest request : requests) {
            if (!REMOTE_CONFIG_PATH.equals(request.getRequestUrl().encodedPath())) {
                others.add(request);
            }
        }
        return others;
    }

    /** Waits for the first request to {@code path}; fails if none arrives within the timeout. */
    RecordedRequest awaitRequestTo(String path, long timeoutMs) throws InterruptedException {
        return awaitRequestsTo(path, 1, timeoutMs).get(0);
    }

    /**
     * Waits until {@code count} requests to {@code path} have arrived and returns them; fails if
     * fewer arrive within the timeout.
     */
    List<RecordedRequest> awaitRequestsTo(String path, int count, long timeoutMs) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (true) {
            List<RecordedRequest> matching = requestsTo(path);
            if (matching.size() >= count) {
                return matching;
            }
            if (System.nanoTime() >= deadline) {
                throw new AssertionError("Fewer than " + count + " requests to " + path + " within "
                        + timeoutMs + " ms; received: " + describeRequests());
            }
            Thread.sleep(POLL_MS);
        }
    }

    private String baseUrl() {
        return "http://" + server.getHostName() + ":" + server.getPort();
    }

    private String describeRequests() {
        List<String> lines = new ArrayList<>();
        for (RecordedRequest request : requests) {
            lines.add(request.getMethod() + " " + request.getRequestUrl().encodedPath());
        }
        return lines.toString();
    }
}
