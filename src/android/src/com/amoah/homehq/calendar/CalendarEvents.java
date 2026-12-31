package com.amoah.homehq.calendar;

import biweekly.ICalendar;
import biweekly.io.TimezoneAssignment;
import biweekly.io.TimezoneInfo;
import biweekly.io.text.ICalReader;
import biweekly.property.DateOrDateTimeProperty;
import biweekly.property.RawProperty;
import biweekly.property.RecurrenceDates;
import biweekly.property.ValuedProperty;
import biweekly.component.VEvent;
import biweekly.util.DateTimeComponents;
import biweekly.util.ICalDate;
import biweekly.util.Period;
import biweekly.util.com.google.ical.compat.javautil.DateIterator;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

final class CalendarEvents {
  private static final long DAY = 86_400_000L;
  private static final int MAX_OCCURRENCES = 6000;

  private final ICalendar calendar;
  private final Map<String, VEvent> series = new LinkedHashMap<>();
  private final Map<String, Map<Long, VEvent>> overrides = new HashMap<>();
  private final TimeZone frameZone;
  private final String calendarColor;

  CalendarEvents(String text, TimeZone frameZone) throws IOException {
    this.frameZone = (TimeZone) frameZone.clone();
    String boundary = text.trim().toUpperCase(Locale.ROOT);
    if (!boundary.startsWith("BEGIN:VCALENDAR") || !boundary.endsWith("END:VCALENDAR")) {
      throw new IOException("Incomplete calendar");
    }
    try (ICalReader reader = new ICalReader(text)) {
      calendar = reader.readNext();
      if (calendar == null || reader.readNext() != null) throw new IOException("Expected one calendar");
    }
    String color = color(value(calendar.getColor()));
    RawProperty appleColor = calendar.getExperimentalProperty("X-APPLE-CALENDAR-COLOR");
    if (color == null && appleColor != null) color = color(appleColor.getValue());
    calendarColor = color == null ? "#527364" : color;
    for (VEvent event : calendar.getEvents()) {
      String uid = value(event.getUid());
      if (uid == null || uid.isEmpty() || (value(event.getDateStart()) == null && !cancelled(event))) {
        throw new IOException("Invalid calendar event");
      }
      if (event.getRecurrenceId() == null) {
        VEvent previous = series.get(uid);
        if (previous == null || sequence(event) >= sequence(previous)) series.put(uid, event);
      } else {
        Map<Long, VEvent> instances = overrides.get(uid);
        if (instances == null) {
          instances = new LinkedHashMap<>();
          overrides.put(uid, instances);
        }
        long original = date(event.getRecurrenceId());
        VEvent previous = instances.get(original);
        if (previous == null || sequence(event) >= sequence(previous)) instances.put(original, event);
      }
    }
  }

  List<CalendarOccurrence> project(long from, long until) throws IOException {
    Map<String, CalendarOccurrence> events = new LinkedHashMap<>();
    for (Map.Entry<String, VEvent> entry : series.entrySet()) {
      String uid = entry.getKey();
      VEvent event = entry.getValue();
      if (cancelled(event)) continue;
      long first = date(event.getDateStart());
      boolean allDay = !value(event.getDateStart()).hasTime();
      long duration = duration(event, null, allDay);
      Map<Long, VEvent> exceptions = overrides.get(uid);
      if (event.getRecurrenceRule() == null && event.getRecurrenceDates().isEmpty()) {
        if (exceptions == null || !exceptions.containsKey(first)) {
          append(events, uid, first, event, null, first, duration, from, until);
        }
        continue;
      }
      TimeZone zone = allDay ? frameZone : zone(event.getDateStart());
      DateIterator iterator = event.getDateIterator(zone);
      iterator.advanceTo(new Date(from - (allDay ? duration + DAY : duration)));
      int occurrenceCount = 0;
      while (iterator.hasNext()) {
        long start = iterator.next().getTime();
        if (start >= until) break;
        if (++occurrenceCount > MAX_OCCURRENCES) throw new IOException("Calendar range is too dense");
        if (exceptions == null || !exceptions.containsKey(start)) {
          append(events, uid, start, event, null, start, duration, from, until);
        }
      }
      for (RecurrenceDates recurrence : event.getRecurrenceDates()) {
        for (Period period : recurrence.getPeriods()) {
          long start = date(period.getStartDate(), zone);
          if (exceptions != null && exceptions.containsKey(start)) continue;
          boolean excluded = false;
          for (biweekly.property.ExceptionDates excludedDates : event.getExceptionDates()) {
            for (ICalDate candidate : excludedDates.getValues()) {
              if (date(candidate, zone(excludedDates)) == start) excluded = true;
            }
          }
          if (excluded) continue;
          long length = period.getEndDate() == null ? period.getDuration().toMillis()
              : date(period.getEndDate(), zone) - start;
          append(events, uid, start, event, null, start, length, from, until);
        }
      }
    }
    for (Map.Entry<String, Map<Long, VEvent>> entry : overrides.entrySet()) {
      VEvent base = series.get(entry.getKey());
      if (base != null && cancelled(base)) continue;
      for (Map.Entry<Long, VEvent> replacement : entry.getValue().entrySet()) {
        VEvent event = replacement.getValue();
        if (cancelled(event)) continue;
        long start = date(event.getDateStart());
        boolean allDay = !value(event.getDateStart()).hasTime();
        append(events, entry.getKey(), replacement.getKey(), event, base, start,
            duration(event, base, allDay), from, until);
      }
    }
    return new ArrayList<>(events.values());
  }

