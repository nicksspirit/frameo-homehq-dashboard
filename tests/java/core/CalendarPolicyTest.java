package com.amoah.homehq.calendar;

import com.amoah.homehq.core.Result;

import java.util.HashMap;
import java.util.Map;
import java.util.TimeZone;

public final class CalendarPolicyTest {
  public static void main(String[] arguments) {
    parsesRangesWithAnExplicitTimezone();
    rejectsInvalidDatesAndRanges();
    parsesStateOnlyRequestsWhenRangeFieldsAreMissing();
    syncPolicyHonorsOwnershipAndRetryWindows();
  }

  private static void parsesRangesWithAnExplicitTimezone() {
    TimeZone zone = TimeZone.getTimeZone("America/Los_Angeles");
    Result<CalendarRangePolicy.Range, CalendarRangePolicy.Error> result = CalendarRangePolicy.parse(
        "2025-01-01", "2025-01-10", "2025-01-01", "2025-01-04", zone);

    equal(true, result.isOk());
    equal(1735718400000L, result.value.from());
  }

  private static void rejectsInvalidDatesAndRanges() {
    Result<CalendarRangePolicy.Range, CalendarRangePolicy.Error> date = CalendarRangePolicy.parse(
        "2025-02-30", "2025-03-02", "2025-03-01", "2025-03-02", TimeZone.getTimeZone("UTC"));
    Result<CalendarRangePolicy.Range, CalendarRangePolicy.Error> range = CalendarRangePolicy.parse(
        "2025-01-10", "2025-01-01", "2025-01-01", "2025-01-02", TimeZone.getTimeZone("UTC"));

    equal(CalendarRangePolicy.Error.INVALID_DATE, date.error);
    equal(CalendarRangePolicy.Error.INVALID_RANGE, range.error);
  }

  private static void parsesStateOnlyRequestsWhenRangeFieldsAreMissing() {
    Map<String, String> query = new HashMap<>();
    query.put("revision", "8");
    Result<CalendarRequest, CalendarRequestParser.Error> request =
        CalendarRequestParser.parse(query, TimeZone.getTimeZone("UTC"));

    equal(true, request.isOk());
    equal(CalendarRequest.Kind.STATE_ONLY, request.value.kind);
    equal("8", request.value.revision);
  }

  private static void syncPolicyHonorsOwnershipAndRetryWindows() {
    equal(CalendarSyncPolicy.Action.START, CalendarSyncPolicy.plan(
        false, true, true, false, false, false, false, false, 1000, 1000, 0).action());
    equal(CalendarSyncPolicy.Reason.NOT_DUE, CalendarSyncPolicy.plan(
        false, true, true, false, false, false, false, false, 999, 1000, 0).reason());
    equal(CalendarSyncPolicy.Action.START, CalendarSyncPolicy.plan(
        false, true, true, false, false, false, true, false, 999, 1000, 0).action());
    equal(CalendarSyncPolicy.Action.START, CalendarSyncPolicy.plan(
        false, true, true, false, false, false, false, true, 500, 1000, 0).action());
    equal(CalendarSyncPolicy.Reason.SOURCE_RETRY, CalendarSyncPolicy.plan(
        false, true, true, false, false, false, false, true, 1999, 1000, 2000).reason());
    equal(CalendarSyncPolicy.Reason.SOURCE_RETRY, CalendarSyncPolicy.plan(
        false, true, true, false, false, false, true, true, 1999, 1000, 2000).reason());
    equal(CalendarSyncPolicy.Reason.BUSY, CalendarSyncPolicy.plan(
        false, true, true, false, true, false, true, true, 2000, 1000, 0).reason());
    equal(CalendarSyncPolicy.Reason.INACTIVE, CalendarSyncPolicy.plan(
        false, false, true, false, false, false, true, true, 2000, 1000, 0).reason());
    equal(CalendarSyncPolicy.Reason.NOT_DUE, CalendarSyncPolicy.plan(
        false, true, false, false, false, false, true, true, 2000, 1000, 0).reason());
  }

  private static void equal(Object expected, Object actual) {
    if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + " but got " + actual);
  }
}
