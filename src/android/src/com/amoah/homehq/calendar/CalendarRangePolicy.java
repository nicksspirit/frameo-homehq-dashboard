package com.amoah.homehq.calendar;

import com.amoah.homehq.core.Result;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

public final class CalendarRangePolicy {
  private static final long DAY_MS = 86_400_000L;
  public enum Error { INVALID_DATE, INVALID_RANGE }

  public static final class Range {
    public final long from;
    public final long until;
    public final long previewFrom;
    public final long previewUntil;

    private Range(long from, long until, long previewFrom, long previewUntil) {
      this.from = from;
      this.until = until;
      this.previewFrom = previewFrom;
      this.previewUntil = previewUntil;
    }
  }

  private CalendarRangePolicy() { }

  public static Result<Range, Error> parse(String from, String until, String previewFrom,
      String previewUntil, TimeZone zone) {
    Result<Long, Error> start = date(from, zone);
    Result<Long, Error> end = date(until, zone);
    Result<Long, Error> previewStart = date(previewFrom, zone);
    Result<Long, Error> previewEnd = date(previewUntil, zone);
    if (!start.isOk() || !end.isOk() || !previewStart.isOk() || !previewEnd.isOk()) {
      return Result.err(Error.INVALID_DATE);
    }
    if (end.value <= start.value || end.value - start.value > 44 * DAY_MS
        || previewEnd.value <= previewStart.value || previewEnd.value - previewStart.value > 4 * DAY_MS) {
      return Result.err(Error.INVALID_RANGE);
    }
    return Result.ok(new Range(start.value, end.value, previewStart.value, previewEnd.value));
  }

  private static Result<Long, Error> date(String text, TimeZone zone) {
    if (text == null || !text.matches("\\d{4}-\\d{2}-\\d{2}")) return Result.err(Error.INVALID_DATE);
    SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
    format.setLenient(false);
    format.setTimeZone((TimeZone) zone.clone());
    try {
      Date parsed = format.parse(text);
      return parsed == null ? Result.<Long, Error>err(Error.INVALID_DATE) : Result.ok(parsed.getTime());
    } catch (ParseException failure) {
      return Result.err(Error.INVALID_DATE);
    }
  }
}
