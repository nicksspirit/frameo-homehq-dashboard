package com.amoah.homehq.weather;

public final class WeatherPolicy {
  public enum Action { FETCH, SKIP }
  public enum Reason { READY, INACTIVE, LOADING, NOT_DUE, IN_PROGRESS }

  public static final class RefreshPlan {
    public final Action action;
    public final Reason reason;

    private RefreshPlan(Action action, Reason reason) {
      this.action = action;
      this.reason = reason;
    }
  }

  private WeatherPolicy() { }

  public static RefreshPlan planRefresh(boolean active, boolean loading, boolean manual,
      long nextRefreshAt, long now, boolean requesting, boolean updatingLocation) {
    if (!active) return skip(Reason.INACTIVE);
    if (loading) return skip(Reason.LOADING);
    if (!manual && now < nextRefreshAt) return skip(Reason.NOT_DUE);
    if (requesting || updatingLocation) return skip(Reason.IN_PROGRESS);
    return new RefreshPlan(Action.FETCH, Reason.READY);
  }

  private static RefreshPlan skip(Reason reason) {
    return new RefreshPlan(Action.SKIP, reason);
  }
}
