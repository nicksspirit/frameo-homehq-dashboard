package com.amoah.homehq.app;

import com.amoah.homehq.calendar.CalendarRepository;
import com.amoah.homehq.calendar.CalendarRequestParser;
import com.amoah.homehq.photos.PhotoRepository;
import com.amoah.homehq.weather.WeatherRepository;
import com.amoah.homehq.todo.TodoRepository;
import com.amoah.homehq.shopping.ShoppingRepository;
import com.amoah.homehq.settings.SettingsPolicy;
import com.amoah.homehq.clock.ClockRepository;
import com.amoah.homehq.clock.ClockDetailPolicy;
import com.amoah.homehq.clock.ClockStatusWorker;
import com.amoah.homehq.core.DashboardUrlPolicy;
import com.amoah.homehq.core.NavigationPolicy;
import com.amoah.homehq.core.PortalPolicy;
import com.amoah.homehq.core.WebViewPolicy;
import com.amoah.homehq.core.TouchHoldPolicy;
import com.amoah.homehq.http.DashboardServer;
import com.amoah.homehq.http.PhotoUploadServer;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.net.NetworkRequest;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.SslErrorHandler;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.IOException;
import java.io.File;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/**
 * Full-screen dashboard WebView for the HomeHQ wall tablet.
 * - Immersive mode hides the status + navigation bars (true 1280x800).
 * - Controls: hold two fingers still on the screen for 1.5s for launcher/settings/Wi-Fi/reload.
 *   Optional single-tap Menu button: launch with --ez menu_button true (false removes it).
 * - Offline: a failed page load shows a native screen instead of WebView's error page (which
 *   prints the full URL, including any token in it). With no Wi-Fi it offers Wi-Fi settings.
 * - Remote debugging is OFF unless launched with the debug extra (every app on this device
 *   gets root, so the devtools socket should only exist while actively debugging):
 *     adb shell am start -n com.amoah.homehq/.MainActivity --ez debug true
 * - Launch with a URL: adb shell am start -a android.intent.action.VIEW -d <url> -n com.amoah.homehq/.MainActivity
 * - Set the saved URL, used on every later launch: adb shell am start -n com.amoah.homehq/.MainActivity --es url <url>
 * - A site bundled at build time (DASHBOARD_SITE) is answered at http://127.0.0.1:8765/ from the
 *   APK's assets/site/ by an HTTP server bound to loopback.
 * - Wi-Fi with a sign-in page (captive portal): when the dashboard can't load on Wi-Fi, the dashboard
 *   checks for one and shows it, so the terms can be accepted; then it returns to the dashboard.
 */
public class MainActivity extends Activity {
  private interface NavigationCallback {
    void complete(boolean handled);
  }

  static final String TAG = "HomeHQ";
  static final String DEFAULT_URL = DashboardServer.ORIGIN + "/";
  static final String PREFS = "dashboard";
  static final String PREF_URL = "url";
  static final String PREF_MENU_BUTTON = "menu_button";
  static final String PREF_BOOTANIM_EXIT = "bootanim_exit";
  static final long EXIT_HOLD_MS = 1500;
  static final int CANCEL_POINTER_IDS = 10; // touch ids 0-9
  static final long RETRY_MS = 5000;
  static final long STALL_MS = 15000;
  static final long NAV_CHECK_MS = 5000;
  static final long NAV_REBIND_MS = 1000;
  static final float EXIT_SLOP_PX = 60;
  // Android's own captive portal check: 204 when online, anything else when a portal answers.
  // Plain HTTP so a portal can redirect it, and so it works before the clock is set.
  static final String PORTAL_PROBE = "http://connectivitycheck.gstatic.com/generate_204";
  static final int PROBE_TIMEOUT_MS = 10000;
  static final long PORTAL_CHECK_MS = 5000;
  static final long PORTAL_GIVE_UP_MS = 10 * 60 * 1000;
  static final int PROBE_ONLINE = 0, PROBE_PORTAL = 1, PROBE_FAILED = 2;
  static final long TIME_NUDGE_MS = 60 * 1000;

  private WebView web;
  private Button returnButton;
  private DashboardServer dashboard;
  private PhotoUploadServer photoUpload;
  private static final int PHOTO_UPLOAD_STORAGE = 719;
  private CalendarRepository calendar;
  private PhotoRepository photos;
  private WeatherRepository weather;
  private TodoRepository todos;
  private ShoppingRepository shopping;
  private volatile ClockRepository.ClockStatus clockStatus;
  private ClockStatusWorker clockWorker;
  private boolean wifiWasConnected;
  private boolean weatherNetworkValidated;
  private boolean weatherNetworkCallbackRegistered;
  private String settingsReturnPage;
  private Button menuButton;
  private Thread bootanimThread;
  private final Handler handler = new Handler(Looper.getMainLooper());
  // Not cleared in onDestroy, so a navigation rebind that has started always finishes.
  private final Handler rebindHandler = new Handler(Looper.getMainLooper());
  private final Runnable completeNavigationRebind = () ->
      setNavigationServices(navigationServicesForCurrentState());
  private final Runnable checkNavigationBinding = this::checkNavigationBinding;
  private final ExecutorService portalWorker = Executors.newSingleThreadExecutor();
  private final TouchHoldPolicy exitHold = new TouchHoldPolicy(EXIT_SLOP_PX, EXIT_HOLD_MS);
  private final int[] touchPointerIds = new int[2];
  private final float[] touchPointerXs = new float[2];
  private final float[] touchPointerYs = new float[2];
  private String retryUrl;
  private String mainUrl;
  private boolean pageFailed;
  // A retry is queued: keep the offline screen up until it runs, even if the failed load "finishes".
  private boolean retryPending;
  private volatile boolean resumed;
  private boolean uploadPermissionPending;
  private boolean photoStorageRequested;
  private LinearLayout offline;
  private TextView offlineTitle, offlineText;
  private Button signIn;
  // Captive portal: found by the last probe, on screen, closed by the owner, or its page failed.
  private boolean probing, portalFound, portalMode, portalDismissed, portalFailed;
  private long portalSince;
  private long lastTimeNudge = -TIME_NUDGE_MS;
  private LinearLayout portalBar;
  private TextView portalText;

  private final Runnable retry = new Runnable() {
    @Override
    public void run() {
      if (!resumed) return;
      retryPending = false;
      if (retryUrl == null) return;
      load(retryUrl);
      // A retry started while Wi-Fi is joining can hang for about a minute with no error and no
      // finish, so no further retry is posted. Start a new one if it is still pending.
      handler.removeCallbacks(stall);
      handler.postDelayed(stall, STALL_MS);
    }
  };

  private final Runnable stall = new Runnable() {
    @Override
    public void run() {
      if (!resumed || retryUrl == null || offline.getVisibility() != View.VISIBLE) return;
      Log.w(TAG, "Retry still pending after " + STALL_MS + " ms, starting a new one");
      retry.run();
    }
  };

  // On frames that start Wi-Fi after boot, the error screen is up when Wi-Fi connects. Retry then,
  // and correct the "Connect to Wi-Fi?" text, instead of waiting for the next error.
  private final BroadcastReceiver networkChange = new BroadcastReceiver() {
    @Override
    public void onReceive(Context context, Intent intent) {
      if (photoUpload != null) photoUpload.networkChanged();
      boolean connected = wifiConnected();
      if (resumed && connected && !wifiWasConnected && calendar != null) calendar.refresh(false, true);
      wifiWasConnected = connected;
      if (!resumed || retryUrl == null || offline.getVisibility() != View.VISIBLE || !connected) return;
      Log.i(TAG, "Wi-Fi connected or clock changed, retrying now");
      showOffline();
      handler.removeCallbacks(retry);
      handler.removeCallbacks(stall);
      retryPending = true;
      handler.post(retry);
    }
  };

  private final ConnectivityManager.NetworkCallback weatherNetworkCallback =
      new ConnectivityManager.NetworkCallback() {
        @Override public void onAvailable(Network network) {
          handler.post(MainActivity.this::updateWeatherConnectivity);
        }

        @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) {
          handler.post(MainActivity.this::updateWeatherConnectivity);
        }

