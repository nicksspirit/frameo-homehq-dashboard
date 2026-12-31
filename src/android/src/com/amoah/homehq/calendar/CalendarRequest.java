package com.amoah.homehq.calendar;

public final class CalendarRequest {
  public enum Kind { STATE_ONLY, EVENTS }

  public final Kind kind;
  public final String revision;
  public final CalendarRangePolicy.Range range;

  private CalendarRequest(Kind kind, String revision, CalendarRangePolicy.Range range) {
    this.kind = kind;
    this.revision = revision;
    this.range = range;
  }

  public static CalendarRequest stateOnly(String revision) {
    return new CalendarRequest(Kind.STATE_ONLY, revision, null);
  }

  public static CalendarRequest events(String revision, CalendarRangePolicy.Range range) {
    if (range == null) throw new IllegalArgumentException("Event request needs a range");
    return new CalendarRequest(Kind.EVENTS, revision, range);
  }
}
