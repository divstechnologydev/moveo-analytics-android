package one.moveo.androidlib;

import static one.moveo.androidlib.Constants.MoveoOneEventType.START_SESSION;
import static one.moveo.androidlib.Constants.MoveoOneEventType.TRACK;
import static one.moveo.androidlib.Constants.MoveoOneEventType.UPDATE_METADATA;

import android.os.Build;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Timer;
import java.util.TimerTask;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;




public class MoveoOne {
    public static final String TAG = "MOVEO_ONE";
    public static final String API_ENDPOINT = "https://api.moveo.one/api/analytic/event";

    private static final String REMOTE_CONFIG_THREAD_NAME = "MoveoOneRemoteConfig";

    // How long after a Remote Config fetch that failed in a way that may pass it is tried again.
    private static final long REMOTE_CONFIG_RETRY_DELAY_MS = 5_000;

    private static final MoveoOne instance = new MoveoOne(API_ENDPOINT, Constants.DOLPHIN_BASE_URL);
    private final List<MoveoOneEntity> buffer = new ArrayList<>();

    // Background work below Android 7. One per SDK instance, so instances built by tests share nothing.
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final String eventServiceEndpoint;
    private final String dolphinBaseUrl;
    private final long remoteConfigRetryDelayMs;

    private Timer flushTimer = null;
    private boolean started = false;
    private String context = "";
    private String sessionId = "";
    private boolean customPush = false;

    // The Token, the Options and the fetched Remote Config, and so the value in effect for each
    // setting the Remote Config covers, read at each use.
    private final EffectiveValues effectiveValues = new EffectiveValues();

    // Every line this instance prints to Logcat, from here and from the HTTP helper.
    private final SdkLog sdkLog = new SdkLog(effectiveValues);

    /**
     * The test seam: builds an SDK that sends events to {@code eventServiceEndpoint} and asks
     * {@code dolphinBaseUrl} for predictions. Integrators get the shared instance from
     * {@link #getInstance()}, which uses the fixed production addresses.
     */
    MoveoOne(String eventServiceEndpoint, String dolphinBaseUrl) {
        this(eventServiceEndpoint, dolphinBaseUrl, REMOTE_CONFIG_RETRY_DELAY_MS);
    }

    /**
     * As {@link #MoveoOne(String, String)}, with a shortened Remote Config retry delay so that
     * tests do not wait 5 seconds. The Remote Config is read from the host of
     * {@code eventServiceEndpoint}.
     */
    MoveoOne(String eventServiceEndpoint, String dolphinBaseUrl, long remoteConfigRetryDelayMs) {
        this.eventServiceEndpoint = eventServiceEndpoint;
        this.dolphinBaseUrl = dolphinBaseUrl;
        this.remoteConfigRetryDelayMs = remoteConfigRetryDelayMs;
    }

    public static MoveoOne getInstance() {
        return instance;
    }

    /** The log of this instance, for the HTTP helper's public methods. */
    SdkLog sdkLog() {
        return sdkLog;
    }

    /** Sets the Token the SDK identifies itself with, with Remote Config on. */
    public void initialize(String token) {
        initialize(token, true);
    }

    /**
     * Sets the Token the SDK identifies itself with, and turns Remote Config on or off. With it
     * off the SDK never asks for the Organization's Remote Config, and only the values set in
     * code and the built-in defaults apply.
     *
     * @param token The Token of the Organization
     * @param remoteConfigEnabled Whether the SDK fetches and obeys the Organization's Remote Config
     */
    public void initialize(String token, boolean remoteConfigEnabled) {
        boolean dropped = effectiveValues.use(token, remoteConfigEnabled);
        log("Initialized");
        if (!remoteConfigEnabled) {
            log("Remote Config is off");
        }
        if (dropped) {
            log("Remote Config dropped");
            logEffectiveValues();
        }
        startRemoteConfigFetch(token);
    }

