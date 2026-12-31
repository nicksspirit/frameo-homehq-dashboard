package com.amoah.homehq.todo;

import com.amoah.homehq.core.Result;

import java.util.Arrays;

public final class TodoPolicyTest {
  public static void main(String[] arguments) {
    validatesExplicitTaskInputs();
    carriesActiveTasksForwardAndCalculatesFullOverdueDays();
    showsCurrentCompletionStateOnHistoricalDates();
    expiresCompletedTasksAtTheEndOfTheirCompletionMonth();
    plansExpiryWithTheTasksThatRemainVisible();
  }

  private static void validatesExplicitTaskInputs() {
    Result<TodoPolicy.NewTask, TodoPolicy.Error> valid = TodoPolicy.validateNewTask(
        "  Buy milk  ", "2026-01-30", "2026-01-30", 1769750000000L);
    assertTrue(valid.isOk(), "valid explicit task fields must be accepted");
    assertEquals("Buy milk", valid.value.title(), "task title must be trimmed");
    assertFalse(TodoPolicy.validateNewTask("  ", "2026-01-30", "2026-01-30", 1).isOk(),
        "blank task title must be rejected");
    assertFalse(TodoPolicy.validateDateRange("2026-02-30", "2026-03-01").isOk(),
        "impossible calendar date must be rejected");
    assertFalse(TodoPolicy.validateDateRange("2026-2-02", "2026-03-01").isOk(),
        "non-padded month must be rejected");
    assertFalse(TodoPolicy.validateDateRange("2026-02-2", "2026-03-01").isOk(),
        "non-padded day must be rejected");
    assertFalse(TodoPolicy.validateCompletion("2026-02-02", 0).isOk(),
        "missing completion time must be rejected");
  }

  private static void carriesActiveTasksForwardAndCalculatesFullOverdueDays() {
    TodoTask task = task("old", "2026-01-30", "2026-01-30", null, null);
    TodoPolicy.Checklist checklist = TodoPolicy.deriveChecklist(
        Arrays.asList(task), "2026-02-02", "2026-02-02");

    assertEquals(1, checklist.active().size(), "old active task must carry into the selected day");
    assertTrue(checklist.active().get(0).overdue(), "carried task must be marked overdue");
    assertEquals(3, checklist.active().get(0).overdueDays(), "overdue age must count full elapsed days");
  }

  private static void showsCurrentCompletionStateOnHistoricalDates() {
    TodoTask task = task("done", "2026-01-30", "2026-01-30", "2026-02-02", 1770000000000L);
    TodoPolicy.Checklist checklist = TodoPolicy.deriveChecklist(
        Arrays.asList(task), "2026-01-31", "2026-02-10");

    assertTrue(checklist.active().isEmpty(), "completed task must leave active list");
    assertEquals(1, checklist.completed().size(), "historical date must show the current completion state");
  }

  private static void expiresCompletedTasksAtTheEndOfTheirCompletionMonth() {
    TodoTask task = task("month-end", "2026-01-30", "2026-01-30", "2026-02-02", 1770000000000L);
    assertTrue(TodoPolicy.completedVisible(task, "2026-02-28"),
        "cross-month completion must remain visible through the completion month end");
    assertTrue(TodoPolicy.completedExpired(task, "2026-03-01"),
        "cross-month completion must expire after February ends");
  }

  private static void plansExpiryWithTheTasksThatRemainVisible() {
    TodoTask expired = task("expired", "2026-01-30", "2026-01-30", "2026-02-02", 1770000000000L);
    TodoTask retained = task("retained", "2026-01-30", "2026-01-30", "2026-03-01", 1772323200000L);
    Result<TodoPolicy.ExpiryPlan, TodoPolicy.Error> plan = TodoPolicy.planCompletedExpiry(
        Arrays.asList(expired, retained), "2026-03-01");

    assertTrue(plan.isOk(), "valid trusted date must produce an expiry plan");
    assertEquals(Arrays.asList("expired"), plan.value.expiredIds(), "expired ids must be planned for deletion");
    assertEquals(Arrays.asList(retained), plan.value.retainedTasks(), "projection input must exclude expired tasks");
  }

  private static TodoTask task(String id, String assignedDate, String createdDate,
      String completedDate, Long completedAt) {
    return new TodoTask(id, "Task " + id, assignedDate, createdDate, 1769750000000L,
        completedDate, completedAt);
  }

  private static void assertTrue(boolean actual, String message) {
    if (!actual) throw new AssertionError(message);
  }

  private static void assertFalse(boolean actual, String message) {
    assertTrue(!actual, message);
  }

  private static void assertEquals(Object expected, Object actual, String message) {
    if (!expected.equals(actual)) throw new AssertionError(message + ": expected " + expected + ", got " + actual);
  }
}
