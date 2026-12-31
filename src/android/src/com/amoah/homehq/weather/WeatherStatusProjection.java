package com.amoah.homehq.weather;

public final class WeatherStatusProjection {
  private WeatherStatusProjection() { }

  public static String diagnostics(String currentError, String persistedFailureDetail) {
    if (currentError == null) return null;
    return persistedFailureDetail == null ? currentError : persistedFailureDetail;
  }
}
