package com.amoah.homehq;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.SystemClock;
import android.provider.Settings;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.TimeZone;
import org.json.JSONObject;

/**
 * Detects an untrustworthy Android clock and requests Android-managed network time recovery.
 *
 * <p>MainActivity integration:
 *
 * <pre>{@code
 * clock = new ClockRepository(this, () -> {
 *   nudgeNetworkTime();
 *   return true;
 * });
 * ClockStatus status = clock.refresh(true);
 * }</pre>
 *
 * Call {@link #refresh(boolean)} at startup with {@code true} and after a clock change or other
 * detected problem with {@code false}. The callback must use Android's automatic-time mechanism,
 * must not set the time or timezone directly, and must return whether the request succeeded.
 */
public final class ClockRepository {
  static final long MAX_TRUSTED_TIME_DIFFERENCE_MILLIS = 2 * 60 * 1000L;
  static final long DATE_HEADER_RESOLUTION_MILLIS = 1000L;
  static final long NETWORK_TIME_RETRY_MILLIS = 60 * 1000L;
  static final long MIN_PLAUSIBLE_TIME_MILLIS = 1577836800000L;
  static final long MAX_PLAUSIBLE_TIME_MILLIS = 4102444800000L;

  private final WallClock wallClock;
  private final TrustedTimeChecker trustedTimeChecker;
  private final DeviceState deviceState;
  private final NetworkTimeNudger networkTimeNudger;
  private long lastNetworkTimeRetryMillis = -NETWORK_TIME_RETRY_MILLIS;

  public ClockRepository(
      WallClock wallClock,
      TrustedTimeChecker trustedTimeChecker,
      DeviceState deviceState,
      NetworkTimeNudger networkTimeNudger) {
    this.wallClock = wallClock;
    this.trustedTimeChecker = trustedTimeChecker;
    this.deviceState = deviceState;
    this.networkTimeNudger = networkTimeNudger;
  }

  /**
   * Creates the production repository. The caller supplies the callback that uses the existing
   * Android automatic-time retry.
   */
  public ClockRepository(Context context, NetworkTimeNudger networkTimeNudger) {
    this(
        new AndroidWallClock(),
        new HttpsTrustedTimeChecker(),
        new AndroidDeviceState(context),
        networkTimeNudger);
  }

  public ClockStatus refresh(boolean startup) {
    long checkedAt = wallClock.currentTimeMillis();
    long elapsedRealtime = wallClock.elapsedRealtimeMillis();
    TrustedTime trustedTime = trustedTimeChecker.check();
    String category = category(checkedAt, trustedTime);
    boolean warning = !"healthy".equals(category);
    String recoveryReason = recoveryReason(startup || warning, elapsedRealtime);

    return new ClockStatus(
        warning,
        category,
        checkedAt,
        trustedTime,
        recoveryReason,
        deviceState.isAutomaticTimeEnabled(),
        deviceState.isAutomaticTimeZoneEnabled(),
        deviceState.hasSecureSettingsPermission(),
        deviceState.isWifiConnected(),
        deviceState.currentTimeZoneId());
  }

  private String category(long checkedAt, TrustedTime trustedTime) {
    if (checkedAt < MIN_PLAUSIBLE_TIME_MILLIS || checkedAt > MAX_PLAUSIBLE_TIME_MILLIS) {
      return "implausible_date";
    }
    if (!trustedTime.isAvailable()) return "healthy";

    long difference = Math.abs(checkedAt - trustedTime.epochMillis());
    if (difference > MAX_TRUSTED_TIME_DIFFERENCE_MILLIS + DATE_HEADER_RESOLUTION_MILLIS) {
      return "clock_mismatch";
    }

    String trustedZone = trustedTime.timeZoneId();
    String deviceZone = deviceState.currentTimeZoneId();
    if (trustedZone != null && !trustedZone.isEmpty() && deviceZone != null
        && !trustedZone.equals(deviceZone)) {
      return "timezone_mismatch";
    }
    return "healthy";
  }

  private String recoveryReason(boolean recoveryNeeded, long elapsedRealtime) {
    if (!recoveryNeeded) return "not_needed";
    if (!deviceState.isWifiConnected()) return "offline";
    if (!deviceState.hasSecureSettingsPermission()) return "permission_missing";
    if (!deviceState.isAutomaticTimeEnabled()) return "automatic_time_disabled";
    if (elapsedRealtime - lastNetworkTimeRetryMillis < NETWORK_TIME_RETRY_MILLIS) {
      return "rate_limited";
    }

    lastNetworkTimeRetryMillis = elapsedRealtime;
    return networkTimeNudger.requestAutomaticTime() ? "requested" : "request_failed";
  }

