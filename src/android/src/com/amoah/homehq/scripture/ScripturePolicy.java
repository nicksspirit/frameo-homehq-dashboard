package com.amoah.homehq.scripture;

import com.amoah.homehq.core.Result;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.GregorianCalendar;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

public final class ScripturePolicy {
  public static final int DEFAULT_LIMIT = 20;
  public static final int MAX_LIMIT = 100;
  private static final long DAY_MS = 86400000L;

  public enum Error { INVALID_PAGINATION, INVALID_COLLECTION }

  public record Passage(String id, String reference, String translation, String text) {}
  public record Collection(String version, List<Passage> passages) {}
  public record Page(int offset, int limit, Integer nextOffset, List<Passage> passages) {}
  public record Weekly(String weekStart, Passage passage) {}
  private record Pagination(int offset, int limit) {}

  private ScripturePolicy() { }

  public static Result<Collection, Error> validateCollection(int schemaVersion, String version,
      List<Passage> passages) {
    if (schemaVersion != 1 || version == null || version.trim().isEmpty() || version.length() > 64
        || passages == null || passages.isEmpty() || passages.size() > 10000) {
      return Result.err(Error.INVALID_COLLECTION);
    }

    Set<String> ids = new HashSet<>();
    Set<String> references = new HashSet<>();
    for (Passage passage : passages) {
      if (passage == null || passage.id() == null || !passage.id().matches("scripture-[0-9]{3,6}")
          || !validText(passage.reference(), 120) || passage.translation() == null
          || !passage.translation().matches("[A-Z0-9]{2,12}") || !validText(passage.text(), 4000)
          || !ids.add(passage.id()) || !references.add(passage.reference() + "\n" + passage.translation())) {
        return Result.err(Error.INVALID_COLLECTION);
      }
    }

    return Result.ok(new Collection(version, Collections.unmodifiableList(new ArrayList<>(passages))));
  }

  public static Result<Page, Error> page(Collection collection, String offset, String limit) {
    Result<Pagination, Error> parsed = pagination(offset, limit);
    if (!parsed.isOk()) return Result.err(parsed.error);

    int start = parsed.value.offset();
    int size = collection.passages().size();
    int end = (int) Math.min((long) start + parsed.value.limit(), size);
    List<Passage> passages = start >= size ? Collections.emptyList()
        : Collections.unmodifiableList(new ArrayList<>(collection.passages().subList(start, end)));
    return Result.ok(new Page(start, parsed.value.limit(), end < size ? end : null, passages));
  }

  public static Weekly weekly(Collection collection, long nowMs, TimeZone zone) {
    Calendar local = new GregorianCalendar(zone, Locale.US);
    local.setTimeInMillis(nowMs);
    Calendar utc = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
    utc.clear();
    utc.set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH));
    long day = floorDivide(utc.getTimeInMillis(), DAY_MS);
    long week = floorDivide(day + 3, 7);

    utc.setTimeInMillis((week * 7 - 3) * DAY_MS);
    SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
    format.setTimeZone(TimeZone.getTimeZone("UTC"));

    List<Integer> order = shuffledOrder(collection.passages().size());
    int index = (int) (week - floorDivide(week, order.size()) * order.size());
    return new Weekly(format.format(utc.getTime()), collection.passages().get(order.get(index)));
  }

  private static Result<Pagination, Error> pagination(String offset, String limit) {
    int start = parseNumber(offset, 0);
    int size = parseNumber(limit, DEFAULT_LIMIT);
    if (start < 0 || size < 1 || size > MAX_LIMIT) return Result.err(Error.INVALID_PAGINATION);
    return Result.ok(new Pagination(start, size));
  }

  private static int parseNumber(String value, int fallback) {
    if (value == null) return fallback;
    if (!value.matches("[0-9]{1,9}")) return -1;
    return Integer.parseInt(value);
  }

  private static boolean validText(String value, int maximum) {
    return value != null && !value.trim().isEmpty() && value.length() <= maximum;
  }

  private static long floorDivide(long value, long divisor) {
    long quotient = value / divisor;
    return value % divisor < 0 ? quotient - 1 : quotient;
  }

  private static List<Integer> shuffledOrder(int size) {
    List<Integer> order = new ArrayList<>(size);
    for (int index = 0; index < size; index++) order.add(index);

    long seed = 0x4a72c519L;
    for (int index = size - 1; index > 0; index--) {
      seed = (seed * 1664525 + 1013904223) & 0xffffffffL;
      int other = (int) (seed % (index + 1));
      Collections.swap(order, index, other);
    }

    return order;
  }
}
