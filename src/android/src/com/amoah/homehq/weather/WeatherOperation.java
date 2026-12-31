package com.amoah.homehq.weather;

public final class WeatherOperation {
  public enum Failure {
    NONE,
    MISSING_PLACE,
    INVALID_UNIT,
    BUSY,
    PERMISSION,
    NOT_FOUND,
    TIMEOUT,
    INTERRUPTED,
    CANCELLED,
    STORAGE,
    UNAVAILABLE
  }

  public final Failure failure;
  public final String message;

  private WeatherOperation(Failure failure, String message) {
    this.failure = failure;
    this.message = message;
  }

  public static WeatherOperation success() {
    return new WeatherOperation(Failure.NONE, null);
  }

  public static WeatherOperation failed(Failure failure, String message) {
    return new WeatherOperation(failure, message);
  }

  public boolean succeeded() {
    return failure == Failure.NONE;
  }
}