  private void append(Map<String, CalendarOccurrence> events, String uid, long occurrence, VEvent event,
      VEvent base, long start, long duration, long from, long until) throws IOException {
    if (start >= until) return;
    boolean allDay = !value(event.getDateStart()).hasTime();
    long end = allDay ? addDays(start, (int) (duration / DAY)) : start + duration;
    if (end <= from && start < from) return;
    String id = uid + "/" + occurrence;
    if (events.size() >= MAX_OCCURRENCES && !events.containsKey(id)) {
      throw new IOException("Calendar range is too dense");
    }
    String title = fallback(value(event.getSummary()), base == null ? null : value(base.getSummary()));
    String sourceColor = fallback(value(event.getColor()), base == null ? null : value(base.getColor()));
    String eventColor = color(sourceColor);
    String eventTitle = title == null || title.trim().isEmpty() ? "Untitled event" : title;
    String eventLocation = fallback(value(event.getLocation()), base == null ? null : value(base.getLocation()));
    String notes = fallback(value(event.getDescription()), base == null ? null : value(base.getDescription()));
    CalendarOccurrence projected = allDay
        ? CalendarOccurrence.allDay(id, dayLabel(start), dayLabel(end), eventTitle,
            eventColor == null ? calendarColor : eventColor, eventLocation, notes)
        : CalendarOccurrence.timed(id, start, end, eventTitle,
            eventColor == null ? calendarColor : eventColor, eventLocation, notes);
    events.put(id, projected);
  }

  private long duration(VEvent event, VEvent base, boolean allDay) {
    long start = date(event.getDateStart());
    if (value(event.getDateEnd()) != null) {
      long end = date(event.getDateEnd());
      if (allDay) return Math.max(DAY, Math.round((end - start) / (double) DAY) * DAY);
      return Math.max(0, end - start);
    }
    if (value(event.getDuration()) != null) return Math.max(0, value(event.getDuration()).toMillis());
    if (base != null && value(base.getDateStart()) != null) return duration(base, null, allDay);
    return allDay ? DAY : 0;
  }

  private long date(DateOrDateTimeProperty property) {
    return date(property.getValue(), zone(property));
  }

  private long date(ICalDate date, TimeZone zone) {
    DateTimeComponents raw = date.getRawComponents();
    if (raw == null) return date.getTime();
    if (!date.hasTime()) return raw.toDate(frameZone).getTime();
    return raw.isUtc() ? date.getTime() : raw.toDate(zone).getTime();
  }

  private TimeZone zone(biweekly.property.ICalProperty property) {
    if (property instanceof DateOrDateTimeProperty) {
      ICalDate value = ((DateOrDateTimeProperty) property).getValue();
      if (value != null && value.getRawComponents() != null && value.getRawComponents().isUtc()) {
        return TimeZone.getTimeZone("UTC");
      }
    }
    TimezoneInfo info = calendar.getTimezoneInfo();
    if (info.isFloating(property)) return frameZone;
    TimezoneAssignment assignment = info.getTimezone(property);
    return assignment == null ? frameZone : assignment.getTimeZone();
  }

  private long addDays(long instant, int days) {
    Calendar day = Calendar.getInstance(frameZone);
    day.setTimeInMillis(instant);
    day.add(Calendar.DATE, days);
    return day.getTimeInMillis();
  }

  private String dayLabel(long instant) {
    SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
    format.setTimeZone(frameZone);
    return format.format(new Date(instant));
  }

  private static String color(String value) {
    if (value == null) return null;
    String color = value.trim();
    return color.matches("#[0-9a-fA-F]{6}|[a-zA-Z]{1,24}") ? color : null;
  }

  private static int sequence(VEvent event) {
    Integer value = value(event.getSequence());
    return value == null ? 0 : value;
  }

  private static boolean cancelled(VEvent event) {
    return event.getStatus() != null && event.getStatus().isCancelled();
  }

  private static <T> T value(ValuedProperty<T> property) {
    return property == null ? null : property.getValue();
  }

  private static String fallback(String value, String alternate) {
    return value == null ? alternate : value;
  }
}
