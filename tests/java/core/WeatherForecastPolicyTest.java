package com.amoah.homehq.weather;

import com.amoah.homehq.core.Result;

import java.util.ArrayList;
import java.util.List;

public final class WeatherForecastPolicyTest {
  public static void main(String[] args) {
    if (args.length > 0) {
      validatesProductionFixture(args);
      return;
    }
    rejectsOutOfOrderHours();
    rejectsIrregularHourlyTimes();
    rejectsNonPositiveHourlyTimes();
    rejectsHourlyTimesFarFromCurrent();
    snapshotOwnsAnImmutableHourList();
    hourRecordPreservesValueSemantics();
  }

  private static void validatesProductionFixture(String[] args) {
    check(args.length == 72, "fixture has all current and twelve hourly values");
    List<WeatherSnapshot.Hour> hours = new ArrayList<>();
    for (int index = 12; index < args.length; index += 5) {
      hours.add(new WeatherSnapshot.Hour(Long.parseLong(args[index]),
          Double.parseDouble(args[index + 1]), Integer.parseInt(args[index + 2]),
          Integer.parseInt(args[index + 3]), Double.parseDouble(args[index + 4])));
    }
    WeatherSnapshot.Current current = new WeatherSnapshot.Current(Long.parseLong(args[3]),
        Double.parseDouble(args[4]), Double.parseDouble(args[5]), Integer.parseInt(args[6]),
        Integer.parseInt(args[7]) == 1, Double.parseDouble(args[8]), Integer.parseInt(args[9]));
    Result<WeatherSnapshot, WeatherForecastPolicy.Error> result = WeatherForecastPolicy.project(
        args[0], args[1], Integer.parseInt(args[2]), current, hours,
        "Fixture location", "manual", 1L);
    check(result.isOk(), "production forecast fixture projects");
    check(result.value.hourly.size() == 12, "production forecast fixture keeps twelve hours");
    check(result.value.current.weatherCode == 3, "production fixture current code is preserved");
  }

  private static void rejectsOutOfOrderHours() {
    List<WeatherSnapshot.Hour> hours = hours(12);
    hours.set(2, new WeatherSnapshot.Hour(hours.get(1).time(), 10, 0, 1, 2));
    Result<WeatherSnapshot, WeatherForecastPolicy.Error> result = WeatherForecastPolicy.project(
        "UTC", "UTC", 0, current(), hours, "Test", "manual", 1L);
    equal(WeatherForecastPolicy.Error.INVALID_HOURLY, result.error);
  }

  private static void rejectsIrregularHourlyTimes() {
    List<WeatherSnapshot.Hour> hours = hours(12);
    hours.set(4, new WeatherSnapshot.Hour(hours.get(3).time() + 1800, 50, 10, 2, 5));
    Result<WeatherSnapshot, WeatherForecastPolicy.Error> result = WeatherForecastPolicy.project(
        "UTC", "UTC", 0, current(), hours, "Test", "manual", 1L);
    equal(WeatherForecastPolicy.Error.INVALID_HOURLY, result.error);
  }

  private static void rejectsNonPositiveHourlyTimes() {
    List<WeatherSnapshot.Hour> hours = hours(12);
    hours.set(0, new WeatherSnapshot.Hour(-3600, 50, 10, 2, 5));
    Result<WeatherSnapshot, WeatherForecastPolicy.Error> result = WeatherForecastPolicy.project(
        "UTC", "UTC", 0, current(), hours, "Test", "manual", 1L);
    equal(WeatherForecastPolicy.Error.INVALID_HOURLY, result.error);
  }

  private static void rejectsHourlyTimesFarFromCurrent() {
    List<WeatherSnapshot.Hour> hours = hours(12);
    hours.set(0, new WeatherSnapshot.Hour(1000 + 10 * 3600, 50, 10, 2, 5));
    Result<WeatherSnapshot, WeatherForecastPolicy.Error> result = WeatherForecastPolicy.project(
        "UTC", "UTC", 0, current(), hours, "Test", "manual", 1L);
    equal(WeatherForecastPolicy.Error.INVALID_HOURLY, result.error);
  }

  private static void snapshotOwnsAnImmutableHourList() {
    List<WeatherSnapshot.Hour> hours = hours(12);
    Result<WeatherSnapshot, WeatherForecastPolicy.Error> result = WeatherForecastPolicy.project(
        "UTC", "UTC", 0, current(), hours, "Test", "manual", 1L);
    hours.clear();
    equal(12, result.value.hourly.size());
    try {
      result.value.hourly.clear();
      throw new AssertionError("snapshot hours must be immutable");
    } catch (UnsupportedOperationException expected) {
      check(true, "snapshot hours are immutable");
    }
  }

  private static void hourRecordPreservesValueSemantics() {
    WeatherSnapshot.Hour first = new WeatherSnapshot.Hour(1000, 50, 10, 2, 5);
    WeatherSnapshot.Hour equal = new WeatherSnapshot.Hour(1000, 50, 10, 2, 5);
    check(first.time() == 1000, "record accessor returns time");
    check(first.temperature() == 50, "record accessor returns temperature");
    check(first.precipitationProbability() == 10, "record accessor returns precipitation");
    check(first.weatherCode() == 2, "record accessor returns weather code");
    check(first.windSpeed() == 5, "record accessor returns wind speed");
    check(first.equals(equal), "records compare component values");
    check(first.hashCode() == equal.hashCode(), "equal records have equal hash codes");
    check(first.toString().contains("temperature=50.0"), "record has value string form");
  }

  private static WeatherSnapshot.Current current() {
    return new WeatherSnapshot.Current(1000, 60, 59, 1, true, 5, 180);
  }

  private static List<WeatherSnapshot.Hour> hours(int count) {
    List<WeatherSnapshot.Hour> result = new ArrayList<>();
    for (int index = 0; index < count; index++) {
      result.add(new WeatherSnapshot.Hour(1000 + index * 3600, 50, 10, 2, 5));
    }
    return result;
  }

  private static void check(boolean condition, String message) {
    if (!condition) throw new AssertionError(message);
  }

  private static void equal(Object expected, Object actual) {
    if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + " but got " + actual);
  }
}