        @Override public void onLost(Network network) {
          handler.post(MainActivity.this::updateWeatherConnectivity);
        }
      };

  private boolean weatherInternetValidated() {
    ConnectivityManager manager = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
    if (manager == null) return false;
    Network active = manager.getActiveNetwork();
    NetworkCapabilities capabilities = active == null ? null : manager.getNetworkCapabilities(active);
    return capabilities != null && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
  }

  private void updateWeatherConnectivity() {
    if (!weatherNetworkCallbackRegistered) return;
    boolean validated = weatherInternetValidated();
    if (resumed && validated && !weatherNetworkValidated && weather != null) weather.networkAvailable();
    weatherNetworkValidated = validated;
  }

  // While the sign-in page is up, check every few seconds whether the frame is online yet.
  private final Runnable portalCheck = this::checkPortal;

  private final Runnable showControls = new Runnable() {
    @Override
    public void run() {
      exitHold.cancel();
      Log.i(TAG, "Opening dashboard controls");
      cancelPageTouches();
      if (bundledUrl(web.getUrl()) && !pageFailed) {
        requestWebNavigation("settings", handled -> {
          if (!handled) showNativeControls();
        });
      } else {
        showNativeControls();
      }
    }
  };

  private final Runnable finishExitHold = () -> {
    if (!exitHold.ready(SystemClock.elapsedRealtime())) return;
    exitHold.cancel();
    showControls.run();
  };

  private void showNativeControls() {
      new AlertDialog.Builder(MainActivity.this)
          .setTitle("HomeHQ")
          .setItems(new String[] {"Open launcher", "Android settings", "Wi-Fi settings", "Calendar source", "Reload dashboard"},
              (dialog, which) -> {
                String[] actions = {"launcher", "android", "wifi", "calendar", "reload"};
                String error = runSettingsAction(actions[which], null, "home");
                if (error != null) new AlertDialog.Builder(this)
                    .setMessage(error).setPositiveButton("OK", null).show();
              })
          .setNegativeButton("Back to dashboard", null).show();
  }

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    applyDebugFlag(getIntent());
    applyBootanimFlag(getIntent());
    keepNavigationEnabled();
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        | WindowManager.LayoutParams.FLAG_FULLSCREEN);

    calendar = new CalendarRepository(this);
    calendar.start();
    photos = new PhotoRepository(this);
    photos.start();
    photoUpload = new PhotoUploadServer(name -> getAssets().open(name), this::uploadWifiAddress,
        this::uploadStorageAvailable, new File(getCacheDir(), "phone-upload"),
        (files, receivedAt, commit) -> photos.upload(files, receivedAt, action -> commit.publish(action::run)),
        SystemClock::elapsedRealtime);
    weather = new WeatherRepository(this);
    weather.start();
    todos = new TodoRepository(this, System::currentTimeMillis);
    shopping = new ShoppingRepository(this);
    ClockRepository clockRepository = AndroidClockAdapters.create(this, () -> {
      boolean allowed = checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS")
          == PackageManager.PERMISSION_GRANTED && wifiConnected()
          && Settings.Global.getInt(getContentResolver(), Settings.Global.AUTO_TIME, 1) == 1;
      if (allowed) nudgeNetworkTime();
      return allowed;
    });
    ExecutorService clockExecutor = Executors.newSingleThreadExecutor(runnable -> {
      Thread thread = new Thread(runnable, "homehq-clock");
      thread.setDaemon(true);
      return thread;
    });
    clockWorker = new ClockStatusWorker(clockRepository, clockExecutor);
    refreshClockStatus(true);
    startDashboardServer();
    web = new WebView(this);
    WebSettings s = web.getSettings();
    s.setJavaScriptEnabled(true);
    s.setDomStorageEnabled(true);
    s.setUseWideViewPort(true);
    s.setMediaPlaybackRequiresUserGesture(false);
    // Keep navigation inside the dashboard. When the dashboard starts at boot before Wi-Fi is up, the
    // first load fails and would stay on the error page, so retry failed main-frame loads.
    // The offline screen covers WebView's error page until a load succeeds.
    web.setWebViewClient(new WebViewClient() {
      @Override
      public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
        String action = request.getUrl().toString();
        WebViewPolicy.Navigation navigation = WebViewPolicy.classifyNavigation(action,
            request.isForMainFrame(), request.hasGesture(), bundledUrl(view.getUrl()));
        if (navigation == WebViewPolicy.Navigation.OPEN_CALENDAR_SOURCE) {
          openCalendarSource();
        } else if (navigation == WebViewPolicy.Navigation.OPEN_CONTROLS) {
          showControls.run();
        }
        return navigation != WebViewPolicy.Navigation.PASS_THROUGH;
      }

      @Override
      public void onPageStarted(WebView view, String url, Bitmap icon) {
        photoUpload.stop();
        pageFailed = false;
        mainUrl = url;
      }

      @Override
      public void onPageCommitVisible(WebView view, String url) {
        if (!WebViewPolicy.isCurrentPage(mainUrl, url)) return;
        // The retry reached the server and is drawing; let a slow page finish.
        handler.removeCallbacks(stall);
        shareCalendarSession(view, url);
      }

      @Override
      public void onPageFinished(WebView view, String url) {
        if (!WebViewPolicy.isCurrentPage(mainUrl, url)) return;
        shareCalendarSession(view, url);
        restoreSettingsReturnPage(url);
        if (WebViewPolicy.shouldHideOffline(pageFailed, retryPending)) {
          offline.setVisibility(View.GONE);
          handler.removeCallbacks(stall);
        }
      }

      @Override
      @SuppressWarnings("deprecation")
      public void onReceivedError(WebView view, int code, String desc, String failingUrl) {
        if (!WebViewPolicy.isCurrentPage(mainUrl, failingUrl)) return;
        if (portalMode) {
          // The sign-in page itself didn't load; the next portal check loads it again.
          Log.w(TAG, "Wi-Fi sign-in page failed (" + desc + ")");
          portalFailed = true;
          return;
        }
        Log.w(TAG, "Load failed (" + desc + "), retrying in " + RETRY_MS + " ms");
        pageFailed = true;
        showOffline();
        retryUrl = failingUrl;
        handler.removeCallbacks(retry);
        handler.removeCallbacks(stall);
        retryPending = true;
        if (resumed) handler.postDelayed(retry, RETRY_MS);
      }

      @Override
      public void onReceivedHttpError(WebView view, WebResourceRequest req, WebResourceResponse res) {
        if (!WebViewPolicy.isCurrentPage(mainUrl, req.getUrl().toString())) return;
        // A hosting proxy answers with its own error page while the app restarts or deploys
        // ("upstream connect error ... 503"). That page has no reload code of its own, so the dashboard
        // would show it until someone reloads by hand. Treat a 5xx on the page itself as a failed load.
        if (!WebViewPolicy.isMainFrameServerFailure(req.isForMainFrame(), res.getStatusCode())) return;
        Log.w(TAG, "Page answered HTTP " + res.getStatusCode() + ", retrying in " + RETRY_MS + " ms");
        pageFailed = true;
        showOffline();
        retryUrl = req.getUrl().toString();
        handler.removeCallbacks(retry);
        handler.removeCallbacks(stall);
        retryPending = true;
        if (resumed) handler.postDelayed(retry, RETRY_MS);
      }

      @Override
      public void onReceivedSslError(WebView view, SslErrorHandler h, SslError error) {
        // Never bypass a certificate error. Frames without a clock battery boot with an old date
        // after a power cut, so every certificate looks invalid until network time arrives. Treat
        // it as a failed load and retry the saved page until the clock is right.
        h.cancel();
        // Images and scripts report certificate errors here too. Android 6 doesn't trust every
        // CA, so one such image must not cover a working page; only the page itself counts.
        if (WebViewPolicy.isSubresourceCertificateFailure(mainUrl, error.getUrl())) {
          Log.w(TAG, "Certificate error " + error.getPrimaryError() + " on a subresource; blocked");
          return;
        }
        if (portalMode) {
          Log.w(TAG, "Certificate error " + error.getPrimaryError() + " on the Wi-Fi sign-in page");
          portalFailed = true;
          portalText.setText("This Wi-Fi's sign-in page has a certificate problem. Trying again\u2026");
          return;
        }
        Log.w(TAG, "Certificate error " + error.getPrimaryError() + ", retrying in " + RETRY_MS + " ms");
        pageFailed = true;
        showOffline();
        if (error.hasError(SslError.SSL_NOTYETVALID) || error.hasError(SslError.SSL_EXPIRED)
            || error.hasError(SslError.SSL_DATE_INVALID)) {
          offlineTitle.setText("Setting the clock\u2026");
          offlineText.setText("The frame's date is wrong after a power cut. It reloads once the time is set.");
          if (resumed) nudgeNetworkTime();
        }
        retryUrl = error.getUrl() != null ? error.getUrl() : savedUrl();
        handler.removeCallbacks(retry);
        handler.removeCallbacks(stall);
        retryPending = true;
        if (resumed) handler.postDelayed(retry, RETRY_MS);
      }
    });
    LinearLayout column = new LinearLayout(this);
    column.setOrientation(LinearLayout.VERTICAL);
    column.addView(buildPortalBar());
    column.addView(web, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
    FrameLayout root = new FrameLayout(this);
    root.addView(column);
    root.addView(buildOffline());
    menuButton = new Button(this);
    menuButton.setText("Menu");
    menuButton.setAllCaps(false);
    menuButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
    menuButton.setTextColor(Color.WHITE);
    menuButton.setContentDescription("Open dashboard controls");
    menuButton.setPadding(0, 0, 0, 0);
    GradientDrawable menuBackground = new GradientDrawable();
    menuBackground.setColor(Color.argb(220, 35, 35, 35));
    menuBackground.setCornerRadius(dp(10));
    menuBackground.setStroke(dp(1), Color.rgb(90, 90, 90));
    menuButton.setBackground(menuBackground);
    menuButton.setOnClickListener(v -> showControls.run());
    FrameLayout.LayoutParams menuPosition = new FrameLayout.LayoutParams(
        dp(72), dp(48), Gravity.BOTTOM | Gravity.LEFT);
    menuPosition.setMargins(dp(12), dp(12), dp(12), dp(12));
    root.addView(menuButton, menuPosition);
    applyMenuButtonFlag(getIntent());
    setContentView(root);

    String url = urlFrom(getIntent());
    load(url != null ? url : savedUrl());
    @SuppressWarnings("deprecation")
    IntentFilter connectivity = new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION);
    connectivity.addAction(Intent.ACTION_TIME_CHANGED); // network time arrived after a power cut
    registerReceiver(networkChange, connectivity);
    ConnectivityManager manager = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
    if (manager != null) {
      manager.registerNetworkCallback(new NetworkRequest.Builder()
          .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), weatherNetworkCallback);
      weatherNetworkCallbackRegistered = true;
    }
  }

  @Override
  protected void onResume() {
    super.onResume();
    resumed = true;
    if (!photoStorageRequested) {
      photoStorageRequested = true;
      uploadStorageAvailable();
    }
    removeReturnButton();
    applyBrightness(savedBrightness());
    wifiWasConnected = wifiConnected();
    calendar.active(true);
    weather.active(true);
    weatherNetworkValidated = weatherInternetValidated();
    refreshClockStatus(false);
    calendar.refresh(false, false);
    web.resumeTimers();
    web.onResume();
    restoreSettingsReturnPage(web.getUrl());
    com.amoah.homehq.app.NavigationService.setDashboardVisible(true);
    if (portalMode) {
      handler.removeCallbacks(portalCheck);
      handler.post(portalCheck);
    } else if (retryUrl != null && offline.getVisibility() == View.VISIBLE) {
      handler.removeCallbacks(retry);
      handler.removeCallbacks(stall);
      retryPending = true;
      handler.post(retry);
    }
  }

  @Override
  protected void onPause() {
    resumed = false;
    photoUpload.stop();
    calendar.active(false);
    weather.active(false);
    cancelExit();
    // pauseTimers affects every WebView in this app process. Native retries need pausing too.
    web.onPause();
    web.pauseTimers();
    handler.removeCallbacks(retry);
    handler.removeCallbacks(stall);
    handler.removeCallbacks(portalCheck);
    com.amoah.homehq.app.NavigationService.setDashboardVisible(false);
    if (!isNavigationServiceConnected()) showReturnButton();
    super.onPause();
  }

  @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(requestCode, permissions, results);
    if (requestCode == PHOTO_UPLOAD_STORAGE) {
      uploadPermissionPending = false;
      if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) photos.sharedStorageGranted();
    }
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);
    applyDebugFlag(intent);
    applyMenuButtonFlag(intent);
    applyBootanimFlag(intent);
    String url = urlFrom(intent);
    if (url != null) {
      closePortal();
      handler.removeCallbacks(retry);
      handler.removeCallbacks(stall);
      retryPending = false;
      retryUrl = url;
      load(url);
    }
  }

  /** A "url" extra is saved for later launches. A VIEW link from another app is shown, not saved. */
  private String urlFrom(Intent intent) {
    String saved = intent.getStringExtra(PREF_URL);
    if (saved == null) {
      String link = intent.getDataString();
      return link != null && isWebUrl(link) ? link : null;
    }
    if (!isWebUrl(saved)) return null;
    getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(PREF_URL, saved).apply();
    Log.i(TAG, "Saved dashboard URL: " + forLog(saved));
    return saved;
  }

  /**
   * The activity is exported, and an explicit intent skips the manifest's http/https filter. So
   * check both URL inputs: never load or save file:, content: or javascript:.
   */
  private static boolean isWebUrl(String url) {
    com.amoah.homehq.core.Result<Boolean, DashboardUrlPolicy.Error> result =
        DashboardUrlPolicy.isWebUrl(url);
    if (!result.isOk() || !result.value) Log.w(TAG, "Ignoring non-web dashboard URL");
    return result.isOk() && result.value;
  }

  /**
   * The URL without user info, query or fragment, for logcat. Those parts can carry API keys or
   * tokens, and any app with READ_LOGS (or anyone with ADB) can read the log.
   */
  static String forLog(String url) {
    com.amoah.homehq.core.Result<String, DashboardUrlPolicy.Error> result =
        DashboardUrlPolicy.safeLogValue(url);
    return result.isOk() ? result.value : "(invalid URL not logged)";
  }

  // Some WebViews report the page's certificate error before onPageStarted, so remember the
  // page here too.
  private void load(String url) {
    if (bundledUrl(url) && dashboard == null) startDashboardServer();
    mainUrl = url;
    web.loadUrl(url);
  }

  private void refreshClockStatus(boolean startup) {
    ClockStatusWorker worker = clockWorker;
    if (worker == null) return;
    worker.refresh(startup, status -> runOnUiThread(() -> {
      if (!isDestroyed()) clockStatus = status;
    }));
  }

  private String weatherState() {
    try {
      WeatherRepository.Status status = weather.status();
      org.json.JSONObject result = new org.json.JSONObject();
      result.put("status", status.checking ? "loading"
          : status.snapshot == null ? "unavailable" : "available");
      result.put("location", locationJson(status.location));
      result.put("temperatureUnit", status.temperatureUnit);
      result.put("lastSuccess", status.lastSuccessAt == 0
          ? org.json.JSONObject.NULL : status.lastSuccessAt);
      com.amoah.homehq.weather.WeatherStatusProjection.Failure failure =
          com.amoah.homehq.weather.WeatherStatusProjection.failure(status.error,
              status.failureCategory, status.failureDetail);
      result.put("failureCategory", failure.category() == null
          ? org.json.JSONObject.NULL : failure.category());
      result.put("diagnostics", failure.diagnostics() == null
          ? org.json.JSONObject.NULL : failure.diagnostics());
      if (status.snapshot == null) {
        result.put("current", org.json.JSONObject.NULL);
        result.put("hourly", new org.json.JSONArray());
      } else {
        com.amoah.homehq.weather.WeatherSnapshot snapshot = status.snapshot;
        com.amoah.homehq.weather.WeatherSnapshot.Current value = snapshot.current;
        org.json.JSONObject current = new org.json.JSONObject()
            .put("time", value.time).put("temperature", value.temperature)
            .put("apparentTemperature", value.apparentTemperature)
            .put("weatherCode", value.weatherCode).put("conditionCode", value.weatherCode)
            .put("isDay", value.isDay).put("windSpeed", value.windSpeed)
            .put("windDirection", value.windDirection).put("precipitation", 0);
        org.json.JSONArray hours = new org.json.JSONArray();
        for (com.amoah.homehq.weather.WeatherSnapshot.Hour valueHour : snapshot.hourly) {
          hours.put(new org.json.JSONObject().put("time", valueHour.time())
              .put("temperature", valueHour.temperature())
              .put("precipitationProbability", valueHour.precipitationProbability())
              .put("weatherCode", valueHour.weatherCode()).put("conditionCode", valueHour.weatherCode())
              .put("windSpeed", valueHour.windSpeed()));
        }
        result.put("current", current);
        result.put("hourly", hours);
      }
      org.json.JSONObject clock = clockStatus == null ? new org.json.JSONObject()
          : AndroidClockAdapters.statusJson(clockStatus);
      clock.put("detail", clockStatus == null
          ? "HomeHQ uses the Frameo's Android time and time zone."
          : ClockDetailPolicy.detail(clockStatus));
      result.put("clock", clock);
      return result.toString();
    } catch (org.json.JSONException failure) {
      return "{\"status\":\"unavailable\",\"temperatureUnit\":\"fahrenheit\",\"hourly\":[],\"failureCategory\":\"weather_unavailable\",\"diagnostics\":\"Weather state could not be read.\"}";
    }
  }

  private static Object locationJson(WeatherRepository.LocationStatus location)
      throws org.json.JSONException {
    if (location == null) return org.json.JSONObject.NULL;
    return new org.json.JSONObject().put("source", location.source).put("label", location.label)
        .put("latitude", location.latitude).put("longitude", location.longitude)
        .put("timezone", location.timezone).put("updatedAt", location.updatedAt);
  }

  private String weatherAction(String action, String value) {
    java.util.concurrent.FutureTask<String> request = new java.util.concurrent.FutureTask<>(() -> {
      if (action.equals("refresh")) { weather.active(true); weather.refresh(true); }
      else if (action.equals("automatic")) requestAutomaticLocation();
      else {
        final String[] problem = {null};
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        WeatherRepository.OperationCallback callback = result -> {
          if (!result.succeeded()) problem[0] = result.message;
          done.countDown();
        };
        if (action.equals("unit")) weather.setTemperatureUnit(value, callback);
        else weather.selectPlace(value, callback);
        try { done.await(35, java.util.concurrent.TimeUnit.SECONDS); }
        catch (InterruptedException interrupted) {
          Thread.currentThread().interrupt();
          problem[0] = "Weather action interrupted.";
        }
        if (problem[0] != null) return weatherActionError(problem[0]);
      }
      return weatherState();
    });
    if (action.equals("automatic")) handler.post(request); else request.run();
    try { return request.get(40, java.util.concurrent.TimeUnit.SECONDS); }
    catch (Exception failure) { request.cancel(false); return weatherActionError("Weather action timed out. Try again."); }
  }

  private String weatherActionError(String message) {
    try { return weather.state().put("actionError", message).toString(); }
    catch (org.json.JSONException failure) { return "{\"actionError\":\"Weather action failed.\"}"; }
  }

  private String weatherPlaces(String query) {
    final org.json.JSONObject result = new org.json.JSONObject();
    final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
    weather.updateLocation(query, (places, error) -> {
      try { result.put("places", places); if (error != null) result.put("error", error); }
      catch (org.json.JSONException ignored) { }
      done.countDown();
    });
    try { done.await(20, java.util.concurrent.TimeUnit.SECONDS); }
    catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
    return result.toString();
  }

  private void requestAutomaticLocation() {
    if (Settings.Secure.getInt(getContentResolver(), Settings.Secure.LOCATION_MODE,
        Settings.Secure.LOCATION_MODE_OFF) == Settings.Secure.LOCATION_MODE_OFF) {
      weather.updateLocation(error -> { });
      return;
    }
    weather.updateLocation(error -> { });
  }


  private String savedUrl() {
    return getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_URL, DEFAULT_URL);
  }

  private PhotoUploadServer.WifiBinding uploadWifiAddress() {
    if (!resumed) return null;
    ConnectivityManager connectivity = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
    if (connectivity == null) return null;
    for (Network network : connectivity.getAllNetworks()) {
      NetworkCapabilities capabilities = connectivity.getNetworkCapabilities(network);
      if (capabilities == null || !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue;
      LinkProperties links = connectivity.getLinkProperties(network);
      if (links == null) continue;
      for (LinkAddress link : links.getLinkAddresses()) {
        InetAddress address = link.getAddress();
        if (address instanceof Inet4Address && !address.isLoopbackAddress() && !address.isLinkLocalAddress()) {
          return new PhotoUploadServer.WifiBinding((Inet4Address) address, network);
        }
      }
    }
    return null;
  }

  private boolean uploadStorageAvailable() {
    String permission = Manifest.permission.WRITE_EXTERNAL_STORAGE;
    if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
      return Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState());
    }
    runOnUiThread(() -> {
      if (resumed && !uploadPermissionPending && checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
        uploadPermissionPending = true;
        requestPermissions(new String[] {permission}, PHOTO_UPLOAD_STORAGE);
      }
    });
    return false;
  }

  private void startDashboardServer() {
    try {
      dashboard = new DashboardServer(name -> getAssets().open(name), new DashboardServer.CalendarActions() {
        @Override public String read(java.util.Map<String, String> query)
            throws org.json.JSONException, java.io.IOException {
          com.amoah.homehq.core.Result<com.amoah.homehq.calendar.CalendarRequest,
              CalendarRequestParser.Error> request = CalendarRequestParser.parse(query, java.util.TimeZone.getDefault());
          if (!request.isOk()) throw new java.io.IOException(request.error.message);
          return calendar.read(request.value).toString();
        }
        @Override public void refresh(boolean manual) throws java.io.IOException { calendar.refresh(manual, false); }
        @Override public String state() throws org.json.JSONException, java.io.IOException { return calendar.state().toString(); }
      }, new DashboardServer.TodoActions() {
        @Override public String list(String selectedDate, String today) throws org.json.JSONException {
          return todos.list(selectedDate, today);
        }
        @Override public String add(String title, String assignedDate, String createdDate, String createdAt)
            throws org.json.JSONException {
          return todos.add(title, assignedDate, createdDate, parseEpochMillis(createdAt));
        }
        @Override public String complete(String id, String completedDate, String completedAt)
            throws org.json.JSONException {
          return todos.complete(id, completedDate, parseEpochMillis(completedAt));
        }
        @Override public String delete(String id) throws org.json.JSONException { return todos.delete(id); }
      }, new DashboardServer.ShoppingActions() {
        @Override public String read() throws org.json.JSONException { return shopping.read(); }
        @Override public String addItem(String name, String category, String quantity, String storeId)
            throws org.json.JSONException { return shopping.addItem(name, category, quantity, storeId); }
        @Override public String addCatalogItem(String id, String quantity, String storeId)
            throws org.json.JSONException { return shopping.addCatalogItem(id, quantity, storeId); }
        @Override public String setQuantity(String id, String quantity) throws org.json.JSONException {
          return shopping.setQuantity(id, quantity);
        }
        @Override public String checkOff(String id) throws org.json.JSONException { return shopping.checkOff(id); }
        @Override public String clear() throws org.json.JSONException { return shopping.clear(); }
        @Override public String addStore(String name) throws org.json.JSONException { return shopping.addStore(name); }
        @Override public String renameStore(String id, String name) throws org.json.JSONException {
          return shopping.renameStore(id, name);
        }
        @Override public String removeStore(String id) throws org.json.JSONException { return shopping.removeStore(id); }
        @Override public String addUsual(String name, String category, String preferredStoreId)
            throws org.json.JSONException { return shopping.addUsual(name, category, preferredStoreId); }
        @Override public String updateUsual(String id, String name, String category, String preferredStoreId)
            throws org.json.JSONException { return shopping.updateUsual(id, name, category, preferredStoreId); }
        @Override public String removeUsual(String id) throws org.json.JSONException { return shopping.removeUsual(id); }
        @Override public String addUsualToList(String id) throws org.json.JSONException {
          return shopping.addUsualToList(id);
        }
      }, new DashboardServer.PhotoActions() {
        @Override public String read(String imageToken) throws org.json.JSONException { return photos.read(imageToken).toString(); }
        @Override public void favourite(String id, boolean value) throws java.io.IOException { photos.favourite(id, value); }
        @Override public void delete(String id) throws java.io.IOException { photos.delete(id); }
        @Override public java.io.File image(String id, String filename) { return photos.image(id, filename); }
      }, photoUpload, new DashboardServer.SettingsActions() {
        @Override public String run(String action, String level) {
          return dispatchSettingsAction(action, level);
        }

        @Override public int brightness() { return savedBrightness(); }
      }, new DashboardServer.WeatherActions() {
        @Override public String state() { refreshClockStatus(false); return weatherState(); }
        @Override public String refresh() { return weatherAction("refresh", null); }
        @Override public String unit(String value) { return weatherAction("unit", value); }
        @Override public String automaticLocation() { return weatherAction("automatic", null); }
        @Override public String places(String query) { return weatherPlaces(query); }
        @Override public String selectPlace(String id) { return weatherAction("select", id); }
      }, DashboardServer.PORT, dashboardToken(), dashboardToken());
      dashboard.start();
    } catch (IOException failure) {
      Log.w(TAG, "Could not start the dashboard listener");
    }
  }

  private static long parseEpochMillis(String value) {
    if (value == null || !value.matches("[0-9]{1,16}")) {
      throw new com.amoah.homehq.todo.TodoFailure(400, "invalid_time");
    }
    try {
      return Long.parseLong(value);
    } catch (NumberFormatException invalidTime) {
      throw new com.amoah.homehq.todo.TodoFailure(400, "invalid_time");
    }
  }

  private static String dashboardToken() {
    byte[] random = new byte[32];
    new java.security.SecureRandom().nextBytes(random);
    return android.util.Base64.encodeToString(random,
        android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
  }

  private static boolean bundledUrl(String url) {
    com.amoah.homehq.core.Result<Boolean, DashboardUrlPolicy.Error> result =
        DashboardUrlPolicy.isBundledUrl(url, DashboardServer.HOST);
    return result.isOk() && result.value;
  }

  private void shareCalendarSession(WebView view, String url) {
    if (dashboard == null || !bundledUrl(url)) return;
    String origin = JSONObject.quote(DashboardServer.ORIGIN);
    String session = JSONObject.quote(dashboard.token());
    view.evaluateJavascript("if (location.origin === " + origin + ") {"
        + "window.homeHQCalendarSession = " + session + ";"
        + "window.dispatchEvent(new Event('homehq-calendar-ready')); }", null);
  }

  private void restoreSettingsReturnPage(String url) {
    String page = settingsReturnPage;
    if (!resumed || page == null || !bundledUrl(url)) return;
    requestWebNavigation(page, handled -> {
      if (handled && page.equals(settingsReturnPage)) settingsReturnPage = null;
    });
  }

  private void requestWebNavigation(String page, NavigationCallback callback) {
    String destination = JSONObject.quote(page);
    web.evaluateJavascript("window.homeHQNavigation"
        + " ? window.homeHQNavigation.navigate(" + destination + ")"
        + " : ({ok:false,error:'page-not-ready'})", result -> {
          boolean handled = false;
          try {
            JSONObject response = new JSONObject(result);
            handled = response.optBoolean("ok", false);
          } catch (org.json.JSONException invalidResult) {
            Log.w(TAG, "Web navigation returned an invalid result");
          }
          callback.complete(handled);
        });
  }

  private void openCalendarSource() {
    EditText field = new EditText(this);
    field.setSingleLine(true);
    field.setInputType(android.text.InputType.TYPE_CLASS_TEXT
        | android.text.InputType.TYPE_TEXT_VARIATION_URI
        | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    field.setHint("Paste the public iCloud calendar link");
    AlertDialog.Builder builder = new AlertDialog.Builder(this).setTitle("Calendar source")
        .setMessage("In iCloud Calendar, turn on Public Calendar and copy the link.")
        .setView(field).setNegativeButton("Cancel", null).setPositiveButton("Save", null);
    if (calendar.configured()) builder.setNeutralButton("Remove source", (dialog, which) ->
        new AlertDialog.Builder(this).setTitle("Remove the calendar from this frame?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Remove", (confirm, remove) ->
                calendar.remove(error -> runOnUiThread(() -> calendarSourceResult(error))))
            .show());
    AlertDialog dialog = builder.create();
    dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        .setOnClickListener(button -> {
          button.setEnabled(false);
          calendar.replace(field.getText().toString(), error -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || !dialog.isShowing()) return;
            if (error == null) {
              dialog.dismiss();
              calendarSourceResult(null);
            } else {
              field.setError(error);
              button.setEnabled(true);
            }
          }));
        }));
    dialog.show();
  }

  private void calendarSourceResult(String error) {
    if (isFinishing() || isDestroyed()) return;
    if (error != null) new AlertDialog.Builder(this).setMessage(error).setPositiveButton("OK", null).show();
    else web.evaluateJavascript("window.dispatchEvent(new Event('homehq-calendar-source-changed'))", null);
  }

  private int dp(float v) {
    return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
  }

  private View buildOffline() {
    offline = new LinearLayout(this);
    offline.setOrientation(LinearLayout.VERTICAL);
    offline.setGravity(Gravity.CENTER);
    offline.setBackgroundColor(Color.rgb(17, 17, 17));
    offline.setVisibility(View.GONE);
    offline.setClickable(true); // keep taps off the error page underneath

    offlineTitle = new TextView(this);
    offlineTitle.setTextColor(Color.WHITE);
    offlineTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 40);
    offlineTitle.setGravity(Gravity.CENTER);
    offline.addView(offlineTitle);

    offlineText = new TextView(this);
    offlineText.setTextColor(Color.rgb(170, 170, 170));
    offlineText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
    offlineText.setGravity(Gravity.CENTER);
    offlineText.setPadding(dp(24), dp(12), dp(24), dp(28));
    offline.addView(offlineText);

    Button wifi = new Button(this);
    wifi.setText("Open Wi-Fi settings");
    wifi.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
    wifi.setPadding(dp(32), dp(16), dp(32), dp(16));
    wifi.setOnClickListener(v -> openWifiSettings());
    offline.addView(wifi, new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

    signIn = new Button(this);
    signIn.setText("Sign in to Wi-Fi");
    signIn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
    signIn.setPadding(dp(32), dp(16), dp(32), dp(16));
    signIn.setVisibility(View.GONE);
    signIn.setOnClickListener(v -> openPortal());
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    lp.topMargin = dp(16);
    offline.addView(signIn, lp);
    return offline;
  }

  /** The strip above the Wi-Fi sign-in page. */
  private View buildPortalBar() {
    portalBar = new LinearLayout(this);
    portalBar.setOrientation(LinearLayout.HORIZONTAL);
    portalBar.setGravity(Gravity.CENTER_VERTICAL);
    portalBar.setBackgroundColor(Color.rgb(17, 17, 17));
    portalBar.setPadding(dp(16), dp(8), dp(8), dp(8));
    portalBar.setVisibility(View.GONE);

    portalText = new TextView(this);
    portalText.setTextColor(Color.WHITE);
    portalText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
    portalBar.addView(portalText, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

    Button cancel = new Button(this);
    cancel.setText("Cancel");
    cancel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
    cancel.setOnClickListener(v -> {
      portalDismissed = true;
      leavePortal();
    });
    portalBar.addView(cancel);
    return portalBar;
  }

  /** Probes PORTAL_PROBE off the main thread; the result goes to onProbe. One probe at a time. */
  private void checkPortal() {
    if (!resumed || probing) return;
    probing = true;
    portalWorker.execute(() -> {
      int result = probePortal();
      handler.post(() -> {
        probing = false;
        if (!isDestroyed() && resumed) onProbe(result);
      });
    });
  }

  /** Runs on a background thread. Redirects are not followed, so a portal's redirect counts as a portal. */
  static int probePortal() {
    HttpURLConnection c = null;
    try {
      c = (HttpURLConnection) new URL(PORTAL_PROBE).openConnection();
      c.setInstanceFollowRedirects(false);
      c.setUseCaches(false);
      c.setConnectTimeout(PROBE_TIMEOUT_MS);
      c.setReadTimeout(PROBE_TIMEOUT_MS);
      int code = c.getResponseCode();
      // Like Android: an empty 200 (some proxies send it for 204) also means online.
      PortalPolicy.Probe result = PortalPolicy.classifyResponse(code, c.getContentLength());
      if (result == PortalPolicy.Probe.ONLINE) return PROBE_ONLINE;
      if (result == PortalPolicy.Probe.PORTAL) {
        Log.i(TAG, "Wi-Fi sign-in page found (probe answered " + code + ")");
        return PROBE_PORTAL;
      }
      return PROBE_FAILED;
    } catch (IOException e) {
      return PROBE_FAILED;
    } finally {
      if (c != null) c.disconnect();
    }
  }

  private void onProbe(int result) {
    PortalPolicy.Probe probe = result == PROBE_ONLINE ? PortalPolicy.Probe.ONLINE
        : result == PROBE_PORTAL ? PortalPolicy.Probe.PORTAL : PortalPolicy.Probe.FAILED;
    PortalPolicy.Plan plan = PortalPolicy.plan(resumed, portalMode, wifiConnected(), portalDismissed,
        portalFailed, offline.getVisibility() == View.VISIBLE, probe,
        SystemClock.elapsedRealtime() - portalSince, PORTAL_GIVE_UP_MS);
    if (resumed) portalFound = plan.portalFound();
    switch (plan.action()) {
      case OPEN_PORTAL:
        openPortal();
        return;
      case UPDATE_SIGN_IN:
        setOfflineText();
        return;
      case RETURN_TO_DASHBOARD:
        if (plan.dismissPortal()) portalDismissed = true;
        Log.i(TAG, result == PROBE_ONLINE ? "Signed in to Wi-Fi, back to the dashboard" : "Leaving Wi-Fi sign-in");
        leavePortal();
        return;
      case RELOAD_PORTAL:
        portalFailed = false;
        load(PORTAL_PROBE);
        handler.postDelayed(portalCheck, PORTAL_CHECK_MS);
        return;
      case CHECK_AGAIN:
        handler.postDelayed(portalCheck, PORTAL_CHECK_MS);
        return;
      case NONE:
        return;
    }
  }

  /**
   * Shows the network's sign-in page in place of the dashboard. Loading the probe URL lets the
   * portal redirect to its own page, as Android's sign-in app does.
   */
  private void openPortal() {
    portalMode = true;
    portalDismissed = false;
    portalFailed = false;
    portalSince = SystemClock.elapsedRealtime();
    handler.removeCallbacks(retry);
    handler.removeCallbacks(stall);
    handler.removeCallbacks(portalCheck);
    retryPending = false;
    if (retryUrl == null) retryUrl = savedUrl();
    portalText.setText("This Wi-Fi needs you to accept its terms. The dashboard comes back once the frame is online.");
    portalBar.setVisibility(View.VISIBLE);
    offline.setVisibility(View.GONE);
    load(PORTAL_PROBE);
    handler.postDelayed(portalCheck, PORTAL_CHECK_MS);
  }

  /** Closes the sign-in page and loads the dashboard again. */
  private void leavePortal() {
    closePortal();
    load(retryUrl != null ? retryUrl : savedUrl());
  }

  private void closePortal() {
    if (!portalMode) return;
    portalMode = false;
    handler.removeCallbacks(portalCheck);
    portalBar.setVisibility(View.GONE);
  }

  /**
   * Asks Android to fetch network time again, by turning automatic time off and on, at most once a
   * minute while the date is wrong and Wi-Fi is up. Android 6's time service gives up when its
   * boot-time attempts fail (Wi-Fi not ready yet, or a router that doesn't answer NTP) and waits
   * 24 h, leaving a frame with no clock battery in 1969. Seen on an RK3126 Frameo frame, where
   * `settings put global auto_time 0` then `1` set the time within seconds.
   * Needs the same optional grant as the navigation repair (WRITE_SECURE_SETTINGS); does nothing
   * if automatic time was turned off on purpose.
   */
  private void nudgeNetworkTime() {
    if (checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != PackageManager.PERMISSION_GRANTED) return;
    if (!wifiConnected()) return;
    long now = SystemClock.elapsedRealtime();
    if (now - lastTimeNudge < TIME_NUDGE_MS) return;
    ContentResolver cr = getContentResolver();
    if (Settings.Global.getInt(cr, Settings.Global.AUTO_TIME, 1) != 1) return;
    lastTimeNudge = now;
    try {
      Settings.Global.putInt(cr, Settings.Global.AUTO_TIME, 0);
      Settings.Global.putInt(cr, Settings.Global.AUTO_TIME, 1);
      Log.i(TAG, "Clock is wrong; asked Android for network time again");
    } catch (SecurityException e) {
      Log.w(TAG, "Could not re-request network time: " + e);
    }
  }

  private boolean wifiConnected() {
    ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
    @SuppressWarnings("deprecation")
    NetworkInfo n = cm != null ? cm.getNetworkInfo(ConnectivityManager.TYPE_WIFI) : null;
    return n != null && n.isConnected();
  }

  private void showOffline() {
    boolean wifi = setOfflineText();
    offline.setVisibility(View.VISIBLE);
    // On Wi-Fi, a sign-in page may be what's blocking the dashboard.
    if (wifi) checkPortal();
  }

  /** Fills in the offline screen for the current state; returns whether Wi-Fi is connected. */
  private boolean setOfflineText() {
    boolean wifi = wifiConnected();
    if (!wifi) {
      // A new network gets its sign-in page opened again, even if the last one was closed.
      portalFound = false;
      portalDismissed = false;
    }
    signIn.setVisibility(wifi && portalFound ? View.VISIBLE : View.GONE);
    if (wifi && portalFound) {
      offlineTitle.setText("Sign in to Wi-Fi");
      offlineText.setText("This Wi-Fi shows a page where you accept its terms before the frame can go online.");
    } else if (wifi) {
      offlineTitle.setText("Can't reach the dashboard");
      offlineText.setText("Wi-Fi is connected. Retrying every few seconds.");
    } else {
      offlineTitle.setText("Connect to Wi-Fi?");
      offlineText.setText("The frame isn't on Wi-Fi. The dashboard comes back by itself once it is.");
    }
    return wifi;
  }

  private void openWifiSettings() {
    String error = runSettingsAction("wifi", null, "home");
    if (error != null) new AlertDialog.Builder(this).setMessage(error).setPositiveButton("OK", null).show();
  }

  private String dispatchSettingsAction(String action, String level) {
    java.util.concurrent.FutureTask<String> request =
        new java.util.concurrent.FutureTask<>(() -> runSettingsAction(action, level, "settings"));
    handler.post(request);
    try {
      return request.get(2, java.util.concurrent.TimeUnit.SECONDS);
    } catch (Exception failure) {
      request.cancel(false);
      return "Could not open that setting. Try again.";
    }
  }

  private String runSettingsAction(String action, String level, String returnPage) {
    if (action == null || !resumed || isFinishing()) return "HomeHQ is unavailable.";
    com.amoah.homehq.core.Result<SettingsPolicy.Plan, SettingsPolicy.Error> planned =
        SettingsPolicy.plan(action, level);
    if (!planned.isOk()) {
      if (planned.error == SettingsPolicy.Error.INVALID_BRIGHTNESS) return "Invalid brightness.";
      if (planned.error == SettingsPolicy.Error.UNKNOWN_ACTION) return "Unknown settings action.";
      return "HomeHQ is unavailable.";
    }
    SettingsPolicy.Plan plan = planned.value;
    try {
      switch (plan.action()) {
        case CALENDAR:
          openCalendarSource();
          return null;
        case BRIGHTNESS:
          getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt("brightness", plan.brightness()).apply();
          applyBrightness(plan.brightness());
          return null;
        case RELOAD:
          web.reload();
          return null;
        case TIME:
          settingsReturnPage = returnPage;
          startActivity(new Intent(Settings.ACTION_DATE_SETTINGS));
          return null;
        case WIFI:
        case ANDROID:
        case LAUNCHER:
          break;
      }
      if (!isNavigationServiceConnected() && !showReturnButton()) {
        return "HomeHQ needs permission to display over other apps so you can return from Android settings.";
      }
      settingsReturnPage = returnPage;
      if (plan.action() == SettingsPolicy.Action.LAUNCHER) openLauncher();
      else if (plan.action() == SettingsPolicy.Action.WIFI) {
        try {
          startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));
        } catch (android.content.ActivityNotFoundException missing) {
          startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
      } else startActivity(new Intent(Settings.ACTION_SETTINGS));
      return null;
    } catch (RuntimeException failure) {
      settingsReturnPage = null;
      removeReturnButton();
      return "Could not open that setting.";
    }
  }

  private int savedBrightness() {
    return getSharedPreferences(PREFS, MODE_PRIVATE).getInt("brightness", 0);
  }

  private void applyBrightness(int level) {
    WindowManager.LayoutParams attributes = getWindow().getAttributes();
    attributes.screenBrightness = level == 0 ? WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE : level / 100f;
    getWindow().setAttributes(attributes);
  }

  private boolean showReturnButton() {
    if (returnButton != null || !Settings.canDrawOverlays(this)) return returnButton != null;
    Button button = DashboardReturn.createButton(this);
    int type = android.os.Build.VERSION.SDK_INT >= 26
        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE;
    WindowManager.LayoutParams position = new WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, dp(DashboardReturn.HEIGHT_DP),
        type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, android.graphics.PixelFormat.TRANSLUCENT);
    position.gravity = Gravity.BOTTOM | Gravity.RIGHT;
    position.x = dp(16);
    position.y = dp(16);
    position.setTitle("HomeHQ return");
    getWindowManager().addView(button, position);
    returnButton = button;
    return true;
  }

  private void removeReturnButton() {
    if (returnButton == null) return;
    getWindowManager().removeView(returnButton);
    returnButton = null;
  }

  /**
   * Some frames (PF1007L) run a vendor BackgroundManagerService that drops the navigation service
   * after the dashboard is updated or force-stopped, leaving no way back from Settings. If the owner
   * opted in by granting WRITE_SECURE_SETTINGS, put the service back on the enabled list:
   *   adb shell pm grant com.amoah.homehq android.permission.WRITE_SECURE_SETTINGS
   * Android 6 also leaves the service listed but unbound after the dashboard's process is killed (the
   * Denver PFF-1015's low-RAM mode kills it on every app switch), so rebind it if it isn't running.
   */
  private void keepNavigationEnabled() {
    if (checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != PackageManager.PERMISSION_GRANTED) return;
    String services = enabledAccessibilityServices();
    boolean listed = isNavigationListed(services);
    boolean accessibilityEnabled = Settings.Secure.getInt(
        getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1;
    NavigationPolicy.Rebind rebind =
        NavigationPolicy.planRebind(listed, accessibilityEnabled, isNavigationServiceConnected());
    if (rebind == NavigationPolicy.Rebind.LIST_SERVICE) {
      setNavigationServices(withNavigation(services));
      Log.i(TAG, "Re-enabled navigation service");
      return;
    }
    if (rebind == NavigationPolicy.Rebind.ENABLE_ACCESSIBILITY) {
      setAccessibilityEnabled();
    }
    if (rebind != NavigationPolicy.Rebind.NONE) {
      handler.postDelayed(checkNavigationBinding, NAV_CHECK_MS);
    }
  }

  private void checkNavigationBinding() {
    if (isNavigationServiceConnected()) return;
    String services = enabledAccessibilityServices();
    // Writing the same list does not notify Android, so remove and restore the service.
    setNavigationServices(withoutNavigation(services));
    rebindHandler.postDelayed(completeNavigationRebind, NAV_REBIND_MS);
    Log.i(TAG, "Navigation service listed but not running, rebinding");
  }

  private String navigationService() {
    return getPackageName() + "/" + NavigationService.class.getName();
  }

  private String enabledAccessibilityServices() {
    return Settings.Secure.getString(
        getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
  }

  private String navigationServicesForCurrentState() {
    return withNavigation(enabledAccessibilityServices());
  }

  private String withNavigation(String services) {
    return NavigationPolicy.withService(services, getPackageName(), manifestNavigationService());
  }

  private boolean isNavigationListed(String services) {
    return NavigationPolicy.containsService(services, getPackageName(), manifestNavigationService());
  }

  /** The enabled services list without the navigation service. */
  private String withoutNavigation(String services) {
    return NavigationPolicy.withoutService(services, getPackageName(), manifestNavigationService());
  }

  private String manifestNavigationService() {
    return new ComponentName(this, NavigationService.class).getClassName();
  }

  private boolean isNavigationServiceConnected() {
    return com.amoah.homehq.app.NavigationService.isConnected();
  }

  private void setNavigationServices(String services) {
    try {
      Settings.Secure.putString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, services);
      if (Settings.Secure.getInt(getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 0) != 1) {
        Settings.Secure.putString(getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, "1");
      }
    } catch (SecurityException e) {
      Log.w(TAG, "Could not update navigation service", e);
    }
  }

  /** Master switch only: a correct services list is left untouched. */
  private void setAccessibilityEnabled() {
    try {
      Settings.Secure.putString(getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, "1");
    } catch (SecurityException e) {
      Log.w(TAG, "Could not update accessibility master switch", e);
    }
  }

  private void openLauncher() {
    Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
    for (ResolveInfo info : getPackageManager().queryIntentActivities(home, 0)) {
      String pkg = info.activityInfo.packageName;
      if (pkg.equals(getPackageName()) || pkg.equals("com.android.settings")) continue;
      startActivity(new Intent(home).setComponent(new ComponentName(pkg, info.activityInfo.name)));
      return;
    }
    startActivity(new Intent(Settings.ACTION_SETTINGS));
  }

  @Override
  protected void onDestroy() {
    removeReturnButton();
    unregisterReceiver(networkChange);
    if (weatherNetworkCallbackRegistered) {
      weatherNetworkCallbackRegistered = false;
      ConnectivityManager manager = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
      if (manager != null) manager.unregisterNetworkCallback(weatherNetworkCallback);
    }
    handler.removeCallbacksAndMessages(null);
    rebindHandler.removeCallbacks(checkNavigationBinding);
    portalWorker.shutdownNow();
    if (bootanimThread != null) bootanimThread.interrupt();
    if (dashboard != null) dashboard.close();
    if (photoUpload != null) photoUpload.close();
    if (calendar != null) calendar.close();
    if (photos != null) photos.close();
    if (weather != null) weather.close();
    if (todos != null) todos.close();
    if (shopping != null) shopping.close();
    if (clockWorker != null) clockWorker.close();
    if (web != null) web.destroy();
    super.onDestroy();
  }

  /** Remote debugging only when explicitly requested; any normal launch turns it back off. */
  private void applyDebugFlag(Intent intent) {
    boolean debug = intent != null && intent.getBooleanExtra("debug", false);
    WebView.setWebContentsDebuggingEnabled(debug);
    Log.i(TAG, "WebView remote debugging " + (debug ? "ON" : "off"));
  }

  /** A saved opt-in for panels where the two-finger gesture is unreliable. */
  private void applyMenuButtonFlag(Intent intent) {
    if (intent != null && intent.hasExtra(PREF_MENU_BUTTON)) {
      getSharedPreferences(PREFS, MODE_PRIVATE).edit()
          .putBoolean(PREF_MENU_BUTTON, intent.getBooleanExtra(PREF_MENU_BUTTON, false)).apply();
    }
    menuButton.setVisibility(getSharedPreferences(PREFS, MODE_PRIVATE)
        .getBoolean(PREF_MENU_BUTTON, false) ? View.VISIBLE : View.GONE);
  }

  /**
   * A saved opt-in for frames whose vendor boot animation keeps covering the dashboard after a power
   * cut. sys.bootanim.exit is a per-boot property, so it has to be set again on every start. It
   * works without root only where SELinux is permissive or the app runs as system; where it is
   * refused, setprop fails, the failure is logged and nothing else changes.
   */
  private void applyBootanimFlag(Intent intent) {
    if (intent != null && intent.hasExtra(PREF_BOOTANIM_EXIT)) {
      getSharedPreferences(PREFS, MODE_PRIVATE).edit()
          .putBoolean(PREF_BOOTANIM_EXIT, intent.getBooleanExtra(PREF_BOOTANIM_EXIT, false)).apply();
    }
    boolean enabled = getSharedPreferences(PREFS, MODE_PRIVATE)
        .getBoolean(PREF_BOOTANIM_EXIT, false);
    Log.i(TAG, "Boot animation exit " + (enabled ? "on" : "off"));
    if (bootanimThread != null) bootanimThread.interrupt();
    if (!enabled) return;
    bootanimThread = new Thread(new Runnable() {
      @Override
      public void run() {
        // The property service may not be ready at the first start after a power cut, so try
        // twice. Both attempts are cheap and setting it when the animation is already gone is
        // harmless.
        for (int attempt = 0; attempt < 2; attempt++) {
          if (Thread.currentThread().isInterrupted()
              || !getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(PREF_BOOTANIM_EXIT, false)) return;
          Process process = null;
          try {
            process = Runtime.getRuntime().exec(
                new String[] {"/system/bin/setprop", "sys.bootanim.exit", "1"});
            // Process.waitFor(timeout) requires API 26; bounded polling also works on API 23.
            long deadline = SystemClock.elapsedRealtime() + 2000;
            while (true) {
              try {
                int rc = process.exitValue();
                if (rc != 0) Log.w(TAG, "setprop sys.bootanim.exit exited " + rc);
                break;
              } catch (IllegalThreadStateException running) {
                if (SystemClock.elapsedRealtime() >= deadline) {
                  Log.w(TAG, "setprop sys.bootanim.exit timed out");
                  break;
                }
                Thread.sleep(50);
              }
            }
          } catch (IOException e) {
            Log.w(TAG, "Could not set sys.bootanim.exit");
            return;
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
          } finally {
            if (process != null) process.destroy();
          }
          if (attempt == 0) {
            try {
              Thread.sleep(RETRY_MS);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
              return;
            }
          }
        }
      }
    }, "bootanim-exit");
    bootanimThread.start();
  }

  /** Watches for the two-finger exit hold; all touches still go to the page (after a stale-touch reset). */
  @Override
  public boolean dispatchTouchEvent(MotionEvent e) {
    switch (e.getActionMasked()) {
      case MotionEvent.ACTION_DOWN:
        // Android sends DOWN only when every earlier finger has lifted. If the page still holds a
        // touch from before (see cancelPageTouches), clear it first so this tap is not read as a
        // second finger. With no stale touch the cancel is a no-op.
        cancelPageTouches();
        break;
      case MotionEvent.ACTION_POINTER_DOWN:
        {
          TouchHoldPolicy.TwoFingerTouch touch = readTwoFingerTouch(e);
          long eventTime = SystemClock.elapsedRealtime();

          if (exitHold.pointerDown(touch, eventTime)) {
            handler.removeCallbacks(finishExitHold);
            handler.postDelayed(finishExitHold, EXIT_HOLD_MS);
          } else {
            cancelExit();
          }
        }
        break;
      case MotionEvent.ACTION_MOVE:
        {
          if (exitHold.armed()) {
            int pointerCount = e.getPointerCount();
            for (int index = 0; index < pointerCount && index < touchPointerIds.length; index++) {
              touchPointerIds[index] = e.getPointerId(index);
              touchPointerXs[index] = e.getX(index);
              touchPointerYs[index] = e.getY(index);
            }

            if (!exitHold.move(touchPointerIds, touchPointerXs, touchPointerYs)) cancelExit();
          }
        }
        break;
      case MotionEvent.ACTION_POINTER_UP:
      case MotionEvent.ACTION_UP:
      case MotionEvent.ACTION_CANCEL:
        cancelExit();
        break;
      default:
        break;
    }
    return super.dispatchTouchEvent(e);
  }

  private static TouchHoldPolicy.TwoFingerTouch readTwoFingerTouch(MotionEvent event) {
    int pointerCount = event.getPointerCount();
    TouchHoldPolicy.TouchPointer first = new TouchHoldPolicy.TouchPointer(
        event.getPointerId(0), event.getX(0), event.getY(0));
    if (pointerCount < 2) {
      return new TouchHoldPolicy.TwoFingerTouch(pointerCount, first,
          new TouchHoldPolicy.TouchPointer(-1, 0, 0));
    }
    TouchHoldPolicy.TouchPointer second = new TouchHoldPolicy.TouchPointer(
        event.getPointerId(1), event.getX(1), event.getY(1));
    return new TouchHoldPolicy.TwoFingerTouch(pointerCount, first, second);
  }

  private void cancelExit() {
    if (!exitHold.armed()) return;
    exitHold.cancel();
    handler.removeCallbacks(finishExitHold);
  }

  /**
   * Ends any touch the page thinks is still down. On a PF1007L (2026-10-16) the WebView sometimes
   * kept one touch "down" for good after the two-finger controls opened (not every time), while
   * Android reported no touch at all. Every later tap then arrived as a second finger and the page
   * ignored it (no pointerdown). A cancel resets the page's touch state; with no touch active it
   * does nothing.
   */
  private void cancelPageTouches() {
    if (web == null) return;
    // The stuck touch was pointer id 1 (the second finger of the hold), so a single-pointer cancel
    // (id 0) left it in place. Name every id the panel can use; the page ignores ids it isn't holding.
    MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[CANCEL_POINTER_IDS];
    MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[CANCEL_POINTER_IDS];
    for (int i = 0; i < CANCEL_POINTER_IDS; i++) {
      props[i] = new MotionEvent.PointerProperties();
      props[i].id = i;
      props[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
      coords[i] = new MotionEvent.PointerCoords();
    }
    long now = SystemClock.uptimeMillis();
    MotionEvent cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, CANCEL_POINTER_IDS,
        props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
    web.dispatchTouchEvent(cancel);
    cancel.recycle();
  }

  @Override
  public void onWindowFocusChanged(boolean hasFocus) {
    super.onWindowFocusChanged(hasFocus);
    if (hasFocus) hideSystemUi();
    else cancelPageTouches(); // a dialog or another app took over mid-touch
  }

  private void hideSystemUi() {
    getWindow().getDecorView().setSystemUiVisibility(
        View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_FULLSCREEN
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
  }

  @Override
  public void onBackPressed() {
    if (bundledUrl(web.getUrl()) && "settings".equals(Uri.parse(web.getUrl()).getFragment())) {
      requestWebNavigation("home", ignored -> {});
    } else if (web.canGoBack()) web.goBack();
  }
}
