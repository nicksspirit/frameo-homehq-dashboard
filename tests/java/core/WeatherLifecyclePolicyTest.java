package com.amoah.homehq.weather;

import java.util.concurrent.atomic.AtomicBoolean;

public final class WeatherLifecyclePolicyTest {
  public static void main(String[] arguments) {
    lookupOwnsWritesOnlyWhileActiveAndCurrent();
    manualSelectionCannotPersistAfterShutdown();
    refreshClearsPersistedWeatherFailureFields();
    operationOutcomesAreTypedAndCompleteOnce();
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

  private static void manualSelectionCannotPersistAfterShutdown() {
    equal(true, WeatherLocationPolicy.ownsUpdate(true, false, true, 12, 12),
        "manual selection owns write before shutdown");
    equal(false, WeatherLocationPolicy.ownsUpdate(false, true, false, 12, 13),
        "shutdown cancels manual selection before persistence");
  }

  private static void refreshClearsPersistedWeatherFailureFields() {
    WeatherStatusProjection.Failure failed = WeatherStatusProjection.failure(
        "Weather service unavailable.", "weather_unavailable", "connection timed out");
    equal("weather_unavailable", failed.category, "current failure category");
    equal("connection timed out", failed.diagnostics, "current failure diagnostics");

    WeatherStatusProjection.Failure refreshed = WeatherStatusProjection.failure(
        null, "weather_unavailable", "connection timed out");
    equal(null, refreshed.category, "successful refresh clears stale failure category");
    equal(null, refreshed.diagnostics, "successful refresh clears stale diagnostics");
  }

  private static void operationOutcomesAreTypedAndCompleteOnce() {
    WeatherOperation success = WeatherOperation.success();
    WeatherOperation timeout = WeatherOperation.failed(
        WeatherOperation.Failure.TIMEOUT, "Weather action timed out. Try again.");
    equal(true, success.succeeded(), "success outcome");
    equal(false, timeout.succeeded(), "timeout outcome is not success");
    equal(WeatherOperation.Failure.TIMEOUT, timeout.failure, "timeout classification");
    equal("Weather action timed out. Try again.", timeout.message, "timeout message");

    AtomicBoolean answered = new AtomicBoolean();
    equal(true, WeatherOperationPolicy.finish(answered), "first completion wins");
    equal(false, WeatherOperationPolicy.finish(answered), "later completion is ignored");
  }

  private static void equal(Object expected, Object actual, String label) {
    if (expected == null ? actual != null : !expected.equals(actual)) {
      throw new AssertionError(label + " expected " + expected + " but got " + actual);
    }
  }
}
