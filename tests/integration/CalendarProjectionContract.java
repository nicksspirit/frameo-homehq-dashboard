package com.amoah.homehq.calendar;

import java.util.Calendar;
import java.util.List;
import java.util.TimeZone;

public final class CalendarProjectionContract {
  public static void main(String[] args) throws Exception {
    TimeZone zone = TimeZone.getTimeZone("America/New_York");
    Calendar from = Calendar.getInstance(zone);
    from.clear();
    from.set(2025, Calendar.MARCH, 8);
    Calendar until = (Calendar) from.clone();
    until.add(Calendar.DATE, 4);
    String source = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\n"
        + "BEGIN:VEVENT\r\nUID:all-day\r\nDTSTART;VALUE=DATE:20250308\r\n"
        + "DTEND;VALUE=DATE:20250310\r\nSUMMARY:Weekend\r\nEND:VEVENT\r\n"
        + "BEGIN:VEVENT\r\nUID:timed\r\nDTSTART;TZID=America/New_York:20250308T090000\r\n"
        + "DURATION:PT1H\r\nRRULE:FREQ=DAILY;COUNT=3\r\nSUMMARY:Morning\r\nEND:VEVENT\r\n"
        + "END:VCALENDAR\r\n";
    List<CalendarOccurrence> occurrences = new CalendarEvents(source, zone)
        .project(from.getTimeInMillis(), until.getTimeInMillis());

    CalendarOccurrence allDay = find(occurrences, "Weekend");
    check(allDay.kind == CalendarOccurrence.Kind.ALL_DAY, "all-day kind is preserved");
    check("2025-03-08".equals(allDay.startDate), "all-day start label is preserved");
    check("2025-03-10".equals(allDay.endDate), "all-day exclusive end is preserved");

    CalendarOccurrence first = find(occurrences, "Morning", 0);
    CalendarOccurrence second = find(occurrences, "Morning", 1);
    CalendarOccurrence third = find(occurrences, "Morning", 2);
    check(second.startMillis - first.startMillis == 23L * 60 * 60 * 1000,
        "daily recurrence follows spring DST transition");
    check(third.startMillis - second.startMillis == 24L * 60 * 60 * 1000,
        "daily recurrence returns to a 24-hour interval");
  }

  private static CalendarOccurrence find(List<CalendarOccurrence> values, String title) {
    for (CalendarOccurrence value : values) if (title.equals(value.title)) return value;
    throw new AssertionError("Missing occurrence " + title);
  }

  private static CalendarOccurrence find(List<CalendarOccurrence> values, String title, int index) {
    int found = 0;
    for (CalendarOccurrence value : values) {
      if (title.equals(value.title) && found++ == index) return value;
    }
    throw new AssertionError("Missing occurrence " + title + " index " + index);
  }

  private static void check(boolean condition, String message) {
    if (!condition) throw new AssertionError(message);
  }
}