    /**
     * Starts a background fetch of the Remote Config for {@code token}, unless there is nothing
     * to fetch: Remote Config is off, or the Token is empty, is no longer the one in use, or
     * already has its Remote Config.
     * A fetch that fails in a way that may pass is tried once more after the retry delay.
     *
     * The fetch has a thread of its own, so that nothing waits for it: not the caller, and not
     * the events sent on the single background thread below Android 7. The thread is a daemon
     * and does not keep the app's process alive.
     */
    private void startRemoteConfigFetch(String token) {
        if (token == null || token.trim().isEmpty() || !effectiveValues.awaitsRemoteConfig(token)) {
            return;
        }
        Thread thread = new Thread(() -> {
            try {
                boolean mayPassOnRetry = fetchRemoteConfigOnce(token);
                if (!mayPassOnRetry) {
                    return;
                }
                Thread.sleep(remoteConfigRetryDelayMs);
                if (effectiveValues.awaitsRemoteConfig(token)) {
                    fetchRemoteConfigOnce(token);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException e) {
                // Nothing from the fetch may reach the Integrator's code, or end the app.
                log("Remote Config fetch failed: " + e);
            }
        }, REMOTE_CONFIG_THREAD_NAME);
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * Makes one Remote Config request for {@code token} and puts the answer into effect, unless
     * the Token has changed or Remote Config has been turned off meanwhile. Returns whether the
     * request failed in a way that may pass.
     */
    private boolean fetchRemoteConfigOnce(String token) {
        RemoteConfigFetch.Result result = RemoteConfigFetch.run(eventServiceEndpoint, token);
        if (result.remoteConfig == null) {
            log("Remote Config fetch failed: " + result.failure);
            return result.mayPassOnRetry;
        }
        if (effectiveValues.apply(result.remoteConfig, token)) {
            log("Remote Config version " + result.remoteConfig.version + " received");
            logEffectiveValues();
        }
        return false;
    }

    /** Logs each effective value and where it comes from. */
    private void logEffectiveValues() {
        for (String line : effectiveValues.logDescription()) {
            log(line);
        }
    }

    /**
     * Turns the SDK's Logcat output on or off. Off unless set. A value set in the Organization's
     * Remote Config is used in preference to this one.
     */
    public void setLogging(boolean logging) {
        effectiveValues.setLoggingOption(logging);
        logEffectiveValues();
    }

    /**
     * Sets the flush interval in whole seconds: how long buffered events wait before they are
     * sent. 10 seconds unless set. A value set in the Organization's Remote Config is used in
     * preference to this one. Applies from the next time the flush timer is scheduled.
     */
    public void setFlushInterval(int flushInterval) {
        effectiveValues.setFlushIntervalOption(flushInterval);
        logEffectiveValues();
    }

    /**
     * Turns latency tracking on or off: whether a prediction latency report is sent after each
     * {@code predict}. On unless set. A value set in the Organization's Remote Config is used in
     * preference to this one.
     */
    public void calculateLatency(boolean calculateLatency) {
        effectiveValues.setLatencyTrackingOption(calculateLatency);
        logEffectiveValues();
    }

    /**
     * Sets the predict timeout in milliseconds: the longest {@code predict} waits to connect, and
     * the longest it waits for data from the server. Allowed range 100 to 5000; a value outside
     * it is clamped to the nearest limit. Applies from the next {@code predict} call.
     *
     * @param timeoutMs The predict timeout in milliseconds
     */
    public void setPredictTimeout(int timeoutMs) {
        int applied = effectiveValues.setPredictTimeoutOption(timeoutMs);
        if (applied != timeoutMs) {
            log("predict timeout: requested " + timeoutMs + " ms is outside the allowed range, applied " + applied + " ms");
        }
        logEffectiveValues();
    }

    /**
     * Sets the max buffer size: the number of buffered events at which a flush is forced.
     * Allowed range 10 to 5000; a value outside it is clamped to the nearest limit. Applies from
     * the next tracked event.
     *
     * @param size The max buffer size in events
     */
    public void setMaxBufferSize(int size) {
        int applied = effectiveValues.setMaxBufferSizeOption(size);
        if (applied != size) {
            log("max buffer size: requested " + size + " events is outside the allowed range, applied " + applied + " events");
        }
        logEffectiveValues();
    }



    public boolean isCustomFlush() {
        return this.customPush;
    }

    public void start(String context) {
        start(context, null);
    }

    public void start(String context, Map<String, String> metadata) {
        log("start");
        if (!this.started) {
            this.flushOrRecord(true);
            this.started = true;
            this.context = context;
            this.sessionId = "sid_" + UUID.randomUUID().toString();

            Map<String, String> updatedMetadata = metadata != null ? new HashMap<>(metadata) : new HashMap<>();
            updatedMetadata.put("libVersion", Constants.libVersion);

            this.addEventToBuffer(
                    context,
                    START_SESSION,
                    new HashMap<>(),
                    this.sessionId,
                    updatedMetadata
            );
            this.flushOrRecord(false);
        }
    }

    public void track(String context, MoveoOneData data) {
        log("track");
        Map<String, String> properties = new HashMap<>();
        properties.put("sg", data.getSemanticGroup());
        properties.put("eID", data.getId());
        properties.put("eA", data.getAction().getValue());
        properties.put("eT", data.getType().getValue());
        if (data.getValue() instanceof String) {
            properties.put("eV", (String) data.getValue());
        } else if (data.getValue() instanceof String[]) {
            String[] array = (String[]) data.getValue();
            properties.put("eV", String.join(",", array));
        } else if (data.getValue() instanceof Integer) {
            properties.put("eV", Integer.toString((Integer) data.getValue()));
        } else if (data.getValue() instanceof Double) {
            properties.put("eV", Double.toString((Double) data.getValue()));
        } else if (data.getValue() instanceof Float) {
            properties.put("eV", Float.toString((Float) data.getValue()));
        } else if (data.getValue() instanceof List<?>) {
            List<?> list = (List<?>) data.getValue();
            if (!list.isEmpty() && list.get(0) instanceof String) {
                List<String> stringList = (List<String>) list;
                String[] array = stringList.toArray(new String[0]);
                properties.put("eV", String.join(",", array));
            }
        } else {
            properties.put("eV", "-");
        }
        trackInternal(context, properties, data.getMetadata() == null ? new HashMap<>() : data.getMetadata());
    }

    public void tick(MoveoOneData data) {
        log("tick");
        Map<String, String> properties = new HashMap<>();
        properties.put("sg", data.getSemanticGroup());
        properties.put("eID", data.getId());
        properties.put("eA", data.getAction().getValue());
        properties.put("eT", data.getType().getValue());
        if (data.getValue() instanceof String) {
            properties.put("eV", (String) data.getValue());
        } else if (data.getValue() instanceof String[]) {
            String[] array = (String[]) data.getValue();
            properties.put("eV", String.join(",", array));
        } else if (data.getValue() instanceof Integer) {
            properties.put("eV", Integer.toString((Integer) data.getValue()));
        } else if (data.getValue() instanceof Double) {
            properties.put("eV", Double.toString((Double) data.getValue()));
        } else if (data.getValue() instanceof Float) {
            properties.put("eV", Float.toString((Float) data.getValue()));
        } else if (data.getValue() instanceof List<?>) {
            List<?> list = (List<?>) data.getValue();
            if (!list.isEmpty() && list.get(0) instanceof String) {
                List<String> stringList = (List<String>) list;
                String[] array = stringList.toArray(new String[0]);
                properties.put("eV", String.join(",", array));
            }
        } else {
            properties.put("eV", "-");
        }
        tickInternal(properties, data.getMetadata() == null ? new HashMap<>() : data.getMetadata());
    }

    public void updateSessionMetadata(Map<String, String> metadata) {
        log("update session metadata");
        if (this.started) {
                    this.addEventToBuffer(
                this.context,
                UPDATE_METADATA,
                new HashMap<>(),
                this.sessionId,
                metadata
        );
            this.flushOrRecord(false);
        }
    }

    /**
     * Sends an UPDATE_METADATA event with additional metadata.
     * The additional metadata is sent as a one-time event and doesn't persist.
     *
     * @param additionalMetadata The additional metadata to send in the update event
     */
    public void updateAdditionalMetadata(Map<String, String> additionalMetadata) {
        log("update additional metadata");
        if (this.started) {
            // Send an UPDATE_METADATA event with the additional metadata
            this.addEventToBuffer(
                    this.context,
                    UPDATE_METADATA,
                    new HashMap<>(), // empty properties
                    this.sessionId,
                    new HashMap<>(), // empty metadata
                    additionalMetadata // additional metadata goes here
            );
            this.flushOrRecord(false);
        }
    }

    private void flushOrRecord(boolean isStopOrStart) {
        if (!customPush) {
            if (buffer.size() >= effectiveValues.maxBufferSize() || isStopOrStart) {
                flush();
            } else if (flushTimer == null) {
                setFlushTimeout();
            }
        }
    }

    private void trackInternal(String context, Map<String, String> properties, Map<String, String> metadata) {
        if (!this.started) {
            this.start(context);
        }
        this.addEventToBuffer(
                context,
                TRACK,
                properties,
                this.sessionId,
                metadata
        );
        this.flushOrRecord(false);
    }

    private void tickInternal(Map<String, String> properties, Map<String, String> metadata) {
        if ("".equals(this.context)) {
            this.start("default_ctx");
        }
        this.addEventToBuffer(
                this.context,
                TRACK,
                properties,
                this.sessionId,
                metadata
        );
        this.flushOrRecord(false);
    }

    // Method with additional metadata (used by updateAdditionalMetadata)
    private void addEventToBuffer(
            String context,
            Constants.MoveoOneEventType type,
            Map<String, String> prop,
            String sessionId,
            Map<String, String> meta,
            Map<String, String> additionalMeta
    ) {
        long now = System.currentTimeMillis();
        this.buffer.add(new MoveoOneEntity(
                context,
                type.getValue(),
                now,
                prop,
                meta,
                sessionId,
                additionalMeta // pass additional metadata to entity
        ));
    }

    // Method without additional metadata (used by all other calls)
    private void addEventToBuffer(
            String context,
            Constants.MoveoOneEventType type,
            Map<String, String> prop,
            String sessionId,
            Map<String, String> meta
    ) {
        addEventToBuffer(context, type, prop, sessionId, meta, new HashMap<>());
    }

    private void flush() {
        if (!customPush && !buffer.isEmpty()) {
            log("flushing");
            String token = effectiveValues.token();

            this.clearFlushTimeout();
            List<MoveoOneEntity> dataToSend = new ArrayList<>();
            for (MoveoOneEntity entity : buffer) {
                dataToSend.add(new MoveoOneEntity(
                        entity.getC(),
                        entity.getType(),
                        entity.getT(),
                        entity.getProp(),
                        entity.getMeta(),
                        entity.getSId(),
                        entity.getAdditionalMeta()
                ));

            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                CompletableFuture.runAsync(() -> {
                    try {
                        Util.performPostRequest(eventServiceEndpoint, dataToSend, token, sdkLog);
                    } catch (IOException e) {
                        log("Error Future:" + e);
                    }
                });
            } else {
                executor.execute(() -> {
                    try {
                        Util.performPostRequest(eventServiceEndpoint, dataToSend, token, sdkLog);
                    } catch (IOException e) {
                        log("Error Executor:" + e);
                    }
                });
            }

            buffer.clear();
            log("Flushing data...");
        }
    }

    private void setFlushTimeout() {
        log("setting flush timeout");
        flushTimer = new Timer();
        flushTimer.schedule(new TimerTask() {
            @Override
            public void run() {
                flush();
            }
        }, effectiveValues.flushIntervalMs());
    }

    private void clearFlushTimeout() {
        if (flushTimer != null) {
            flushTimer.cancel();
            flushTimer.purge();
            flushTimer = null;
        }
    }

    private void log(String message) {
        sdkLog.i(TAG, message);
    }

    /**
     * Gets prediction from a model using current session data.
     * This method is non-blocking and returns a CompletableFuture for async processing.
     * If latency calculation is enabled, it will track execution time and send latency data asynchronously.
     * 
     * @param modelId The ID of the model to use for prediction
     * @return CompletableFuture<PredictionResponse> containing the prediction result
     */
    public CompletableFuture<PredictionResponse> predict(String modelId) {
        // Validate inputs first
        if (modelId == null || modelId.trim().isEmpty()) {
            PredictionResponse errorResponse = new PredictionResponse(false, "invalid_model_id", 
                "Model ID is required and must be a non-empty string");
            return CompletableFuture.completedFuture(errorResponse);
        }

        // The Token, the timeout and the Remote Config version in effect when the call starts
        // apply to the whole call, and are what its latency report records
        EffectiveValues.ForOnePredict forThisCall = effectiveValues.forOnePredict();
        String token = forThisCall.token;
        if (token == null || token.trim().isEmpty()) {
            PredictionResponse errorResponse = new PredictionResponse(false, "not_initialized", 
                "MoveoOne must be initialized before using predict method. Call initialize() first.");
            return CompletableFuture.completedFuture(errorResponse);
        }

        if (!started) {
            PredictionResponse errorResponse = new PredictionResponse(false, "no_session", 
                "No active session found. Please ensure MoveoOne is properly started.");
            return CompletableFuture.completedFuture(errorResponse);
        }

        if (sessionId == null || sessionId.trim().isEmpty()) {
            PredictionResponse errorResponse = new PredictionResponse(false, "no_session", 
                "No active session found. Please ensure MoveoOne is properly started.");
            return CompletableFuture.completedFuture(errorResponse);
        }

        // Record start time for latency calculation
        long startTime = System.currentTimeMillis();
        String trimmedModelId = modelId.trim();
        int predictTimeoutMs = forThisCall.predictTimeoutMs;

        // Perform prediction request asynchronously
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    // Use current buffer events for prediction
                    List<MoveoOneEntity> currentEvents = new ArrayList<>(this.buffer);
                    PredictionResponse response = Util.performPredictionRequest(dolphinBaseUrl, trimmedModelId, sessionId, currentEvents, token, predictTimeoutMs, sdkLog);
                    
                    // Send latency data asynchronously if enabled, as it is now that the call has finished
                    if (effectiveValues.latencyTrackingEnabled()) {
                        sendLatencyDataAsync(trimmedModelId, startTime, response, forThisCall);
                    }
                    
                    return response;
                } catch (IOException e) {
                    log("Prediction request failed: " + e.getMessage());
                    PredictionResponse errorResponse = new PredictionResponse(false, "error", "Unexpected error during prediction: " + e.getMessage());
                    
                    // Send latency data for failed requests too
                    if (effectiveValues.latencyTrackingEnabled()) {
                        sendLatencyDataAsync(trimmedModelId, startTime, errorResponse, forThisCall);
                    }
                    
                    return errorResponse;
                }
            });
        } else {
            // Fallback for older Android versions
            CompletableFuture<PredictionResponse> future = new CompletableFuture<>();
            executor.execute(() -> {
                try {
                    List<MoveoOneEntity> currentEvents = new ArrayList<>(this.buffer);
                    PredictionResponse response = Util.performPredictionRequest(dolphinBaseUrl, trimmedModelId, sessionId, currentEvents, token, predictTimeoutMs, sdkLog);
                    
                    // Send latency data asynchronously if enabled, as it is now that the call has finished
                    if (effectiveValues.latencyTrackingEnabled()) {
                        sendLatencyDataAsync(trimmedModelId, startTime, response, forThisCall);
                    }
                    
                    future.complete(response);
                } catch (IOException e) {
                    log("Prediction request failed: " + e.getMessage());
                    PredictionResponse errorResponse = new PredictionResponse(false, "error", "Unexpected error during prediction: " + e.getMessage());
                    
                    // Send latency data for failed requests too
                    if (effectiveValues.latencyTrackingEnabled()) {
                        sendLatencyDataAsync(trimmedModelId, startTime, errorResponse, forThisCall);
                    }
                    
                    future.complete(errorResponse);
                }
            });
            return future;
        }
    }

    /**
     * The latency data of a report: the predict timeout the call used and the Remote Config
     * version in effect for it. Both are sent as text holding a whole number, as the Swift SDK
     * sends them.
     */
    private static Map<String, Object> latencyDataFor(EffectiveValues.ForOnePredict forThisCall) {
        Map<String, Object> latencyData = new HashMap<>();
        latencyData.put("predict_timeout_ms", String.valueOf(forThisCall.predictTimeoutMs));
        latencyData.put("remote_config_version", String.valueOf(forThisCall.remoteConfigVersion));
        return latencyData;
    }

    /**
     * Sends latency data asynchronously without blocking the main prediction response.
     * This method runs in a separate thread to ensure it doesn't affect client performance.
     * 
     * @param modelId The model ID used for prediction
     * @param startTime The timestamp when prediction request started
     * @param response The prediction response (success or failure)
     * @param forThisCall What the prediction ran under: its Token, and the timeout and Remote
     *                    Config version the report records
     */
    private void sendLatencyDataAsync(String modelId, long startTime, PredictionResponse response,
                                      EffectiveValues.ForOnePredict forThisCall) {
        String token = forThisCall.token;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            CompletableFuture.runAsync(() -> {
                try {
                    long endTime = System.currentTimeMillis();
                    int totalExecutionTimeMs = (int) (endTime - startTime);
                    
                    Map<String, Object> latencyData = latencyDataFor(forThisCall);
                    
                    LatencyRequest latencyRequest = new LatencyRequest(
                        modelId,
                        sessionId,
                        "android", 
                        totalExecutionTimeMs,
                        latencyData
                    );
                    
                    Util.sendLatencyData(dolphinBaseUrl, latencyRequest, token, sdkLog);
                    log("Latency data sent for model: " + modelId + " with execution time: " + totalExecutionTimeMs + "ms");
                } catch (IOException e) {
                    log("Failed to send latency data: " + e.getMessage());
                }
            });
        } else {
            executor.execute(() -> {
                try {
                    long endTime = System.currentTimeMillis();
                    int totalExecutionTimeMs = (int) (endTime - startTime);
                    
                    Map<String, Object> latencyData = latencyDataFor(forThisCall);
                    
                    LatencyRequest latencyRequest = new LatencyRequest(
                        modelId,
                        sessionId,
                        "android", 
                        totalExecutionTimeMs,
                        latencyData
                    );
                    
                    Util.sendLatencyData(dolphinBaseUrl, latencyRequest, token, sdkLog);
                    log("Latency data sent for model: " + modelId + " with execution time: " + totalExecutionTimeMs + "ms");
                } catch (IOException e) {
                    log("Failed to send latency data: " + e.getMessage());
                }
            });
        }
    }
}