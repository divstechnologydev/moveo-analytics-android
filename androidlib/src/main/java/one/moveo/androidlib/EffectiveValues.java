package one.moveo.androidlib;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * The one place that decides which value is in effect for each setting the Remote Config
 * covers: the Remote Config value if one is set, otherwise the Option the Integrator set in
 * code, otherwise the built-in default. It also holds the Token, so that the Token sent on requests and the Token
 * whose Remote Config is in effect are one value and cannot disagree. Safe to read while another
 * thread changes it.
 */
final class EffectiveValues {
    static final int DEFAULT_PREDICT_TIMEOUT_MS = 500;
    static final int DEFAULT_MAX_BUFFER_SIZE = 500;
    static final int DEFAULT_FLUSH_INTERVAL_SECONDS = 10;
    static final boolean DEFAULT_LOGGING_ENABLED = false;
    static final boolean DEFAULT_LATENCY_TRACKING_ENABLED = true;

    // The allowed ranges. They are fixed here on purpose: nothing read at run time can widen
    // them. The first two apply to Options and to values received in a Remote Config alike.
    static final int MIN_PREDICT_TIMEOUT_MS = 100;
    static final int MAX_PREDICT_TIMEOUT_MS = 5000;
    static final int MIN_MAX_BUFFER_SIZE = 10;
    static final int MAX_MAX_BUFFER_SIZE = 5000;
    // For a received value only: the flush interval Option is not clamped.
    static final int MIN_FLUSH_INTERVAL_MS = 1000;
    static final int MAX_FLUSH_INTERVAL_MS = 300_000;

    // Everything below is guarded by this.

    // The Token in use: sent on every request, and the one whose Remote Config is in use or awaited.
    private String token = "";

    // Options; null until the Integrator sets one.
    private Integer predictTimeoutMsOption;
    private Integer maxBufferSizeOption;
    // In whole seconds, as the Integrator gave it.
    private Integer flushIntervalSecondsOption;
    private Boolean loggingEnabledOption;
    private Boolean latencyTrackingEnabledOption;

    // Whether the Integrator left Remote Config on. While it is off no Remote Config is fetched,
    // held or put into effect.
    private boolean remoteConfigEnabled = true;

    // The Remote Config fetched for the Token in this launch. Null until a fetch succeeds and
    // whenever Remote Config is off, which reads as version 0 with nothing set.
    private RemoteConfig remoteConfig;

    /** What one {@code predict} call runs under, all taken at the same moment. */
    static final class ForOnePredict {
        final String token;
        final int predictTimeoutMs;
        // 0 when no Remote Config has been fetched for the Token in this launch.
        final long remoteConfigVersion;

        private ForOnePredict(String token, int predictTimeoutMs, long remoteConfigVersion) {
            this.token = token;
            this.predictTimeoutMs = predictTimeoutMs;
            this.remoteConfigVersion = remoteConfigVersion;
        }
    }

    /** The Remote Config to read values from: the one fetched, or one with nothing set. */
    private RemoteConfig remote() {
        return remoteConfig != null ? remoteConfig : RemoteConfig.NOTHING_SET;
    }

    synchronized String token() {
        return token;
    }

    /**
     * The Token, the predict timeout and the Remote Config version for one {@code predict} call,
     * taken together so that neither a Token change nor a Remote Config arriving meanwhile can
     * leave the Token, timeout or version of one beside those of another.
     */
    synchronized ForOnePredict forOnePredict() {
        return new ForOnePredict(token, predictTimeoutMs(), remote().version);
    }

    synchronized int predictTimeoutMs() {
        Integer remote = remote().predictTimeoutMs;
        if (remote != null) {
            return remote;
        }
        return predictTimeoutMsOption != null ? predictTimeoutMsOption : DEFAULT_PREDICT_TIMEOUT_MS;
    }

    synchronized int maxBufferSize() {
        Integer remote = remote().maxBufferSize;
        if (remote != null) {
            return remote;
        }
        return maxBufferSizeOption != null ? maxBufferSizeOption : DEFAULT_MAX_BUFFER_SIZE;
    }

