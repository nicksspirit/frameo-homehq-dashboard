package com.amoah.homehq.app;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.SystemClock;
import android.provider.Settings;

import com.amoah.homehq.clock.ClockRepository;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.TimeZone;

final class AndroidClockAdapters {
  private AndroidClockAdapters() { }

  static ClockRepository create(Context context, ClockRepository.NetworkTimeNudger nudger) {
    return new ClockRepository(new WallClock(), new TrustedTimeChecker(),
        new DeviceState(context), nudger);
  }

  static JSONObject statusJson(ClockRepository.ClockStatus status) throws org.json.JSONException {
    return new JSONObject().put("warning", status.hasWarning()).put("category", status.category())
        .put("lastChecked", status.lastChecked())
        .put("verification", status.trustedTime().isAvailable() ? "available" : "unavailable")
        .put("verificationDetail", status.trustedTime().diagnostic())
        .put("recoveryReason", status.recoveryReason())
        .put("automaticTimeEnabled", status.automaticTimeEnabled())
        .put("automaticTimeZoneEnabled", status.automaticTimeZoneEnabled())
        .put("secureSettingsGranted", status.secureSettingsGranted())
        .put("wifiConnected", status.wifiConnected()).put("timeZoneId", status.timeZoneId());
  }

  private static final class WallClock implements ClockRepository.WallClock {
    @Override public long currentTimeMillis() {
      return System.currentTimeMillis();
    }

    @Override public long elapsedRealtimeMillis() {
      return SystemClock.elapsedRealtime();
    }
  }

  private static final class DeviceState implements ClockRepository.DeviceState {
    private final Context context;

    DeviceState(Context context) {
      this.context = Objects.requireNonNull(context, "context").getApplicationContext();
    }

    @Override public boolean isWifiConnected() {
      ConnectivityManager manager =
          (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
      @SuppressWarnings("deprecation")
      NetworkInfo network = manager == null ? null : manager.getNetworkInfo(ConnectivityManager.TYPE_WIFI);
      return network != null && network.isConnected();
    }

    @Override public boolean isAutomaticTimeEnabled() {
      return readGlobalSetting(Settings.Global.AUTO_TIME, true);
    }

    @Override public boolean isAutomaticTimeZoneEnabled() {
      return readGlobalSetting(Settings.Global.AUTO_TIME_ZONE, true);
    }

    @Override public boolean hasSecureSettingsPermission() {
      return context.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS")
          == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    @Override public String currentTimeZoneId() {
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

  private static final class TrustedTimeChecker implements ClockRepository.TrustedTimeChecker {
    private static final String ENDPOINT = "https://api.open-meteo.com/v1/forecast?latitude=0&longitude=0&current=temperature_2m&forecast_hours=1&timezone=GMT";
    private static final int MAX_RESPONSE_BYTES = 16384;

    @Override public ClockRepository.TrustedTime check() {
      long startedAt = System.currentTimeMillis();
      HttpURLConnection connection = null;
      try {
        connection = (HttpURLConnection) new URL(ENDPOINT).openConnection();
        connection.setRequestMethod("GET");
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(5000);
        connection.setUseCaches(false);
        connection.setRequestProperty("Accept", "application/json");
        int status = connection.getResponseCode();
        if (status != HttpURLConnection.HTTP_OK) {
          return ClockRepository.TrustedTime.unavailable("https_status_" + status);
        }
        long serverTime = connection.getHeaderFieldDate("Date", 0L);
        if (serverTime <= 0L) return ClockRepository.TrustedTime.unavailable("missing_date_header");
        readTimezone(connection.getInputStream());
        long elapsed = Math.max(0L, (System.currentTimeMillis() - startedAt) / 2L);
        return ClockRepository.TrustedTime.available(serverTime + elapsed);
      } catch (Exception failure) {
        return ClockRepository.TrustedTime.unavailable(failure.getClass().getSimpleName());
      } finally {
        if (connection != null) connection.disconnect();
      }
    }

    private static void readTimezone(InputStream stream) throws Exception {
      ByteArrayOutputStream output = new ByteArrayOutputStream();
      byte[] buffer = new byte[1024];
      int count;
      while ((count = stream.read(buffer)) != -1) {
        if (output.size() + count > MAX_RESPONSE_BYTES) throw new java.io.IOException("Response too large");
        output.write(buffer, 0, count);
      }
      new JSONObject(new String(output.toByteArray(), StandardCharsets.UTF_8)).optString("timezone", null);
    }
  }
}
