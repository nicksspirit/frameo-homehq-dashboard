package com.amoah.homehq.weather;

public final class WeatherStatusProjection {
  private WeatherStatusProjection() { }

  public static Failure failure(String currentError, String persistedCategory,
      String persistedDetail) {
    if (currentError == null) return new Failure(null, null);
    return new Failure(persistedCategory, persistedDetail == null ? currentError : persistedDetail);
  }

  public static final class Failure {
    public final String category;
    public final String diagnostics;

    private Failure(String category, String diagnostics) {
      this.category = category;
      this.diagnostics = diagnostics;
    }
  }
}
