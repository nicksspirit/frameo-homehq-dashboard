package com.amoah.homehq.calendar;

import com.amoah.homehq.core.Result;

import java.util.Map;
import java.util.Objects;
import java.util.TimeZone;

public final class CalendarRequestParser {
  public static final class Error {
    public final String message;

    private Error(String message) {
      this.message = message;
    }
  }

  private CalendarRequestParser() { }

  public static Result<CalendarRequest, Error> parse(Map<String, String> query, TimeZone zone) {
    Objects.requireNonNull(query, "query");
    Objects.requireNonNull(zone, "zone");
    String revision = query.get("revision");
    String from = query.get("from");
    String until = query.get("until");
    String previewFrom = query.get("preview");
    if (from == null || until == null || previewFrom == null) {
      return Result.ok(CalendarRequest.stateOnly(revision));
    }
    Result<CalendarRangePolicy.Range, CalendarRangePolicy.Error> range =
        CalendarRangePolicy.parse(from, until, previewFrom, query.get("previewEnd"), zone);
    if (!range.isOk()) return Result.err(new Error("Invalid calendar date range"));
    return Result.ok(CalendarRequest.events(revision, range.value));
  }
}
