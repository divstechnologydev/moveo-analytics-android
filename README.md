# Moveo One Analytics for Android

![Moveo One Logo](https://www.moveo.one/assets/og_white.png)

## Table of Contents
- [Introduction](#introduction)
- [Quick Start Guide](#quick-start-guide)
  - [Prerequisites](#prerequisites)
  - [Installation](#installation)
  - [Library Initialization](#library-initialization)
  - [Setup](#setup)
  - [Metadata and Additional Metadata](#metadata-and-additional-metadata)
  - [Track Data](#track-data)
- [Remote Config](#remote-config)
- [Upgrading to 1.1.0](#upgrading-to-110)
- [Prediction API](#prediction-api)
- [Event Types and Actions](#event-types-and-actions)
- [Comprehensive Example Usage](#comprehensive-example-usage)
- [Obtain API Key](#obtain-api-key)
- [Dashboard Access](#dashboard-access)
- [Contributing](#contributing)
- [Support](#support)

## Introduction

Moveo One Analytics is a user cognitive-behavioral analytics tool designed to provide deep insights into user behavior and interaction patterns. The moveo-analytics-android SDK enables Android applications to leverage Moveo One's advanced analytics capabilities with a lightweight, non-intrusive integration.

**Current version:** 1.1.0

### Key Features
- User interaction tracking
- Semantic grouping of user actions
- Component-level analytics
- Non-intrusive integration
- Privacy-focused design
- Automatic data batching and transmission

## Quick Start Guide

### Prerequisites
- Android API level 21 or higher
- Internet connectivity for data transmission
- Moveo One API key (obtain from [app.moveo.one](https://app.moveo.one/))

### Installation

Add the JitPack repository to your project-level `build.gradle`:

```gradle
allprojects {
    repositories {
        maven { url "https://jitpack.io" }
    }
}
```

Add the dependency to your app-level `build.gradle`:

```gradle
dependencies {
    implementation 'com.github.divstechnologydev:moveo-analytics-android:v1.1.0'
}
```

### Library Initialization

Initialize the library early in your application lifecycle, typically in your Application class:

#### Start Method Options

The `start()` method has two overloads:

**Basic start (context only):**
```java
MoveoOne.getInstance().start("your_context_name");
```

**Start with initial session metadata:**
```java
Map<String, String> initialMetadata = new HashMap<>();
initialMetadata.put("app_version", "2.1.0");
initialMetadata.put("user_type", "premium");
MoveoOne.getInstance().start("your_context_name", initialMetadata);
```

The initial metadata will be merged with the library version and sent with the session start event.

```java
import one.moveo.androidlib.MoveoOne;

public class YourApplication extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        
        // Initialize with your API token
        MoveoOne.getInstance().initialize("YOUR_API_KEY");
        
        // Start tracking session (must be called before any track/tick events)
        MoveoOne.getInstance().start("your_context_name");
        
        // Or start with initial session metadata
        Map<String, String> initialMetadata = new HashMap<>();
        initialMetadata.put("app_version", "2.1.0");
        MoveoOne.getInstance().start("your_context_name", initialMetadata);
    }
}
```



### Setup

Configure optional parameters for your tracking needs. Every setter is optional:

```java
// Flush interval, in whole seconds: how long buffered events wait before they are sent.
// A value set in Remote Config overrides this one.
MoveoOne.getInstance().setFlushInterval(20);

// Logging to Logcat, for debugging.
// A value set in Remote Config overrides this one.
MoveoOne.getInstance().setLogging(true);

// Latency tracking for predictions.
// A value set in Remote Config overrides this one.
MoveoOne.getInstance().calculateLatency(true);

// Predict timeout, in milliseconds.
// A value set in Remote Config overrides this one.
MoveoOne.getInstance().setPredictTimeout(800);

// Max buffer size: the number of buffered events at which a flush is forced.
// A value set in Remote Config overrides this one.
MoveoOne.getInstance().setMaxBufferSize(200);
```

| Setter | Unit | Default | Allowed range |
|--------|------|---------|---------------|
| `setFlushInterval(int)` | whole seconds | 10 | not limited |
| `setLogging(boolean)` | `true` / `false` | `false` | |
| `calculateLatency(boolean)` | `true` / `false` | `true` | |
| `setPredictTimeout(int)` | milliseconds | 500 | 100 to 5000 |
| `setMaxBufferSize(int)` | events | 500 | 10 to 5000 |

`setPredictTimeout(int)` and `setMaxBufferSize(int)` are new in version 1.1.0. A value outside the allowed range is not rejected: it is clamped to the nearest limit, and the library logs that it did so when logging is enabled. For example, `setPredictTimeout(50)` applies 100 ms.

A new predict timeout applies from the next `predict` call, a new max buffer size from the next tracked event, and a new flush interval from the next time the flush timer is scheduled.

Each of these five settings can also be set in [Remote Config](#remote-config), and a value set there overrides the one set in code.

### Metadata and Additional Metadata

The library supports metadata in both `track()` and `tick()` events, plus session-level metadata management.

#### Metadata in Track and Tick Events

```java
Map<String, String> metadata = new HashMap<>();
sessionMetadata.put("test", "a");
sessionMetadata.put("locale", "eng");
sessionMetadata.put("app_version", "2.1.0");

// Using metadata with track()
MoveoOne.getInstance().track(
    "checkout_screen",
    new MoveoOneData(
        "user_interactions",
        "checkout_button",
        Constants.MoveoOneType.BUTTON,
        Constants.MoveoOneAction.CLICK,
        "proceed_to_payment"
    )
);

// Using metadata with tick()
MoveoOne.getInstance().tick(
    new MoveoOneData(
        "content_interactions",
        "product_card",
        Constants.MoveoOneType.CARD,
        Constants.MoveoOneAction.APPEAR,
        "product_view"    )
);
```

#### Session Metadata Management

**updateSessionMetadata()** - Updates current session metadata. Session metadata should split sessions by information that influences content or creates visually different variations of the same application. Sessions split by these parameters will be analyzed separately by our UX analyzer.

```java
Map<String, String> sessionMetadata = new HashMap<>();
sessionMetadata.put("test", "a");
sessionMetadata.put("locale", "eng");
sessionMetadata.put("app_version", "2.1.0");

MoveoOne.getInstance().updateSessionMetadata(sessionMetadata);
```

**updateAdditionalMetadata()** - Updates additional metadata for the session. This is used as data enrichment and enables specific queries or analysis by the defined split.

```java
Map<String, String> additionalMetadata = new HashMap<>();
additionalMetadata.put("user_country", "US");
additionalMetadata.put("company", "example_company");
additionalMetadata.put("user_role", "admin"); // or "user", "manager", "viewer"
additionalMetadata.put("acquisition_channel", "organic"); // or "paid", "referral", "direct"
additionalMetadata.put("device_category", "mobile"); // or "desktop", "tablet"
additionalMetadata.put("subscription_plan", "pro"); // or "basic", "enterprise"
additionalMetadata.put("has_purchased", "true"); // or "false"

MoveoOne.getInstance().updateAdditionalMetadata(additionalMetadata);
```

### Track Data

#### Understanding Context and Session Management

**Single Session, Single Start**
- Call `start()` only **once at the beginning of a session**
- Must be called before any `track()` or `tick()` calls
- You do **not** need multiple `start()` calls for multiple contexts

#### When to Use Each Tracking Method

**Use `track()` when:**
- You want to explicitly specify the event context
- You need to change context between events
- You want to use a different context than the one specified in the start method

**Use `tick()` when:**
- You're tracking events within the same context
- You want tracking without explicitly defining context
- You want to track events in the same context specified in the start method

#### Context and Semantic Groups

**Context** represents large, independent parts of the application and serves to divide the app into functional units that can exist independently of each other.

Examples: `onboarding`, `main_app_flow`, `checkout_process`

**Semantic Groups** are logical units within a context that group related elements. Depending on the application, this could be a group of elements or an entire screen (most common).

Examples: `navigation`, `user_input`, `content_interaction`

#### Tracking Examples

```java
// Track button click with explicit context
MoveoOne.getInstance().track(
    "checkout_screen",
    new MoveoOneData(
        "user_interactions",
        "submit_order_button",
        Constants.MoveoOneType.BUTTON,
        Constants.MoveoOneAction.CLICK,
        "Submit Order",
    )
);

// Track component appearance in current context
MoveoOne.getInstance().tick(
    new MoveoOneData(
        "content_interactions",
        "product_list",
        Constants.MoveoOneType.COLLECTION,
        Constants.MoveoOneAction.APPEAR,
        "Product Catalog"
            )
);

// Track text input with metadata
Map<String, String> sessionMetadata = new HashMap<>();
sessionMetadata.put("test", "a");
sessionMetadata.put("locale", "eng");
sessionMetadata.put("app_version", "2.1.0");

MoveoOne.getInstance().tick(
    new MoveoOneData(
        "user_input",
        "email_field",
        Constants.MoveoOneType.TEXT_EDIT,
        Constants.MoveoOneAction.INPUT,
        "user@example.com"
    )
);
```

## Remote Config

Remote Config lets you change how the library behaves in apps that are already installed, without an app release. It is a set of values held in Moveo One for your organization. There is one Remote Config per organization, so it applies to every app that uses that organization's API key and to no other.

### Where to set it

Remote Config is set in the [Moveo One App](https://app.moveo.one/), in the settings of your organization. Changing it requires the admin role on the organization; other members can see the current values. No change to your app's code is needed: the library picks up whatever is set there.

### What it controls

Remote Config can set the same five settings you can set in code:

| Setting | Setter in code | Remote Config range |
|---------|----------------|---------------------|
| Predict timeout | `setPredictTimeout(int)` | 100 to 5000 ms |
| Max buffer size | `setMaxBufferSize(int)` | 10 to 5000 events |
| Flush interval | `setFlushInterval(int)` | 1 to 300 seconds |
| Logging | `setLogging(boolean)` | on / off |
| Latency tracking | `calculateLatency(boolean)` | on / off |

Each setting is independent: your organization can set one remotely and leave the others unset. Nothing else is remotely configurable.

### Precedence

For each setting, the library uses the first of these that is set:

1. the value in **Remote Config**,
2. the value **set in code** with the setter,
3. the **default**.

A remote value overrides the setter in both directions. Logging enabled in code can be switched off remotely, and latency tracking disabled in code can be switched on remotely. If your organization sets nothing in Remote Config, the library behaves exactly as your code and the defaults say.

Remotely enabled logging prints to Logcat exactly the lines `setLogging(true)` prints, which include the content of every event your app tracks. It is intended for short diagnostic periods and should be switched off again afterwards.

### When it is fetched

- The library fetches Remote Config when you call `initialize` with a non-empty API key, and at no other time. There is no periodic refresh and no refresh when the app returns to the foreground.
- The fetch runs in the background. `initialize` returns immediately, on the main thread too, and tracking, flushing and `predict` never wait for it.
- The library fetches once per API key per launch: once the fetch has succeeded, calling `initialize` again with the same API key makes no further request during that launch. Calling it with a different API key discards the values fetched for the previous one and fetches for the new one.
- If the fetch fails, the app carries on with the values set in code or the defaults. A failure that may be momentary (no connection, a timeout, a server error) is retried once, 5 seconds later.

A change made to Remote Config therefore reaches each device the next time the app is launched on it.

### When a fetched value takes effect

A fetched value is used from the moment it arrives, in the current launch:

| Setting | Takes effect |
|---------|--------------|
| Predict timeout | at the next `predict` call |
| Max buffer size | at the next tracked event |
| Flush interval | the next time the flush timer is scheduled; a timer already running is left to fire |
| Logging | immediately |
| Latency tracking | immediately |

### Nothing is stored on the device

Remote Config is held in memory only. The library writes nothing to your app's storage for it. Each launch therefore uses the values set in code or the defaults until the fetch returns, and for the whole launch when the device is offline.

### Turning Remote Config off

Remote Config is on by default. To turn it off, pass `false` as the second argument when you initialize the library:

```java
MoveoOne.getInstance().initialize("YOUR_API_KEY", false);
```

When it is off, the library makes no Remote Config request at all, and only the values set in code and the defaults apply. `initialize("YOUR_API_KEY")` without the second argument leaves Remote Config on.

## Upgrading to 1.1.0

Version 1.1.0 needs no code changes: every existing method keeps its name, signature and behaviour. An app that changes nothing can observe three things after upgrading:

- **The default predict timeout is 500 ms.** It was fixed at 400 ms in earlier versions, so a `predict` call that sets nothing waits up to 100 ms longer before it reports a timeout. Call `setPredictTimeout(400)` to keep the earlier value. See [Predict Timeout](#predict-timeout).
- **The library prints nothing to Logcat unless logging is on.** Earlier versions printed the details of every request whatever `setLogging` said. From 1.1.0 every line obeys the logging setting, which is off by default.
- **The library reports version 1.1.0.** The `libVersion` sent with the session start event is now the released version; earlier releases reported an older number.

## Prediction API

The MoveoOne library includes a prediction method that allows you to get real-time predictions from your trained models.

### Basic Usage

```java
// Initialize MoveoOne first
MoveoOne.getInstance().initialize("YOUR_API_KEY");
MoveoOne.getInstance().start("your_context_name");

// Get prediction from a model (returns CompletableFuture)
MoveoOne.getInstance().predict("your-model-id")
    .thenAccept(result -> {
        if (result.isSuccess()) {
            Double probability = result.getPredictionProbability();
            Boolean binaryResult = result.getPredictionBinary();
            Log.d("Prediction", "Probability: " + probability);
            Log.d("Prediction", "Binary result: " + binaryResult);
        } else {
            Log.e("Prediction", "Error: " + result.getMessage());
        }
    })
    .exceptionally(throwable -> {
        Log.e("Prediction", "Unexpected error: " + throwable.getMessage());
        return null;
    });
```

### Using with Async/Await (Android 8.0+)

```java
// Using the newer CompletableFuture syntax
try {
    PredictionResponse result = MoveoOne.getInstance().predict("your-model-id").get();
    
    if (result.isSuccess()) {
        Double probability = result.getPredictionProbability();
        Boolean binaryResult = result.getPredictionBinary();
        
        // Use the prediction results
        Log.d("Prediction", "Success! Probability: " + probability + ", Binary: " + binaryResult);
    } else {
        Log.e("Prediction", "Error: " + result.getMessage() + " (Status: " + result.getStatus() + ")");
    }
} catch (Exception e) {
    Log.e("Prediction", "Exception: " + e.getMessage());
}
```

### Response Examples

#### Success Response
```java
PredictionResponse response = // result from predict()
response.isSuccess()           // true
response.getStatus()          // "success"
response.getMessage()        // "Prediction completed successfully"
response.getPredictionProbability()  // 0.85 (Double)
response.getPredictionBinary()       // true (Boolean)
```

#### Error Responses

All error responses follow the same pattern:
- `response.isSuccess()` → `false`
- `response.getStatus()` → Error type
- `response.getMessage()` → Human-readable error message
- `response.getPredictionProbability()` → `null`
- `response.getPredictionBinary()` → `null`

**Common Error Statuses:**
- `"not_initialized"` - MoveoOne not initialized or no token provided
- `"no_session"` - No active session found (call `start()` first)
- `"invalid_model_id"` - Empty or invalid model ID
- `"pending"` - Model is loading/validating (retry after delay)
- `"not_found"` - Model not found or not accessible
- `"target_already_reached"` - Completion target already reached - prediction not applicable
- `"invalid_data"` - Invalid prediction data (generic 422 error)
- `"conflict"` - Conditional event not found
- `"server_error"` - Internal server error processing request
- `"network_error"` - Network connectivity issues
- `"timeout"` - Request timed out. The message states the predict timeout that applied to that call, for example `"Request timed out after 500 milliseconds"`, so it shows a different number when the timeout has been set in code or in Remote Config

### Predict Timeout

The predict timeout is configurable and defaults to **500 milliseconds**. In versions before 1.1.0 it was fixed at 400 milliseconds, so an app that sets nothing waits up to 100 ms longer after upgrading.

```java
// Predict timeout, in milliseconds. Allowed range: 100 to 5000.
// A value set in Remote Config overrides this one.
MoveoOne.getInstance().setPredictTimeout(800);
```

The timeout is measured as in earlier versions: it is the longest the library waits to connect, and the longest it waits for data from the server. It is not a limit on the total time of the `predict` call. The wait for data restarts each time part of the response arrives, so a call can take longer than the timeout.

### Important Notes

- The `predict()` method is **non-blocking** and won't affect your app's performance
- Every prediction request has a timeout to prevent hanging: **500 milliseconds** by default (400 milliseconds in versions before 1.1.0), configurable with `setPredictTimeout(int)` or in Remote Config. See [Predict Timeout](#predict-timeout)
- The method automatically uses the **current session ID** and sends all **buffered events** to the prediction service
- The method returns a `CompletableFuture<PredictionResponse>`, perfect for asynchronous programming
- Always check `isSuccess() == true` for complete predictions 
- **`predictionProbability` and `predictionBinary` are optional** - they will be `null` for error responses and only contain values for successful predictions
- **Active session required** - Make sure to call `start()` before using predict method, otherwise you'll get `"no_session"` error

### Latency Tracking

The library automatically tracks prediction request latency and sends this data to the Dolphin service for monitoring and analytics. This feature is enabled by default but can be controlled programmatically.

#### Enable/Disable Latency Tracking

```java
// Disable latency tracking (enabled by default)
MoveoOne.getInstance().calculateLatency(false);

// Re-enable latency tracking
MoveoOne.getInstance().calculateLatency(true);
```

A value set in [Remote Config](#remote-config) overrides `calculateLatency`: latency tracking disabled here can be switched on remotely, and the other way round.

#### How It Works

- When latency tracking is enabled, the library automatically measures the time from when a prediction request is sent until the response is received
- This latency data is sent asynchronously to the `/api/prediction-latency` endpoint after the prediction response is returned to the user
- The latency tracking does not affect the prediction API response time or client performance


## Event Types and Actions

### Event Types

The library supports comprehensive UI component types:

**Basic Components:**
- `BUTTON` - Clickable buttons, action triggers
- `TEXT` - Text displays, labels, descriptions
- `TEXT_EDIT` - Text input fields
- `IMAGE` - Single images
- `IMAGES` - Multiple images
- `IMAGE_SCROLL_HORIZONTAL` - Horizontally scrollable images
- `IMAGE_SCROLL_VERTICAL` - Vertically scrollable images

**Interactive Controls:**
- `PICKER` - Selection pickers
- `SLIDER` - Slider controls
- `SWITCH_CONTROL` - Toggle switches
- `PROGRESS_BAR` - Progress indicators
- `CHECKBOX` - Checkbox controls
- `RADIO_BUTTON` - Radio button groups
- `SEGMENTED_CONTROL` - Segmented controls
- `STEPPER` - Stepper controls
- `DATE_PICKER` - Date selection
- `TIME_PICKER` - Time selection
- `SEARCH_BAR` - Search input fields

**Layout Components:**
- `TABLE` - Data tables
- `COLLECTION` - Collections of items
- `SCROLL_VIEW` - Scrollable views
- `VIEW` - Generic views
- `GRID` - Grid layouts
- `CARD` - Card components
- `CHIP` - Chip components

**Media Components:**
- `VIDEO` - Video content
- `VIDEO_PLAYER` - Video players
- `AUDIO_PLAYER` - Audio players
- `MAP` - Map components

**Navigation Components:**
- `TAB_BAR` - Tab bars
- `TAB_BAR_PAGE` - Tab bar pages
- `TAB_BAR_PAGE_TITLE` - Tab page titles
- `TAB_BAR_PAGE_SUBTITLE` - Tab page subtitles
- `TOOLBAR` - Toolbars

**Feedback Components:**
- `ALERT` - Alert dialogs
- `ALERT_TITLE` - Alert titles
- `ALERT_SUBTITLE` - Alert subtitles
- `MODAL` - Modal dialogs
- `TOAST` - Toast messages
- `BADGE` - Badge indicators
- `DROPDOWN` - Dropdown menus
- `ACTIVITY_INDICATOR` - Loading indicators

**Custom:**
- `CUSTOM` - Custom component types

### Event Actions

**User Interactions:**
- `CLICK` - User taps or clicks
- `TAP` - Single tap
- `DOUBLE_TAP` - Double tap
- `LONG_PRESS` - Long press gesture
- `SWIPE` - Swipe gesture
- `DRAG` - Drag gesture
- `DROP` - Drop action
- `PINCH` - Pinch gesture
- `ZOOM` - Zoom gesture
- `ROTATE` - Rotate gesture

**Visibility Events:**
- `APPEAR` - Component becomes visible
- `DISAPPEAR` - Component becomes hidden
- `VIEW` - Content viewing events

**Input Events:**
- `INPUT` - Text input events
- `VALUE_CHANGE` - Value changes
- `FOCUS` - Component gains focus
- `BLUR` - Component loses focus
- `SELECT` - Selection made
- `DESELECT` - Selection removed

**Navigation Events:**
- `SCROLL` - Scrolling events
- `DRAG_START` - Drag begins
- `DRAG_END` - Drag ends
- `OPEN` - Component opens
- `CLOSE` - Component closes
- `EXPAND` - Component expands
- `COLLAPSE` - Component collapses

**Form Events:**
- `SUBMIT` - Form submission
- `EDIT` - Editing begins
- `CANCEL` - Action cancelled
- `RETRY` - Retry action

**Media Events:**
- `PLAY` - Media starts playing
- `PAUSE` - Media pauses
- `STOP` - Media stops
- `SEEK` - Media seeking
- `LOAD` - Content loads
- `UNLOAD` - Content unloads
- `REFRESH` - Content refreshes

**Status Events:**
- `SUCCESS` - Successful action
- `ERROR` - Error occurs
- `SHARE` - Content sharing
- `HOVER` - Hover over component

**Custom:**
- `CUSTOM` - Custom actions

## Comprehensive Example Usage

Here's a complete example showing different tracking scenarios in an e-commerce app:

```java
public class MainActivity extends AppCompatActivity {
    private static final String SEMANTIC_GROUP = "main_activity_semantic";
    
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        
        // Initialize Moveo One (if not done in Application class)
        MoveoOne.getInstance().initialize("YOUR_API_KEY");
        MoveoOne.getInstance().start("main_app_flow");
        
        setupTracking();
    }
    
    private void setupTracking() {
        // Track button interactions
        Button addToCartButton = findViewById(R.id.add_to_cart_button);
        addToCartButton.setOnClickListener(v -> {
            
            MoveoOne.getInstance().tick(
                new MoveoOneData(
                    SEMANTIC_GROUP,
                    "add_to_cart_button",
                    Constants.MoveoOneType.BUTTON,
                    Constants.MoveoOneAction.CLICK,
                    "Add to Cart"
                )
            );
        });

        // Track search input
        EditText searchInput = findViewById(R.id.search_input);
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                
                MoveoOne.getInstance().tick(
                    new MoveoOneData(
                        SEMANTIC_GROUP,
                        "search_input",
                        Constants.MoveoOneType.SEARCH_BAR,
                        Constants.MoveoOneAction.INPUT,
                        s.toString()
                    )
                );
            }
            
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
        });
        
        // Track product list scrolling
        RecyclerView productList = findViewById(R.id.product_list);
        productList.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (Math.abs(dy) > 10) { // Only track significant scrolls
                    MoveoOne.getInstance().tick(
                        new MoveoOneData(
                            SEMANTIC_GROUP,
                            "product_list",
                            Constants.MoveoOneType.COLLECTION,
                            Constants.MoveoOneAction.SCROLL,
                            "vertical_scroll"
                    )
                );
                }
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        
        // Track UI component appearances
        trackComponentAppearance("welcome_text", Constants.MoveoOneType.TEXT, "Welcome to our store");
        trackComponentAppearance("product_grid", Constants.MoveoOneType.GRID, "Product Catalog");
        trackComponentAppearance("search_bar", Constants.MoveoOneType.SEARCH_BAR, "Search products");
    }

    private void trackComponentAppearance(String id, Constants.MoveoOneType type, String value) {
        MoveoOne.getInstance().tick(
            new MoveoOneData(
                SEMANTIC_GROUP,
                id,
                type,
                Constants.MoveoOneAction.APPEAR,
                value
            )
        );
    }
    
    // Example of switching context for checkout flow
    private void startCheckoutFlow() {
        // Switch to checkout context
        MoveoOne.getInstance().track(
            "checkout_flow",
    new MoveoOneData(
                "checkout_initiation",
                "checkout_button",
                Constants.MoveoOneType.BUTTON,
                Constants.MoveoOneAction.CLICK,
                "Proceed to Checkout"
            )
        );
        
    }
}
```

## Obtain API Key

To obtain an API key for Moveo One Analytics:

1. Visit [app.moveo.one](https://app.moveo.one/)
2. Create an account or sign in
3. Navigate to your organization settings
4. Generate a new API key
5. Use this key in your `initialize()` method

## Dashboard Access

Once your data is being tracked, you can access your analytics through the Moveo One Dashboard at [https://app.moveo.one/](https://app.moveo.one/)

The dashboard provides:
- Analytics viewing
- User behavior patterns
- Interaction flow visualization
- Custom report generation
- Data export capabilities
- Session replay and analysis

## Contributing

### Running the tests

The library's tests drive the real SDK against an HTTP server that runs inside the test process, so they need no device, no emulator and no network access to Moveo One.

Run them with JDK 17:

```bash
./gradlew :androidlib:testDebugUnitTest
```

If JDK 17 is not your default, point `JAVA_HOME` at it for the command, for example on macOS:

```bash
JAVA_HOME=$(/usr/libexec/java_home -v 17) ./gradlew :androidlib:testDebugUnitTest
```

The first run downloads the Android runtime used by the tests, so it needs an internet connection and takes longer.

## Support

For any issues or support, feel free to:

- Open an **issue** on our [GitHub repository](https://github.com/divstechnologydev/moveoone-flutter/issues)
- Email us at [**info@moveo.one**](mailto:info@moveo.one)

We're here to help you get the most out of Moveo One Analytics!