    /**
     * The flush interval in milliseconds: how long the flush timer is scheduled for. The Remote
     * Config holds it in milliseconds and the Option in whole seconds; this is either.
     */
    synchronized long flushIntervalMs() {
        Integer remoteMs = remote().flushIntervalMs;
        if (remoteMs != null) {
            return remoteMs;
        }
        int seconds = flushIntervalSecondsOption != null ? flushIntervalSecondsOption : DEFAULT_FLUSH_INTERVAL_SECONDS;
        return seconds * 1000L;
    }

    synchronized boolean loggingEnabled() {
        Boolean remote = remote().loggingEnabled;
        if (remote != null) {
            return remote;
        }
        return loggingEnabledOption != null ? loggingEnabledOption : DEFAULT_LOGGING_ENABLED;
    }

    synchronized boolean latencyTrackingEnabled() {
        Boolean remote = remote().latencyTrackingEnabled;
        if (remote != null) {
            return remote;
        }
        return latencyTrackingEnabledOption != null ? latencyTrackingEnabledOption : DEFAULT_LATENCY_TRACKING_ENABLED;
    }

    /**
     * One line per effective value, stating the value and where it comes from, all taken at the
     * same moment.
     */
    synchronized List<String> logDescription() {
        RemoteConfig remote = remote();
        return Arrays.asList(
                "predict timeout: " + predictTimeoutMs() + " ms ("
                        + source(remote.predictTimeoutMs, predictTimeoutMsOption) + ")",
                "max buffer size: " + maxBufferSize() + " events ("
                        + source(remote.maxBufferSize, maxBufferSizeOption) + ")",
                "flush interval: " + flushIntervalMs() + " ms ("
                        + source(remote.flushIntervalMs, flushIntervalSecondsOption) + ")",
                "logging: " + onOrOff(loggingEnabled()) + " ("
                        + source(remote.loggingEnabled, loggingEnabledOption) + ")",
                "latency tracking: " + onOrOff(latencyTrackingEnabled()) + " ("
                        + source(remote.latencyTrackingEnabled, latencyTrackingEnabledOption) + ")");
    }

    private static String onOrOff(boolean enabled) {
        return enabled ? "on" : "off";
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

    /** Sets the flush interval Option, in whole seconds. It is not clamped. */
    synchronized void setFlushIntervalOption(int seconds) {
        flushIntervalSecondsOption = seconds;
    }

    synchronized void setLoggingOption(boolean enabled) {
        loggingEnabledOption = enabled;
    }

    synchronized void setLatencyTrackingOption(boolean enabled) {
        latencyTrackingEnabledOption = enabled;
    }

    /**
     * Makes {@code token} the Token in use and turns Remote Config on or off. A Remote Config
     * that was fetched for another Token, or that is held as Remote Config is turned off, is
     * dropped in the same step; returns whether one was.
     */
    synchronized boolean use(String token, boolean remoteConfigEnabled) {
        boolean keepsRemoteConfig = remoteConfigEnabled && Objects.equals(this.token, token);
        this.token = token;
        this.remoteConfigEnabled = remoteConfigEnabled;
        if (keepsRemoteConfig || remoteConfig == null) {
            return false;
        }
        remoteConfig = null;
        return true;
    }

    /**
     * Whether a fetch for {@code token} is still worth making: Remote Config is on,
     * {@code token} is the Token in use, and no Remote Config has been fetched for it in this
     * launch.
     */
    synchronized boolean awaitsRemoteConfig(String token) {
        return remoteConfigEnabled && Objects.equals(this.token, token) && remoteConfig == null;
    }

    /**
     * Puts a fetched Remote Config into effect as a whole. One fetched for a Token no longer in
     * use, or arriving after Remote Config was turned off, is discarded; returns whether it was
     * applied.
     */
    synchronized boolean apply(RemoteConfig fetched, String fetchedForToken) {
        if (!remoteConfigEnabled || !Objects.equals(token, fetchedForToken)) {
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

    static int clampFlushIntervalMs(long intervalMs) {
        return clamp(intervalMs, MIN_FLUSH_INTERVAL_MS, MAX_FLUSH_INTERVAL_MS);
    }

    private static int clamp(long value, int min, int max) {
        return (int) Math.max(min, Math.min(max, value));
    }
}
