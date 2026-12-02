package one.moveo.androidlib;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * The values an Organization holds in Moveo One, as fetched from the Event Service, already
 * clamped to the allowed ranges. A value that is not set is null. Held in memory only.
 */
final class RemoteConfig {
    /** What holds until a fetch succeeds: version 0 with nothing set. */
    static final RemoteConfig NOTHING_SET = new RemoteConfig(0, null, null, null, null, null);

    final long version;
    final Integer predictTimeoutMs;
    final Integer maxBufferSize;
    final Integer flushIntervalMs;
    final Boolean loggingEnabled;
    final Boolean latencyTrackingEnabled;

    private RemoteConfig(long version, Integer predictTimeoutMs, Integer maxBufferSize,
                         Integer flushIntervalMs, Boolean loggingEnabled, Boolean latencyTrackingEnabled) {
        this.version = version;
        this.predictTimeoutMs = predictTimeoutMs;
        this.maxBufferSize = maxBufferSize;
        this.flushIntervalMs = flushIntervalMs;
        this.loggingEnabled = loggingEnabled;
        this.latencyTrackingEnabled = latencyTrackingEnabled;
    }

    /**
     * Reads a response body. Unknown fields are ignored, and so is a known field of the wrong
     * type: a number that is not whole, or anything but true or false for a switch.
     *
     * @throws JSONException when the body is not a JSON object
     */
    static RemoteConfig fromResponseBody(String body) throws JSONException {
        JSONObject fields = new JSONObject(body);
        Long version = wholeNumber(fields, "version");
        Long predictTimeoutMs = wholeNumber(fields, "predict_timeout_ms");
        Long maxBufferSize = wholeNumber(fields, "max_buffer_size");
        Long flushIntervalMs = wholeNumber(fields, "flush_interval_ms");
        return new RemoteConfig(
                version != null ? version : 0,
                predictTimeoutMs != null ? EffectiveValues.clampPredictTimeoutMs(predictTimeoutMs) : null,
                maxBufferSize != null ? EffectiveValues.clampMaxBufferSize(maxBufferSize) : null,
                flushIntervalMs != null ? EffectiveValues.clampFlushIntervalMs(flushIntervalMs) : null,
                trueOrFalse(fields, "logging_enabled"),
                trueOrFalse(fields, "latency_tracking_enabled"));
    }

    private static Boolean trueOrFalse(JSONObject fields, String key) {
        // The numbers 0 and 1 and the text "true" are not true or false.
        Object value = fields.opt(key);
        return value instanceof Boolean ? (Boolean) value : null;
    }

    private static Long wholeNumber(JSONObject fields, String key) {
        Object value = fields.opt(key);
        if (value instanceof Integer || value instanceof Long) {
            return ((Number) value).longValue();
        }
        if (value instanceof Double) {
            // A whole number may arrive written as 500.0, or too large for a long.
            double number = (Double) value;
            if (number == Math.rint(number) && !Double.isInfinite(number)) {
                return (long) number;
            }
        }
        return null;
    }
}
