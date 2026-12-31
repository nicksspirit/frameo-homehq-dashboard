package com.amoah.homehq.clock;

public final class ClockDetailPolicy {
  private ClockDetailPolicy() { }

  public static String detail(ClockRepository.ClockStatus status) {
    if (!status.hasWarning()) return "HomeHQ uses the Frameo's Android time and time zone.";
    if ("timezone_mismatch".equals(status.category())) {
      return "The Android time zone differs from the network location time zone. Check time settings.";
    }
    if (!status.secureSettingsGranted()) {
      return "Android clock recovery needs the secure-settings permission. Check time settings.";
    }
    if (!status.automaticTimeEnabled()) {
      return "Android automatic time is off. Check time settings.";
    }
    return "Android time differs from trusted network time. Check time settings.";
  }
}
