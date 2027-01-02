package com.amoah.homehq.weather;

import java.io.IOException;

public final class WeatherPolicy {
  private static final long[] CONNECTION_RETRY_DELAYS_MS = {15_000, 60_000, 180_000};

  public enum Action { FETCH, SKIP }
  public enum Reason { READY, INACTIVE, LOADING, NOT_DUE, IN_PROGRESS }

  public record RefreshInput(boolean active, boolean loading, boolean manual,
      long nextRefreshAt, long now, boolean requesting, boolean updatingLocation) { }

  public record RefreshPlan(Action action, Reason reason) { }

  public static final class ProviderResponseException extends IOException {
    public ProviderResponseException(int status) {
      super("Provider HTTP " + status);
    }
  }

  public static final class RetrySchedule {
    private int connectionFailures;
    private boolean retryWhenFailed;

    public boolean onNetworkAvailable(boolean inProgress, boolean connectionFailed) {
      if (inProgress) {
        retryWhenFailed = true;
        return false;
      }
      return connectionFailed;
    }

    public void beginRequest() {
      retryWhenFailed = false;
    }

    public long afterFailure(boolean connectionFailure, long now, long normalInterval) {
      connectionFailures = connectionFailure ? Math.min(connectionFailures + 1, 4) : 0;
      boolean retryNow = connectionFailure && retryWhenFailed;
      retryWhenFailed = false;
      if (retryNow) return now;
      return now + connectionRetryDelay(connectionFailures, normalInterval);
    }

    public void afterSuccess() {
      connectionFailures = 0;
      retryWhenFailed = false;
    }
  }

  private WeatherPolicy() { }

  public static boolean isConnectionFailure(IOException failure) {
    return !(failure instanceof ProviderResponseException);
  }

  public static void requireSuccessfulResponse(int status) throws ProviderResponseException {
    if (status != 200) throw new ProviderResponseException(status);
  }

  public static long connectionRetryDelay(int failureCount, long normalInterval) {
    if (failureCount < 1 || failureCount > CONNECTION_RETRY_DELAYS_MS.length) return normalInterval;
    return CONNECTION_RETRY_DELAYS_MS[failureCount - 1];
  }

  public static RefreshPlan planRefresh(RefreshInput input) {
    if (!input.active()) return skip(Reason.INACTIVE);
    if (input.loading()) return skip(Reason.LOADING);
    if (!input.manual() && input.now() < input.nextRefreshAt()) return skip(Reason.NOT_DUE);
    if (input.requesting() || input.updatingLocation()) return skip(Reason.IN_PROGRESS);
    return new RefreshPlan(Action.FETCH, Reason.READY);
  }

  private static RefreshPlan skip(Reason reason) {
    return new RefreshPlan(Action.SKIP, reason);
  }
}
