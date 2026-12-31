package com.amoah.homehq.weather;

public final class WeatherStatusProjection {
  private WeatherStatusProjection() { }

  public static Failure failure(String currentError, String persistedCategory,
      String persistedDetail) {
    if (currentError == null) return new Failure(null, null);
    return new Failure(persistedCategory, persistedDetail == null ? currentError : persistedDetail);
  }

  public record Failure(String category, String diagnostics) { }
}
