package com.amoah.homehq.scripture;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;

public final class ScripturePolicyContract {
  public static void main(String[] arguments) {
    List<ScripturePolicy.Passage> passages = new ArrayList<>();
    for (int index = 0; index < 54; index++) {
      passages.add(new ScripturePolicy.Passage(String.format("scripture-%03d", index + 1),
          "Reference " + index, "NIV", "Text " + index));
    }

    ScripturePolicy.Collection collection = ScripturePolicy.validateCollection(1, "1", passages).value;
    if (collection == null) throw new AssertionError("Valid collection rejected");
    if (ScripturePolicy.validateCollection(2, "1", passages).isOk()) throw new AssertionError("Unknown schema");
    passages.add(passages.get(0));
    if (ScripturePolicy.validateCollection(1, "1", passages).isOk()) throw new AssertionError("Duplicate accepted");
    if (ScripturePolicy.page(collection, "-1", "20").isOk()
        || ScripturePolicy.page(collection, "0", "101").isOk()
        || ScripturePolicy.page(collection, "", "1").isOk()) throw new AssertionError("Invalid page accepted");
    if (ScripturePolicy.page(collection, "50", "20").value.nextOffset() != null
        || ScripturePolicy.page(collection, "54", "20").value.passages().size() != 0) {
      throw new AssertionError("Invalid page end");
    }

    List<Integer> order = originalOrder(54);
    for (String zoneName : new String[] {"UTC", "America/New_York", "Pacific/Auckland"}) {
      ZoneId zone = ZoneId.of(zoneName);
      TimeZone timeZone = TimeZone.getTimeZone(zoneName);
      for (LocalDate date = LocalDate.of(1968, 12, 20); date.isBefore(LocalDate.of(1970, 3, 1));
          date = date.plusDays(1)) {
        checkSelection(collection, order, date, zone, timeZone);
      }
      for (LocalDate date = LocalDate.of(2025, 12, 20); date.isBefore(LocalDate.of(2027, 3, 20));
          date = date.plusDays(1)) {
        checkSelection(collection, order, date, zone, timeZone);
      }
    }
  }

  private static void checkSelection(ScripturePolicy.Collection collection, List<Integer> order,
      LocalDate date, ZoneId zone, TimeZone timeZone) {
    long week = Math.floorDiv(date.toEpochDay() + 3, 7);
    int index = order.get(Math.floorMod(week, 54));
    long now = date.atTime(12, 0).atZone(zone).toInstant().toEpochMilli();
    ScripturePolicy.Weekly weekly = ScripturePolicy.weekly(collection, now, timeZone);
    String monday = LocalDate.ofEpochDay(week * 7 - 3).toString();
    if (!weekly.passage().equals(collection.passages().get(index)) || !weekly.weekStart().equals(monday)) {
      throw new AssertionError("Weekly selection differs on " + date + " in " + zone);
    }
  }

  private static List<Integer> originalOrder(int size) {
    List<Integer> order = new ArrayList<>();
    for (int index = 0; index < size; index++) order.add(index);
    int seed = 0x4a72c519;
    for (int index = size - 1; index > 0; index--) {
      seed = seed * 1664525 + 1013904223;
      int other = (int) (Integer.toUnsignedLong(seed) % (index + 1));
      Integer value = order.get(index);
      order.set(index, order.get(other));
      order.set(other, value);
    }

    return order;
  }
}
