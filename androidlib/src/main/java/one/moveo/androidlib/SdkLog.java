package one.moveo.androidlib;

import android.util.Log;

/**
 * Where every line the SDK prints to Logcat goes through. A line is printed only while logging
 * is in effect, which is decided anew for each line: a Remote Config that turns logging on or
 * off applies from the moment it arrives.
 */
final class SdkLog {
    private final EffectiveValues effectiveValues;

    SdkLog(EffectiveValues effectiveValues) {
        this.effectiveValues = effectiveValues;
    }

    void i(String tag, String message) {
        if (effectiveValues.loggingEnabled()) {
            Log.i(tag, message);
        }
    }

    void d(String tag, String message) {
        if (effectiveValues.loggingEnabled()) {
            Log.d(tag, message);
        }
    }

    void e(String tag, String message) {
        if (effectiveValues.loggingEnabled()) {
            Log.e(tag, message);
        }
    }

    void e(String tag, String message, Throwable cause) {
        if (effectiveValues.loggingEnabled()) {
            Log.e(tag, message, cause);
        }
    }
}
