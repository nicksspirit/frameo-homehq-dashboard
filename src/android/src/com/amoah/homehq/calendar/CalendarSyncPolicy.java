package com.amoah.homehq.calendar;

public final class CalendarSyncPolicy {
  public enum Action { START, WAIT }
  public enum Reason { READY, INACTIVE, LOADING, BUSY, SOURCE_RETRY, NOT_DUE }

  public static final class Plan {
    public final Action action;
    public final Reason reason;
    public final long waitMillis;

    private Plan(Action action, Reason reason, long waitMillis) {
      this.action = action;
      this.reason = reason;
      this.waitMillis = waitMillis;
    }
  }

  private CalendarSyncPolicy() {}

  public static Plan plan(boolean closed, boolean active, boolean configured, boolean loading,
      boolean checking, boolean replacing, boolean manual, boolean reconnected,
      long now, long dueAt, long sourceRetryAt) {
    if (closed || !active) return wait(Reason.INACTIVE, 0);
    if (!configured) return wait(Reason.NOT_DUE, 0);
    if (loading || checking || replacing) return wait(Reason.BUSY, 0);
    if (now < sourceRetryAt) return wait(Reason.SOURCE_RETRY, sourceRetryAt - now);
    if (!manual && !reconnected && now < dueAt) return wait(Reason.NOT_DUE, dueAt - now);
    return new Plan(Action.START, Reason.READY, 0);
  }

  private static Plan wait(Reason reason, long waitMillis) {
    return new Plan(Action.WAIT, reason, waitMillis);
  }
}
