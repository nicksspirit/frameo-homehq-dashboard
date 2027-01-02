package com.amoah.homehq.weather;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.concurrent.atomic.AtomicBoolean;

public final class WeatherLifecyclePolicyTest {
  public static void main(String[] arguments) {
    lookupOwnsWritesOnlyWhileActiveAndCurrent();
    manualSelectionCannotPersistAfterShutdown();
    refreshClearsPersistedWeatherFailureFields();
    operationOutcomesAreTypedAndCompleteOnce();
    temperatureUnitSaveOwnsLifecycle();
    operationTicketCancelsAfterShutdown();
    cancellationIsATypedFailure();
    locationOutcomesClassifyTimeoutAndInternet();
    providerResponsesDoNotTriggerConnectionRetries();
    startupRecoversAfterConnectionReturns();
    clockRollbackDoesNotDelayRecovery();
    networkReturnRetriesOnlyFailedConnections();
  }

  private static void networkReturnRetriesOnlyFailedConnections() {
    WeatherPolicy.RetrySchedule retries = new WeatherPolicy.RetrySchedule();
    long now = 100_000;
    long interval = 1_800_000;
    equal(false, retries.onNetworkAvailable(false, false), "healthy weather needs no retry");
    equal(true, retries.onNetworkAvailable(false, true), "failed connection retries on return");
    retries.beginRequest();
    equal(false, retries.onNetworkAvailable(true, false), "in-flight request is not duplicated");
    equal(now, retries.afterFailure(true, now, interval), "in-flight failure retries after network returns");
    retries.beginRequest();
    equal(now + 60_000, retries.afterFailure(true, now, interval), "repeated failure uses bounded delay");
    retries.beginRequest();
    retries.onNetworkAvailable(true, false);
    equal(now + interval, retries.afterFailure(false, now, interval), "provider failure does not retry on network return");
    retries.beginRequest();
    retries.onNetworkAvailable(true, false);
    retries.afterSuccess();
    equal(now + 15_000, retries.afterFailure(true, now, interval), "success clears pending network retry");
  }

  private static void clockRollbackDoesNotDelayRecovery() {
    WeatherPolicy.RetrySchedule retries = new WeatherPolicy.RetrySchedule();
    long elapsedAtFailure = 100_000;
    long wallAtFailure = 1_800_000_000_000L;
    long deadline = retries.afterFailure(true, elapsedAtFailure, 1_800_000);
    long wallAtRetry = wallAtFailure - 3_600_000;
    long elapsedAtRetry = elapsedAtFailure + 15_000;
    equal(true, wallAtRetry < wallAtFailure, "the wall clock moved backward");
    equal(WeatherPolicy.Action.FETCH, refreshPlan(true, false, deadline, elapsedAtRetry).action(),
        "elapsed time makes the retry due after a wall clock rollback");
  }

  private static void startupRecoversAfterConnectionReturns() {
    WeatherPolicy.RetrySchedule retries = new WeatherPolicy.RetrySchedule();
    long normalInterval = 1_800_000;
    long now = 1_000_000;
    long deadline = retries.afterFailure(true, now, normalInterval);
    equal(now + 15_000, deadline, "startup connection failure schedules the first retry");
    equal(WeatherPolicy.Reason.NOT_DUE, refreshPlan(true, false, deadline, deadline - 1).reason(),
        "retry waits until its deadline");
    equal(WeatherPolicy.Action.FETCH, refreshPlan(true, false, deadline, deadline).action(),
        "retry runs when due");
    now = deadline;
    deadline = retries.afterFailure(true, now, normalInterval);
    equal(now + 60_000, deadline, "second connection failure delays the retry");
    now = deadline;
    deadline = retries.afterFailure(true, now, normalInterval);
    equal(now + 180_000, deadline, "third connection failure delays the retry");
    equal(WeatherPolicy.Reason.INACTIVE, refreshPlan(false, false, deadline, deadline).reason(),
        "paused dashboard does not retry");
    equal(WeatherPolicy.Reason.LOADING, refreshPlan(true, true, deadline, deadline).reason(),
        "loading dashboard does not retry");
    now = deadline;
    deadline = retries.afterFailure(true, now, normalInterval);
    equal(now + normalInterval, deadline, "persistent failures use the normal interval");
    retries.afterSuccess();
    equal(now + 15_000, retries.afterFailure(true, now, normalInterval),
        "successful recovery resets the retry sequence");
    equal(now + normalInterval, retries.afterFailure(false, now, normalInterval),
        "provider failure uses the normal interval");
    equal(now + 15_000, retries.afterFailure(true, now, normalInterval),
        "provider failure resets the connection retry sequence");
  }

