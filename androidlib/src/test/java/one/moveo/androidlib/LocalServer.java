package one.moveo.androidlib;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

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

    private static final long POLL_MS = 10;

    private final MockWebServer server = new MockWebServer();
    private final List<RecordedRequest> requests = new CopyOnWriteArrayList<>();
    private final Map<String, MockResponse> responses = new ConcurrentHashMap<>();

    void start() throws IOException {
        server.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                requests.add(request);
                MockResponse configured = responses.get(request.getRequestUrl().encodedPath());
                return configured != null ? configured.clone() : json(200, "{}");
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
        responses.put(path, response);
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

    /** Waits for the first request to {@code path}; fails if none arrives within the timeout. */
    RecordedRequest awaitRequestTo(String path, long timeoutMs) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (true) {
            List<RecordedRequest> matching = requestsTo(path);
            if (!matching.isEmpty()) {
                return matching.get(0);
            }
            if (System.nanoTime() >= deadline) {
                throw new AssertionError("No request to " + path + " within " + timeoutMs
                        + " ms; received: " + describeRequests());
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
