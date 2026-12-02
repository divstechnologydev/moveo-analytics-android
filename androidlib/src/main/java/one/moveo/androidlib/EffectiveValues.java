package one.moveo.androidlib;

/**
 * The one place that decides which predict timeout and max buffer size are in effect: the Option
 * the Integrator set in code if there is one, otherwise the built-in default. Safe to read while another thread
 * changes it.
 */
final class EffectiveValues {
    static final int DEFAULT_PREDICT_TIMEOUT_MS = 500;
    static final int DEFAULT_MAX_BUFFER_SIZE = 500;

    // The allowed ranges. They are fixed here on purpose: nothing read at run time can widen them.
    static final int MIN_PREDICT_TIMEOUT_MS = 100;
    static final int MAX_PREDICT_TIMEOUT_MS = 5000;
    static final int MIN_MAX_BUFFER_SIZE = 10;
    static final int MAX_MAX_BUFFER_SIZE = 5000;

    // Options; null until the Integrator sets one. Guarded by this.
    private Integer predictTimeoutMsOption;
    private Integer maxBufferSizeOption;

    synchronized int predictTimeoutMs() {
        return predictTimeoutMsOption != null ? predictTimeoutMsOption : DEFAULT_PREDICT_TIMEOUT_MS;
    }

    synchronized int maxBufferSize() {
        return maxBufferSizeOption != null ? maxBufferSizeOption : DEFAULT_MAX_BUFFER_SIZE;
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
        maxBufferSizeOption = clamp(requestedEvents, MIN_MAX_BUFFER_SIZE, MAX_MAX_BUFFER_SIZE);
        return maxBufferSizeOption;
    }

    static int clampPredictTimeoutMs(int timeoutMs) {
        return clamp(timeoutMs, MIN_PREDICT_TIMEOUT_MS, MAX_PREDICT_TIMEOUT_MS);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