  private static WeatherPolicy.RefreshPlan refreshPlan(boolean active, boolean loading,
      long deadline, long now) {
    return WeatherPolicy.planRefresh(new WeatherPolicy.RefreshInput(active, loading, false,
        deadline, now, false, false));
  }

  private static void providerResponsesDoNotTriggerConnectionRetries() {
    try {
      WeatherPolicy.requireSuccessfulResponse(200);
    } catch (WeatherPolicy.ProviderResponseException failure) {
      throw new AssertionError("A successful response must be accepted", failure);
    }
    for (int status : new int[]{404, 429, 500, 503}) {
      try {
        WeatherPolicy.requireSuccessfulResponse(status);
        throw new AssertionError("An unsuccessful response must be rejected");
      } catch (WeatherPolicy.ProviderResponseException failure) {
        equal(false, WeatherPolicy.isConnectionFailure(failure), "provider response is not a connection failure");
        equal("Provider HTTP " + status, failure.getMessage(), "provider status is retained");
      }
    }
    equal(true, WeatherPolicy.isConnectionFailure(new UnknownHostException()), "DNS failure can retry");
    equal(true, WeatherPolicy.isConnectionFailure(new SocketTimeoutException()), "timeout can retry");
    equal(true, WeatherPolicy.isConnectionFailure(new IOException()), "transport failure can retry");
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
    equal("weather_unavailable", failed.category(), "current failure category");
    equal("connection timed out", failed.diagnostics(), "current failure diagnostics");

    WeatherStatusProjection.Failure refreshed = WeatherStatusProjection.failure(
        null, "weather_unavailable", "connection timed out");
    equal(null, refreshed.category(), "successful refresh clears stale failure category");
    equal(null, refreshed.diagnostics(), "successful refresh clears stale diagnostics");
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

  private static void temperatureUnitSaveOwnsLifecycle() {
    equal("celsius", WeatherUnitPolicy.normalize("celsius"), "Celsius is valid");
    equal("fahrenheit", WeatherUnitPolicy.normalize("fahrenheit"), "Fahrenheit is valid");
    equal(null, WeatherUnitPolicy.normalize("kelvin"), "other units are invalid");
    equal(true, WeatherUnitPolicy.ownsSave(true, false), "active save is owned");
    equal(false, WeatherUnitPolicy.ownsSave(true, true), "shutdown cancels save ownership");
    equal(false, WeatherUnitPolicy.ownsSave(false, false), "inactive save is not owned");
  }

  private static void operationTicketCancelsAfterShutdown() {
    WeatherOperationTicket ticket = new WeatherOperationTicket();
    equal(true, ticket.isActive(), "new ticket is active");
    ticket.cancel();
    equal(false, ticket.isActive(), "shutdown cancels ticket");
    equal(false, ticket.begin(), "cancelled ticket cannot begin");
  }

  private static void cancellationIsATypedFailure() {
    WeatherOperation cancelled = WeatherOperation.failed(
        WeatherOperation.Failure.CANCELLED, "Weather action cancelled.");
    equal(false, cancelled.succeeded(), "cancellation is not success");
    equal(WeatherOperation.Failure.CANCELLED, cancelled.failure,
        "cancellation has a typed failure");
  }

  private static void locationOutcomesClassifyTimeoutAndInternet() {
    LocationOutcome timeout = LocationOutcome.fromIOException(new SocketTimeoutException("late"));
    LocationOutcome internet = LocationOutcome.fromIOException(new IOException("offline"));
    equal(LocationOutcome.Failure.TIMEOUT, timeout.failure, "socket timeout is typed");
    equal("location_not_found", timeout.category(), "timeout category");
    equal(LocationOutcome.Failure.INTERNET, internet.failure, "internet failure is typed");
    equal("no_internet", internet.category(), "internet category");
    equal(true, LocationOutcome.success().succeeded(), "location success");
  }

  private static void equal(Object expected, Object actual, String label) {
    if (expected == null ? actual != null : !expected.equals(actual)) {
      throw new AssertionError(label + " expected " + expected + " but got " + actual);
    }
  }
}
