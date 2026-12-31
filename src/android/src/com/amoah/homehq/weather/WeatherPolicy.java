package com.amoah.homehq.weather;

public final class WeatherPolicy {
  public enum Action { FETCH, SKIP }
  public enum Reason { READY, INACTIVE, LOADING, NOT_DUE, IN_PROGRESS }

  public record RefreshInput(boolean active, boolean loading, boolean manual,
      long nextRefreshAt, long now, boolean requesting, boolean updatingLocation) { }

  public record RefreshPlan(Action action, Reason reason) { }

  private WeatherPolicy() { }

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