  public interface WallClock {
    long currentTimeMillis();

    long elapsedRealtimeMillis();
  }

  public interface TrustedTimeChecker {
    TrustedTime check();
  }

  public interface DeviceState {
    boolean isWifiConnected();

    boolean isAutomaticTimeEnabled();

    boolean isAutomaticTimeZoneEnabled();

    boolean hasSecureSettingsPermission();

    String currentTimeZoneId();
  }

  public interface NetworkTimeNudger {
    boolean requestAutomaticTime();
  }

  public static final class TrustedTime {
    private final boolean available;
    private final long epochMillis;
    private final String timeZoneId;
    private final String diagnostic;

    private TrustedTime(boolean available, long epochMillis, String timeZoneId, String diagnostic) {
      this.available = available;
      this.epochMillis = epochMillis;
      this.timeZoneId = timeZoneId;
      this.diagnostic = diagnostic;
    }

    public static TrustedTime available(long epochMillis) {
      return new TrustedTime(true, epochMillis, null, null);
    }

    public static TrustedTime available(long epochMillis, String timeZoneId) {
      return new TrustedTime(true, epochMillis, timeZoneId, null);
    }

    public static TrustedTime unavailable(String diagnostic) {
      return new TrustedTime(false, 0L, null, diagnostic);
    }

    public boolean isAvailable() {
      return available;
    }

    public long epochMillis() {
      return epochMillis;
    }

    public String timeZoneId() {
      return timeZoneId;
    }

    public String diagnostic() {
      return diagnostic;
    }
  }

  public static final class ClockStatus {
    private final boolean warning;
    private final String category;
    private final long lastChecked;
    private final TrustedTime trustedTime;
    private final String recoveryReason;
    private final boolean automaticTimeEnabled;
    private final boolean automaticTimeZoneEnabled;
    private final boolean secureSettingsGranted;
    private final boolean wifiConnected;
    private final String timeZoneId;

    private ClockStatus(
        boolean warning,
        String category,
        long lastChecked,
        TrustedTime trustedTime,
        String recoveryReason,
        boolean automaticTimeEnabled,
        boolean automaticTimeZoneEnabled,
        boolean secureSettingsGranted,
        boolean wifiConnected,
        String timeZoneId) {
      this.warning = warning;
      this.category = category;
      this.lastChecked = lastChecked;
      this.trustedTime = trustedTime;
      this.recoveryReason = recoveryReason;
      this.automaticTimeEnabled = automaticTimeEnabled;
      this.automaticTimeZoneEnabled = automaticTimeZoneEnabled;
      this.secureSettingsGranted = secureSettingsGranted;
      this.wifiConnected = wifiConnected;
      this.timeZoneId = timeZoneId;
    }

    public boolean hasWarning() {
      return warning;
    }

    public String category() {
      return category;
    }

    public long lastChecked() {
      return lastChecked;
    }

    public String recoveryReason() {
      return recoveryReason;
    }

    public String toJson() {
      return new StringBuilder(384)
          .append('{')
          .append("\"warning\":").append(warning).append(',')
          .append("\"category\":").append(quote(category)).append(',')
          .append("\"lastChecked\":").append(lastChecked).append(',')
          .append("\"verification\":")
          .append(quote(trustedTime.isAvailable() ? "available" : "unavailable")).append(',')
          .append("\"verificationDetail\":").append(quote(trustedTime.diagnostic())).append(',')
          .append("\"recoveryReason\":").append(quote(recoveryReason)).append(',')
          .append("\"automaticTimeEnabled\":").append(automaticTimeEnabled).append(',')
          .append("\"automaticTimeZoneEnabled\":").append(automaticTimeZoneEnabled).append(',')
          .append("\"secureSettingsGranted\":").append(secureSettingsGranted).append(',')
          .append("\"wifiConnected\":").append(wifiConnected).append(',')
          .append("\"timeZoneId\":").append(quote(timeZoneId))
          .append('}')
          .toString();
    }

    private static String quote(String value) {
      if (value == null) return "null";
      StringBuilder output = new StringBuilder(value.length() + 2).append('"');
      for (int index = 0; index < value.length(); index++) {
        char character = value.charAt(index);
        switch (character) {
          case '"':
            output.append("\\\"");
            break;
          case '\\':
            output.append("\\\\");
            break;
          case '\b':
            output.append("\\b");
            break;
          case '\f':
            output.append("\\f");
            break;
          case '\n':
            output.append("\\n");
            break;
          case '\r':
            output.append("\\r");
            break;
          case '\t':
            output.append("\\t");
            break;
          default:
            if (character < 0x20) {
              output.append("\\u");
              String hex = Integer.toHexString(character).toUpperCase(Locale.US);
              for (int padding = hex.length(); padding < 4; padding++) output.append('0');
              output.append(hex);
            } else {
              output.append(character);
            }
        }
      }
      return output.append('"').toString();
    }
  }

