package one.moveo.androidlib;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * The values an Organization holds in Moveo One, as fetched from the Event Service, already
 * clamped to the allowed ranges. A value that is not set is null. Held in memory only.
 */
final class RemoteConfig {
    final long version;
    final Integer predictTimeoutMs;
    final Integer maxBufferSize;

    private RemoteConfig(long version, Integer predictTimeoutMs, Integer maxBufferSize) {
        this.version = version;
        this.predictTimeoutMs = predictTimeoutMs;
        this.maxBufferSize = maxBufferSize;
    }

    /**
     * Reads a response body. Unknown fields are ignored, and so is a known field of the wrong
     * type: anything but a whole number.
     *
     * @throws JSONException when the body is not a JSON object
     */
    static RemoteConfig fromResponseBody(String body) throws JSONException {
        JSONObject fields = new JSONObject(body);
        Long version = wholeNumber(fields, "version");
        Long predictTimeoutMs = wholeNumber(fields, "predict_timeout_ms");
        Long maxBufferSize = wholeNumber(fields, "max_buffer_size");
        return new RemoteConfig(
                version != null ? version : 0,
                predictTimeoutMs != null ? EffectiveValues.clampPredictTimeoutMs(predictTimeoutMs) : null,
                maxBufferSize != null ? EffectiveValues.clampMaxBufferSize(maxBufferSize) : null);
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
