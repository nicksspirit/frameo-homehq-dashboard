package com.amoah.homehq.weather;

import java.io.IOException;
import java.net.SocketTimeoutException;

public final class LocationOutcome {
  public enum Failure { NONE, NOT_FOUND, INTERNET, TIMEOUT, CANCELLED }

  public final Failure failure;
  public final String message;
  private final String category;

  private LocationOutcome(Failure failure, String message) {
    this(failure, message, defaultCategory(failure));
  }

  private LocationOutcome(Failure failure, String message, String category) {
    this.failure = failure;
    this.message = message;
    this.category = category;
  }

  public static LocationOutcome success() {
    return new LocationOutcome(Failure.NONE, null);
  }

  public static LocationOutcome failed(Failure failure, String message) {
    return new LocationOutcome(failure, message);
  }

  public static LocationOutcome failed(Failure failure, String message, String category) {
    return new LocationOutcome(failure, message, category);
  }

  public static LocationOutcome fromIOException(IOException failure) {
    if (failure instanceof SocketTimeoutException) {
      return failed(Failure.TIMEOUT, "Location lookup took too long. Try again.");
    }
    return failed(Failure.INTERNET,
        "Internet location is unavailable. Check Wi-Fi or search for a place.");
  }

  public boolean succeeded() {
    return failure == Failure.NONE;
  }

  public String category() {
    return category;
  }

  private static String defaultCategory(Failure failure) {
    if (failure == Failure.INTERNET) return "no_internet";
    if (failure == Failure.NONE) return null;
    return "location_not_found";
  }
}
