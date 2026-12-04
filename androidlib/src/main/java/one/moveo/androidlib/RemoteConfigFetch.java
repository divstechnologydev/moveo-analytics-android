package one.moveo.androidlib;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/**
 * The request that reads an Organization's Remote Config from the Event Service. The host is the
 * one the SDK already sends events to; nothing in a response can change it.
 */
final class RemoteConfigFetch {
    private static final String PATH = "/api/remote-config";
    private static final String PLATFORM = "android";
    // The longest wait to connect, and the longest wait for data.
    private static final int TIMEOUT_MS = 10_000;

    /** What one request came to: a Remote Config, or the reason there is none. */
    static final class Result {
        /** Null when the fetch failed. */
        final RemoteConfig remoteConfig;
        /** Why the fetch failed, for the log; null when it succeeded. */
        final String failure;
        /**
         * Whether the same request might succeed a few seconds later. A 4xx status or an
         * undecodable body would only be given again.
         */
        final boolean mayPassOnRetry;

        private Result(RemoteConfig remoteConfig, String failure, boolean mayPassOnRetry) {
            this.remoteConfig = remoteConfig;
            this.failure = failure;
            this.mayPassOnRetry = mayPassOnRetry;
        }

        private static Result failed(String failure, boolean mayPassOnRetry) {
            return new Result(null, failure, mayPassOnRetry);
        }
    }

    private RemoteConfigFetch() {
    }

    /**
     * Makes one request with {@code token}, on the calling thread, to the host of
     * {@code eventServiceEndpoint}. Every failure is reported in the result; nothing is thrown.
     */
    static Result run(String eventServiceEndpoint, String token) {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(new URL(eventServiceEndpoint), PATH
                    + "?platform=" + PLATFORM
                    + "&lib_version=" + URLEncoder.encode(Constants.libVersion, "UTF-8"));
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("Authorization", token);
            // Not cacheable: an HTTP response cache installed by the app must neither store the
            // Remote Config nor answer with an old one.
            connection.setUseCaches(false);
            // The Token goes to the Event Service only, wherever a response points.
            connection.setInstanceFollowRedirects(false);

            int status = connection.getResponseCode();
            if (status != 200) {
                return Result.failed("status " + status, status >= 500 && status <= 599);
            }
            String body = new String(readAll(connection.getInputStream()), "UTF-8");
            return new Result(RemoteConfig.fromResponseBody(body), null, false);
        } catch (JSONException e) {
            return Result.failed("undecodable body", false);
        } catch (IOException e) {
            // Includes a timeout.
            return Result.failed("no response from the network", true);
        } catch (RuntimeException e) {
            return Result.failed(e.toString(), false);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = in.read(chunk)) != -1) {
                bytes.write(chunk, 0, read);
            }
            return bytes.toByteArray();
        } finally {
            in.close();
        }
    }
}
