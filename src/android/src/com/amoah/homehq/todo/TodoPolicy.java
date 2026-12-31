package com.amoah.homehq.todo;

import com.amoah.homehq.core.Result;

import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

public final class TodoPolicy {
  public enum Error { INVALID_TITLE, INVALID_DATE, INVALID_TIME, INVALID_STATE }

  public record NewTask(String title, String assignedDate, String createdDate, long createdAt) { }

  public record TaskView(TodoTask task, boolean overdue, int overdueDays) { }

  public record ExpiryPlan(List<TodoTask> retainedTasks, List<String> expiredIds) {
    public ExpiryPlan {
      retainedTasks = Collections.unmodifiableList(new ArrayList<>(retainedTasks));
      expiredIds = Collections.unmodifiableList(new ArrayList<>(expiredIds));
    }
  }

  public record Checklist(String selectedDate, List<TaskView> active, List<TaskView> completed) {
    public Checklist {
      active = Collections.unmodifiableList(new ArrayList<>(active));
      completed = Collections.unmodifiableList(new ArrayList<>(completed));
    }
  }

  private static final long DAY_MS = 24L * 60L * 60L * 1000L;
  private static final TimeZone UTC = TimeZone.getTimeZone("UTC");

  private TodoPolicy() { }

  public static Result<NewTask, Error> validateNewTask(
      String title, String assignedDate, String createdDate, long createdAt) {
    if (title == null || title.trim().isEmpty() || title.trim().length() > 200) {
      return Result.err(Error.INVALID_TITLE);
    }
    if (!validDate(assignedDate) || !validDate(createdDate)) return Result.err(Error.INVALID_DATE);
    if (createdAt <= 0) return Result.err(Error.INVALID_TIME);
    return Result.ok(new NewTask(title.trim(), assignedDate, createdDate, createdAt));
  }

  public static Result<Boolean, Error> validateDateRange(String selectedDate, String today) {
    if (!validDate(selectedDate) || !validDate(today)) return Result.err(Error.INVALID_DATE);
    return Result.ok(true);
  }

  public static Result<Boolean, Error> validateCompletion(String completedDate, long completedAt) {
    if (!validDate(completedDate)) return Result.err(Error.INVALID_DATE);
    if (completedAt <= 0) return Result.err(Error.INVALID_TIME);
    return Result.ok(true);
  }

  public static Checklist deriveChecklist(List<TodoTask> tasks, String selectedDate, String today) {
    if (!validateDateRange(selectedDate, today).isOk()) throw new IllegalArgumentException("Invalid checklist dates");
    List<TaskView> active = new ArrayList<>();
    List<TaskView> completed = new ArrayList<>();
    for (TodoTask task : tasks) {
      if (task.assignedDate().compareTo(selectedDate) > 0) continue;
      if (task.completed()) {
        if (completedVisible(task, today)) completed.add(new TaskView(task, false, 0));
      } else {
        int overdueDays = overdueDays(task, today);
        active.add(new TaskView(task, overdueDays > 0, overdueDays));
      }
    }
    Collections.sort(active, TodoPolicy::compareTasks);
    Collections.sort(completed, TodoPolicy::compareTasks);
    return new Checklist(selectedDate, active, completed);
  }

  public static int overdueDays(TodoTask task, String today) {
    if (task.completed() || task.assignedDate().compareTo(today) >= 0) return 0;
    return (int) ((epochDay(today) - epochDay(task.assignedDate())) / DAY_MS);
  }

  public static boolean completedVisible(TodoTask task, String today) {
    return task.completed() && task.completedDate().compareTo(today) <= 0 && !completedExpired(task, today);
  }

  public static boolean completedExpired(TodoTask task, String today) {
    return task.completed() && month(today).compareTo(month(task.completedDate())) > 0;
  }

  public static Result<ExpiryPlan, Error> planCompletedExpiry(List<TodoTask> tasks, String trustedToday) {
    if (!validDate(trustedToday)) return Result.err(Error.INVALID_DATE);
    List<TodoTask> retainedTasks = new ArrayList<>();
    List<String> expiredIds = new ArrayList<>();
    for (TodoTask task : tasks) {
      if (completedExpired(task, trustedToday)) expiredIds.add(task.id());
      else retainedTasks.add(task);
    }
    return Result.ok(new ExpiryPlan(retainedTasks, expiredIds));
  }

  public static boolean validDate(String value) {
    if (value == null || value.length() != 10 || value.charAt(4) != '-' || value.charAt(7) != '-') return false;
    for (int index = 0; index < value.length(); index++) {
      if (index == 4 || index == 7) continue;
      char character = value.charAt(index);
      if (character < '0' || character > '9') return false;
    }
    SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
    format.setLenient(false);
    format.setTimeZone(UTC);
    ParsePosition position = new ParsePosition(0);
    Date parsed = format.parse(value, position);
    return parsed != null && position.getIndex() == value.length();
  }

  public static String utcDate(long timestamp) {
    SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
    format.setLenient(false);
    format.setTimeZone(UTC);
    return format.format(new Date(timestamp));
  }

  private static long epochDay(String value) {
    SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
    format.setLenient(false);
    format.setTimeZone(UTC);
    try {
      return format.parse(value).getTime();
    } catch (java.text.ParseException invalidDate) {
      throw new IllegalArgumentException("Invalid date", invalidDate);
    }
  }

  private static String month(String date) {
    return date.substring(0, 7);
  }

  private static int compareTasks(TaskView left, TaskView right) {
    int assignedDate = left.task().assignedDate().compareTo(right.task().assignedDate());
    if (assignedDate != 0) return assignedDate;
    int createdAt = Long.compare(left.task().createdAt(), right.task().createdAt());
    return createdAt != 0 ? createdAt : left.task().id().compareTo(right.task().id());
  }
}
