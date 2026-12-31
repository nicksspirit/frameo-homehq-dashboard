package com.amoah.homehq.calendar;

public final class CalendarOccurrence {
  public enum Kind { ALL_DAY, TIMED }

  public final String id;
  public final Kind kind;
  public final String startDate;
  public final String endDate;
  public final long startMillis;
  public final long endMillis;
  public final String title;
  public final String color;
  public final String location;
  public final String notes;

  private CalendarOccurrence(String id, Kind kind, String startDate, String endDate,
      long startMillis, long endMillis, String title, String color, String location, String notes) {
    this.id = id;
    this.kind = kind;
    this.startDate = startDate;
    this.endDate = endDate;
    this.startMillis = startMillis;
    this.endMillis = endMillis;
    this.title = title;
    this.color = color;
    this.location = location;
    this.notes = notes;
  }

  static CalendarOccurrence allDay(String id, String startDate, String endDate,
      String title, String color, String location, String notes) {
    return new CalendarOccurrence(id, Kind.ALL_DAY, startDate, endDate, 0, 0,
        title, color, location, notes);
  }

  static CalendarOccurrence timed(String id, long start, long end,
      String title, String color, String location, String notes) {
    return new CalendarOccurrence(id, Kind.TIMED, null, null, start, end,
        title, color, location, notes);
  }
}
