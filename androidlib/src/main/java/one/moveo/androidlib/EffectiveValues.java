package one.moveo.androidlib;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * The one place that decides which predict timeout and max buffer size are in effect: the Remote
 * Config value if one is set, otherwise the Option the Integrator set in code, otherwise the
 * built-in default. It also holds the Token, so that the Token sent on requests and the Token
 * whose Remote Config is in effect are one value and cannot disagree. Safe to read while another
 * thread changes it.
 */
final class EffectiveValues {
    static final int DEFAULT_PREDICT_TIMEOUT_MS = 500;
    static final int DEFAULT_MAX_BUFFER_SIZE = 500;

    // The allowed ranges, for Options and for values received in a Remote Config alike. They are
    // fixed here on purpose: nothing read at run time can widen them.
    static final int MIN_PREDICT_TIMEOUT_MS = 100;
    static final int MAX_PREDICT_TIMEOUT_MS = 5000;
    static final int MIN_MAX_BUFFER_SIZE = 10;
    static final int MAX_MAX_BUFFER_SIZE = 5000;

    // Everything below is guarded by this.

    // The Token in use: sent on every request, and the one whose Remote Config is in use or awaited.
    private String token = "";

    // Options; null until the Integrator sets one.
    private Integer predictTimeoutMsOption;
    private Integer maxBufferSizeOption;

    // The Remote Config fetched for the Token in this launch. Null until a fetch succeeds, which
    // reads as version 0 with nothing set.
    private RemoteConfig remoteConfig;

    /** What one {@code predict} call runs under, all taken at the same moment. */
    static final class ForOnePredict {
        final String token;
        final int predictTimeoutMs;

        private ForOnePredict(String token, int predictTimeoutMs) {
            this.token = token;
            this.predictTimeoutMs = predictTimeoutMs;
        }
    }

    synchronized String token() {
        return token;
    }

    /**
     * The Token and the predict timeout for one {@code predict} call, taken together so that a
     * Token change meanwhile cannot leave one Token beside the timeout of another.
     */
    synchronized ForOnePredict forOnePredict() {
        return new ForOnePredict(token, predictTimeoutMs());
    }

    synchronized int predictTimeoutMs() {
        if (remoteConfig != null && remoteConfig.predictTimeoutMs != null) {
            return remoteConfig.predictTimeoutMs;
        }
        return predictTimeoutMsOption != null ? predictTimeoutMsOption : DEFAULT_PREDICT_TIMEOUT_MS;
    }

    synchronized int maxBufferSize() {
        if (remoteConfig != null && remoteConfig.maxBufferSize != null) {
            return remoteConfig.maxBufferSize;
        }
        return maxBufferSizeOption != null ? maxBufferSizeOption : DEFAULT_MAX_BUFFER_SIZE;
    }

    /**
     * One line per effective value, stating the value and where it comes from, all taken at the
     * same moment.
     */
    synchronized List<String> logDescription() {
        return Arrays.asList(
                "predict timeout: " + predictTimeoutMs() + " ms ("
                        + source(remoteConfig != null ? remoteConfig.predictTimeoutMs : null, predictTimeoutMsOption) + ")",
                "max buffer size: " + maxBufferSize() + " events ("
                        + source(remoteConfig != null ? remoteConfig.maxBufferSize : null, maxBufferSizeOption) + ")");
    }

    private static String source(Object remote, Object option) {
        return remote != null ? "Remote Config" : option != null ? "Option" : "default";
    }

    /**
     * Sets the predict timeout Option and returns the value applied, which differs from
     * {@code requestedMs} when that was outside the allowed range.
     */
    synchronized int setPredictTimeoutOption(int requestedMs) {
        predictTimeoutMsOption = clampPredictTimeoutMs(requestedMs);
        return predictTimeoutMsOption;
    }

    /**
     * Sets the max buffer size Option and returns the value applied, which differs from
     * {@code requestedEvents} when that was outside the allowed range.
     */
    synchronized int setMaxBufferSizeOption(int requestedEvents) {
        maxBufferSizeOption = clampMaxBufferSize(requestedEvents);
        return maxBufferSizeOption;
    }

    /**
     * Makes {@code token} the Token in use. A Remote Config that was fetched for another Token is
     * dropped in the same step; returns whether one was.
     */
    synchronized boolean use(String token) {
        boolean sameToken = Objects.equals(this.token, token);
        this.token = token;
        if (sameToken || remoteConfig == null) {
            return false;
        }
        remoteConfig = null;
        return true;
    }

    /**
     * Whether a fetch for {@code token} is still worth making: it is the Token in use, and no
     * Remote Config has been fetched for it in this launch.
     */
    synchronized boolean awaitsRemoteConfig(String token) {
        return Objects.equals(this.token, token) && remoteConfig == null;
    }

    /**
     * Puts a fetched Remote Config into effect as a whole. One fetched for a Token no longer in
     * use is discarded; returns whether it was applied.
     */
    synchronized boolean apply(RemoteConfig fetched, String fetchedForToken) {
        if (!Objects.equals(token, fetchedForToken)) {
            return false;
        }
        remoteConfig = fetched;
        return true;
    }

    static int clampPredictTimeoutMs(long timeoutMs) {
        return clamp(timeoutMs, MIN_PREDICT_TIMEOUT_MS, MAX_PREDICT_TIMEOUT_MS);
    }

    static int clampMaxBufferSize(long events) {
        return clamp(events, MIN_MAX_BUFFER_SIZE, MAX_MAX_BUFFER_SIZE);
    }

    private static int clamp(long value, int min, int max) {
        return (int) Math.max(min, Math.min(max, value));
    }
}