  public static final class AndroidWallClock implements WallClock {
    @Override
    public long currentTimeMillis() {
      return System.currentTimeMillis();
    }

    @Override
    public long elapsedRealtimeMillis() {
      return SystemClock.elapsedRealtime();
    }
  }

  public static final class AndroidDeviceState implements DeviceState {
    private final Context context;

    public AndroidDeviceState(Context context) {
      this.context = context.getApplicationContext();
    }

    @Override
    public boolean isWifiConnected() {
      ConnectivityManager manager =
          (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
      @SuppressWarnings("deprecation")
      NetworkInfo network = manager == null
          ? null
          : manager.getNetworkInfo(ConnectivityManager.TYPE_WIFI);
      return network != null && network.isConnected();
    }

    @Override
    public boolean isAutomaticTimeEnabled() {
      return readGlobalSetting(Settings.Global.AUTO_TIME, true);
    }

    @Override
    public boolean isAutomaticTimeZoneEnabled() {
      return readGlobalSetting(Settings.Global.AUTO_TIME_ZONE, true);
    }

    @Override
    public boolean hasSecureSettingsPermission() {
      return context.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS")
          == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public String currentTimeZoneId() {
      return TimeZone.getDefault().getID();
    }

    private boolean readGlobalSetting(String name, boolean fallback) {
      try {
        return Settings.Global.getInt(context.getContentResolver(), name) == 1;
      } catch (Settings.SettingNotFoundException exception) {
        return fallback;
      }
    }
  }

  /**
   * Reads a trusted HTTPS server's Date header and, when supplied, its IANA timezone. Default TLS
   * certificate validation is kept enabled. Override the endpoint only for a trusted compatible
   * service or a controlled integration fixture.
   */
  public static final class HttpsTrustedTimeChecker implements TrustedTimeChecker {
    public static final String DEFAULT_ENDPOINT = "https://api.open-meteo.com/v1/forecast?latitude=0&longitude=0&current=temperature_2m&forecast_hours=1&timezone=GMT";
    private static final int CONNECT_TIMEOUT_MILLIS = 5000;
    private static final int READ_TIMEOUT_MILLIS = 5000;
    private static final int MAX_RESPONSE_BYTES = 16384;

    private final String endpoint;

    public HttpsTrustedTimeChecker() {
      this(DEFAULT_ENDPOINT);
    }

    public HttpsTrustedTimeChecker(String endpoint) {
      this.endpoint = endpoint;
    }

    @Override
    public TrustedTime check() {
      long startedAt = System.currentTimeMillis();
      HttpURLConnection connection = null;
      try {
        connection = (HttpURLConnection) new URL(endpoint).openConnection();
        connection.setRequestMethod("GET");
        connection.setConnectTimeout(CONNECT_TIMEOUT_MILLIS);
        connection.setReadTimeout(READ_TIMEOUT_MILLIS);
        connection.setUseCaches(false);
        connection.setRequestProperty("Accept", "application/json");
        int responseCode = connection.getResponseCode();
        if (responseCode != HttpURLConnection.HTTP_OK) {
          return TrustedTime.unavailable("https_status_" + responseCode);
        }
        long serverTime = connection.getHeaderFieldDate("Date", 0L);
        if (serverTime <= 0L) return TrustedTime.unavailable("missing_date_header");
        String timeZoneId = readTimeZone(connection.getInputStream());
        return TrustedTime.available(serverTime + Math.max(0, (System.currentTimeMillis() - startedAt) / 2));
      } catch (Exception exception) {
        return TrustedTime.unavailable(exception.getClass().getSimpleName());
      } finally {
        if (connection != null) connection.disconnect();
      }
    }

    private String readTimeZone(InputStream stream) throws Exception {
      ByteArrayOutputStream output = new ByteArrayOutputStream();
      byte[] buffer = new byte[1024];
      int count;
      while ((count = stream.read(buffer)) != -1 && output.size() < MAX_RESPONSE_BYTES) {
        output.write(buffer, 0, count);
      }
      String body = new String(output.toByteArray(), StandardCharsets.UTF_8);
      return new JSONObject(body).optString("timezone", null);
    }
  }
}
