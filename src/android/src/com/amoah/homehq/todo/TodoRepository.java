package com.amoah.homehq.todo;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.amoah.homehq.core.Result;
import com.amoah.homehq.db.HomeHQDatabase;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public final class TodoRepository implements AutoCloseable {
  private final HomeHQDatabase database;
  private boolean closed;

  public TodoRepository(Context context) {
    this.database = new HomeHQDatabase(Objects.requireNonNull(context, "context").getApplicationContext());
  }

  public synchronized String list(String selectedDate, String today) throws JSONException {
    ensureOpen();
    Result<Boolean, TodoPolicy.Error> valid = TodoPolicy.validateDateRange(selectedDate, today);
    if (!valid.isOk()) throw invalid(valid.error);

    SQLiteDatabase db = database.getWritableDatabase();
    List<TodoTask> tasks = readTasks(db);
    deleteExpired(db, tasks, today);
    TodoPolicy.Checklist checklist = TodoPolicy.deriveChecklist(tasks, selectedDate, today);
    JSONArray active = taskViews(checklist.active());
    JSONArray completed = taskViews(checklist.completed());
    return new JSONObject().put("selectedDate", selectedDate)
        .put("active", active).put("completed", completed).toString();
  }

  public synchronized String add(String title, String assignedDate, String createdDate, long createdAt)
      throws JSONException {
    ensureOpen();
    Result<TodoPolicy.NewTask, TodoPolicy.Error> valid =
        TodoPolicy.validateNewTask(title, assignedDate, createdDate, createdAt);
    if (!valid.isOk()) throw invalid(valid.error);

    TodoPolicy.NewTask input = valid.value;
    TodoTask task = new TodoTask(UUID.randomUUID().toString(), input.title(), input.assignedDate(),
        input.createdDate(), input.createdAt(), null, null);
    ContentValues values = new ContentValues();
    values.put("id", task.id());
    values.put("title", task.title());
    values.put("assigned_date", task.assignedDate());
    values.put("created_date", task.createdDate());
    values.put("created_at", task.createdAt());
    database.getWritableDatabase().insertOrThrow("todo_tasks", null, values);
    int overdueDays = TodoPolicy.overdueDays(task, input.createdDate());
    return new JSONObject().put("task", taskView(new TodoPolicy.TaskView(task, overdueDays > 0, overdueDays))).toString();
  }

  public synchronized String complete(String id, String completedDate, long completedAt) throws JSONException {
    ensureOpen();
    if (id == null || id.trim().isEmpty()) throw new TodoFailure(400, "invalid_input");
    Result<Boolean, TodoPolicy.Error> valid = TodoPolicy.validateCompletion(completedDate, completedAt);
    if (!valid.isOk()) throw invalid(valid.error);

    SQLiteDatabase db = database.getWritableDatabase();
    ContentValues values = new ContentValues();
    values.put("completed_date", completedDate);
    values.put("completed_at", completedAt);
    int updated = db.update("todo_tasks", values, "id=? AND completed_date IS NULL", new String[] {id});
    if (updated == 0) {
      if (taskExists(db, id)) throw new TodoFailure(409, "already_completed");
      throw new TodoFailure(404, "not_found");
    }
    TodoTask task = findTask(db, id);
    return new JSONObject().put("task", taskView(new TodoPolicy.TaskView(task, false, 0))).toString();
  }

  public synchronized String delete(String id) throws JSONException {
    ensureOpen();
    if (id == null || id.trim().isEmpty()) throw new TodoFailure(400, "invalid_input");
    int deleted = database.getWritableDatabase().delete("todo_tasks", "id=?", new String[] {id});
    if (deleted == 0) throw new TodoFailure(404, "not_found");
    return new JSONObject().put("deleted", true).put("id", id).toString();
  }

  @Override
  public synchronized void close() {
    if (closed) return;
    closed = true;
    database.close();
  }

  private List<TodoTask> readTasks(SQLiteDatabase db) {
    List<TodoTask> tasks = new ArrayList<>();
    try (Cursor cursor = db.query("todo_tasks", null, null, null, null, null,
        "assigned_date ASC, created_at ASC, id ASC")) {
      while (cursor.moveToNext()) {
        String completedDate = cursor.isNull(cursor.getColumnIndexOrThrow("completed_date"))
            ? null : cursor.getString(cursor.getColumnIndexOrThrow("completed_date"));
        Long completedAt = cursor.isNull(cursor.getColumnIndexOrThrow("completed_at"))
            ? null : cursor.getLong(cursor.getColumnIndexOrThrow("completed_at"));
        tasks.add(new TodoTask(cursor.getString(cursor.getColumnIndexOrThrow("id")),
            cursor.getString(cursor.getColumnIndexOrThrow("title")),
            cursor.getString(cursor.getColumnIndexOrThrow("assigned_date")),
            cursor.getString(cursor.getColumnIndexOrThrow("created_date")),
            cursor.getLong(cursor.getColumnIndexOrThrow("created_at")), completedDate, completedAt));
      }
    }
    return tasks;
  }

  private static void deleteExpired(SQLiteDatabase db, List<TodoTask> tasks, String today) {
    for (TodoTask task : tasks) {
      if (TodoPolicy.completedExpired(task, today)) {
        db.delete("todo_tasks", "id=?", new String[] {task.id()});
      }
    }
  }

  private static JSONArray taskViews(List<TodoPolicy.TaskView> tasks) throws JSONException {
    JSONArray result = new JSONArray();
    for (TodoPolicy.TaskView task : tasks) result.put(taskView(task));
    return result;
  }

  private static JSONObject taskView(TodoPolicy.TaskView view) throws JSONException {
    TodoTask task = view.task();
    JSONObject result = new JSONObject().put("id", task.id()).put("title", task.title())
        .put("date", task.assignedDate()).put("createdDate", task.createdDate())
        .put("createdAt", task.createdAt()).put("completedDate", JSONObject.NULL)
        .put("completedAt", JSONObject.NULL).put("overdue", view.overdue())
        .put("overdueDays", view.overdueDays());
    if (task.completed()) {
      result.put("completedDate", task.completedDate()).put("completedAt", task.completedAt());
    }
    return result;
  }

  private static TodoTask findTask(SQLiteDatabase db, String id) {
    try (Cursor cursor = db.query("todo_tasks", null, "id=?", new String[] {id}, null, null, null)) {
      if (!cursor.moveToFirst()) throw new TodoFailure(404, "not_found");
      String completedDate = cursor.isNull(cursor.getColumnIndexOrThrow("completed_date"))
          ? null : cursor.getString(cursor.getColumnIndexOrThrow("completed_date"));
      Long completedAt = cursor.isNull(cursor.getColumnIndexOrThrow("completed_at"))
          ? null : cursor.getLong(cursor.getColumnIndexOrThrow("completed_at"));
      return new TodoTask(cursor.getString(cursor.getColumnIndexOrThrow("id")),
          cursor.getString(cursor.getColumnIndexOrThrow("title")),
          cursor.getString(cursor.getColumnIndexOrThrow("assigned_date")),
          cursor.getString(cursor.getColumnIndexOrThrow("created_date")),
          cursor.getLong(cursor.getColumnIndexOrThrow("created_at")), completedDate, completedAt);
    }
  }

  private static boolean taskExists(SQLiteDatabase db, String id) {
    try (Cursor cursor = db.rawQuery("SELECT 1 FROM todo_tasks WHERE id=?", new String[] {id})) {
      return cursor.moveToFirst();
    }
  }

  private static TodoFailure invalid(TodoPolicy.Error error) {
    return new TodoFailure(400, error == TodoPolicy.Error.INVALID_TITLE ? "invalid_title"
        : error == TodoPolicy.Error.INVALID_TIME ? "invalid_time" : "invalid_date");
  }

  private void ensureOpen() {
    if (closed) throw new IllegalStateException("To-do repository is closed");
  }
}
