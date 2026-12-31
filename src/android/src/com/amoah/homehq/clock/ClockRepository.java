package com.amoah.homehq.clock;

import java.util.Objects;

/**
 * Detects an untrustworthy Android clock and requests Android-managed network time recovery.
 *
 * Call {@link #refresh(boolean)} at startup with {@code true} and after a clock change or other
 * detected problem with {@code false}.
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
    this.wallClock = Objects.requireNonNull(wallClock, "wallClock");
    this.trustedTimeChecker = Objects.requireNonNull(trustedTimeChecker, "trustedTimeChecker");
    this.deviceState = Objects.requireNonNull(deviceState, "deviceState");
    this.networkTimeNudger = Objects.requireNonNull(networkTimeNudger, "networkTimeNudger");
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

    public TrustedTime trustedTime() {
      return trustedTime;
    }

    public boolean automaticTimeEnabled() {
      return automaticTimeEnabled;
    }

    public boolean automaticTimeZoneEnabled() {
      return automaticTimeZoneEnabled;
    }

    public boolean secureSettingsGranted() {
      return secureSettingsGranted;
    }

    public boolean wifiConnected() {
      return wifiConnected;
    }

    public String timeZoneId() {
      return timeZoneId;
    }
  }

}
