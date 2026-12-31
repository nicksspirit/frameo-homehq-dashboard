package com.amoah.homehq.weather;

public final class WeatherLifecyclePolicyTest {
  public static void main(String[] arguments) {
    lookupOwnsWritesOnlyWhileActiveAndCurrent();
    clearedCurrentErrorHidesPersistedFailureDetails();
  }

  private static void lookupOwnsWritesOnlyWhileActiveAndCurrent() {
    equal(true, WeatherLocationPolicy.ownsUpdate(true, false, true, 7, 7),
        "active lookup owns write");
    equal(false, WeatherLocationPolicy.ownsUpdate(false, false, false, 7, 8),
        "pause cancels lookup ownership");
    equal(false, WeatherLocationPolicy.ownsUpdate(true, false, false, 7, 8),
        "resume does not restore old lookup ownership");
    equal(false, WeatherLocationPolicy.ownsUpdate(false, true, false, 7, 8),
        "shutdown cancels lookup ownership");
    equal(false, WeatherLocationPolicy.ownsUpdate(true, false, true, 7, 8),
        "newer lookup supersedes old lookup");
  }

  private static void clearedCurrentErrorHidesPersistedFailureDetails() {
    equal("connection timed out",
        WeatherStatusProjection.diagnostics("Weather service unavailable.", "connection timed out"),
        "current failure keeps technical detail");
    equal(null, WeatherStatusProjection.diagnostics(null, "connection timed out"),
        "successful refresh clears stale technical detail");
  }

  private static void equal(Object expected, Object actual, String label) {
    if (expected == null ? actual != null : !expected.equals(actual)) {
      throw new AssertionError(label + " expected " + expected + " but got " + actual);
    }
  }
}
