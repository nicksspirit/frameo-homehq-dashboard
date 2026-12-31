package com.amoah.homehq;

import com.amoah.homehq.http.DashboardServer;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.ArrayList;
import java.util.List;

import com.amoah.homehq.todo.TodoFailure;
import com.amoah.homehq.todo.TodoPolicy;
import com.amoah.homehq.todo.TodoTask;

public final class DashboardServerFixture {
  private static final String SESSION = "host-session-token";
  private static final String IMAGE = "host-image-token";
  private static final String PHOTO_ID = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

  public static void main(String[] arguments) throws Exception {
    final boolean[] failPhotoSerialization = {false};
    final boolean[] favourite = {false};
    final boolean[] deleted = {false};
    final boolean[] calendarChecking = {false};
    final long trustedNow = arguments.length == 0 ? 1772236800000L : Long.parseLong(arguments[0]);
    final List<TodoTask> todoTasks = new ArrayList<>();
    final int[] nextTodoId = {1};
    File display = photoFile("display", new byte[]{(byte) 0xff, (byte) 0xd8, 0x11, 0x22, (byte) 0xff, (byte) 0xd9});
    File thumbnail = photoFile("thumbnail", new byte[]{(byte) 0xff, (byte) 0xd8, 0x33, 0x44, (byte) 0xff, (byte) 0xd9});
    DashboardServer server = new DashboardServer(
        name -> {
          if (name.equals("openapi.json")) return new java.io.FileInputStream("src/android/openapi.json");
          if (name.equals("site/index.html")) return bytes("<main>contract fixture</main>");
          if (name.equals("site/app.js")) return bytes("window.fixture = true;");
          if (name.equals("site/app.txt")) return bytes("fixture text");
          throw new IOException("Missing fixture asset");
        },
        new DashboardServer.CalendarActions() {
          @Override public String read(Map<String, String> query) throws IOException {
            if (query.containsKey("database")) throw new android.database.SQLException("Fixture database failure.");
            if ("io-failure".equals(query.get("from"))) throw new IOException("Invalid calendar range.");
            return calendarState(false);
          }
          @Override public void refresh(boolean manual) { calendarChecking[0] = manual; }
          @Override public String state() {
            String result = calendarState(calendarChecking[0]);
            calendarChecking[0] = false;
            return result;
          }
        },
        new DashboardServer.TodoActions() {
          @Override public String list(String selectedDate, String today) throws org.json.JSONException {
            if (!TodoPolicy.validateDateRange(selectedDate, today).isOk()) {
              throw new TodoFailure(400, "invalid_date");
            }
            String trustedToday = TodoPolicy.utcDate(trustedNow);
            com.amoah.homehq.core.Result<TodoPolicy.ExpiryPlan, TodoPolicy.Error> expiry =
                TodoPolicy.planCompletedExpiry(todoTasks, trustedToday);
            if (!expiry.isOk()) throw new TodoFailure(400, "invalid_date");
            for (TodoTask expiredTask : new ArrayList<>(todoTasks)) {
              if (expiry.value.expiredIds().contains(expiredTask.id())) todoTasks.remove(expiredTask);
            }
            TodoPolicy.Checklist checklist = TodoPolicy.deriveChecklist(
                expiry.value.retainedTasks(), selectedDate, today);
            return new org.json.JSONObject().put("selectedDate", selectedDate)
                .put("active", todoViews(checklist.active())).put("completed", todoViews(checklist.completed())).toString();
          }
          @Override public String add(String title, String date, String createdDate, String createdAt)
              throws org.json.JSONException {
            if ("storage-failure".equals(title)) throw new android.database.SQLException("Fixture todo storage failure.");
            long timestamp = parseTimestamp(createdAt);
            com.amoah.homehq.core.Result<TodoPolicy.NewTask, TodoPolicy.Error> validated =
                TodoPolicy.validateNewTask(title, date, createdDate, timestamp);
            if (!validated.isOk()) throw new TodoFailure(400, validated.error == TodoPolicy.Error.INVALID_TITLE
                ? "invalid_title" : validated.error == TodoPolicy.Error.INVALID_TIME ? "invalid_time" : "invalid_date");
            TodoPolicy.NewTask input = validated.value;
            TodoTask task = new TodoTask("todo-" + nextTodoId[0]++, input.title(), input.assignedDate(),
                input.createdDate(), input.createdAt(), null, null);
            todoTasks.add(task);
            int overdueDays = TodoPolicy.overdueDays(task, input.createdDate());
            return new org.json.JSONObject().put("task",
                todoView(new TodoPolicy.TaskView(task, overdueDays > 0, overdueDays))).toString();
          }
          @Override public String complete(String id, String completedDate, String completedAt)
              throws org.json.JSONException {
            long timestamp = parseTimestamp(completedAt);
            if (!TodoPolicy.validateCompletion(completedDate, timestamp).isOk()) {
              throw new TodoFailure(400, "invalid_date");
            }
            for (int index = 0; index < todoTasks.size(); index++) {
              TodoTask task = todoTasks.get(index);
              if (!task.id().equals(id)) continue;
              if (task.completed()) throw new TodoFailure(409, "already_completed");
              TodoTask completedTask = new TodoTask(task.id(), task.title(), task.assignedDate(), task.createdDate(),
                  task.createdAt(), completedDate, timestamp);
              todoTasks.set(index, completedTask);
              return new org.json.JSONObject().put("task", todoView(new TodoPolicy.TaskView(completedTask, false, 0))).toString();
            }
            throw new TodoFailure(404, "not_found");
          }
          @Override public String delete(String id) throws org.json.JSONException {
            for (int index = 0; index < todoTasks.size(); index++) {
              if (!todoTasks.get(index).id().equals(id)) continue;
              todoTasks.remove(index);
              return new org.json.JSONObject().put("deleted", true).put("id", id).toString();
            }
            throw new TodoFailure(404, "not_found");
          }
        },
        new DashboardServer.PhotoActions() {
          @Override public String read(String key) throws org.json.JSONException {
            if (failPhotoSerialization[0]) {
              failPhotoSerialization[0] = false;
              throw new org.json.JSONException("Fixture photo JSON failure.");
            }
            boolean currentFavourite = favourite[0];
            boolean currentDeleted = deleted[0];
            favourite[0] = false;
            deleted[0] = false;
            String photos = currentDeleted ? "[]" : "[{\"id\":" + quote(PHOTO_ID)
                + ",\"url\":\"/photo/" + PHOTO_ID + "/display.jpg?key=" + key
                + "\",\"thumbnailUrl\":\"/photo/" + PHOTO_ID + "/thumb.jpg?key=" + key
                + "\",\"date\":\"2025-04-03\",\"place\":\"Oslo\",\"title\":\"Fixture photo\","
                + "\"width\":4,\"height\":3,\"fav\":" + currentFavourite + "}]";
            return "{\"photos\":" + photos + ",\"loading\":false,\"error\":null}";
          }
          @Override public void favourite(String id, boolean value) throws IOException {
            if ("json-failure".equals(id)) {
              failPhotoSerialization[0] = true;
              return;
            }
            if (!PHOTO_ID.equals(id) && !"json-failure".equals(id)) throw new IOException("Photo not found.");
            favourite[0] = value;
          }
          @Override public void delete(String id) throws IOException {
            if ("json-failure".equals(id)) {
              failPhotoSerialization[0] = true;
              return;
            }
            if (!PHOTO_ID.equals(id) && !"json-failure".equals(id)) throw new IOException("Photo not found.");
            deleted[0] = true;
          }
          @Override public File image(String id, String filename) {
            if (!PHOTO_ID.equals(id)) return null;
            if ("display.jpg".equals(filename)) return display;
            if ("thumb.jpg".equals(filename)) return thumbnail;
            return null;
          }
        },
        new DashboardServer.SettingsActions() {
          @Override public String run(String action, String level) {
            if ("brightness".equals(action) && "42".equals(level)) return null;
            if ("brightness".equals(action)) return "Invalid brightness.";
            return action == null ? "Action is required." : "Unknown settings action.";
          }
          @Override public int brightness() { return 73; }
        },
        new DashboardServer.WeatherActions() {
          @Override public String state() { return weatherJson("available", "Oslo", "celsius"); }
          @Override public String refresh() { return weatherJson("loading", "Oslo", "celsius"); }
          @Override public String unit(String value) {
            if ("action-error".equals(value)) return "{\"actionError\":\"Fixture weather action failed.\"}";
            if ("state-error".equals(value)) return weatherRepositoryActionError("Fixture weather action failed.");
            return weatherJson("available", "Oslo", value);
          }
          @Override public String automaticLocation() { return weatherJson("available", "Bergen", "celsius"); }
          @Override public String places(String query) {
            if (query == null) return "{\"places\":[]}";
            return "{\"places\":[{\"id\":\"fixture-place\",\"label\":" + quote(query)
                + ",\"latitude\":59.9,\"longitude\":10.7,\"timezone\":\"Europe/Oslo\"}]}";
          }
          @Override public String selectPlace(String id) {
            if ("action-error".equals(id)) return "{\"actionError\":\"Fixture place selection failed.\"}";
            return weatherJson("available", id, "celsius");
          }
        }, 0, SESSION, IMAGE);
    server.start();
    Runtime.getRuntime().addShutdownHook(new Thread(() -> {
      server.close();
      display.delete();
      thumbnail.delete();
    }));
    System.out.println("READY " + server.port() + " " + SESSION + " " + IMAGE);
    for (String operation : DashboardServer.routeCatalog()) System.out.println("ROUTE " + operation);
    System.out.println("ENDCATALOG");
    System.out.flush();
  }

  private static String calendarState(boolean checking) {
    return "{\"revision\":4,\"configured\":true,\"hasSnapshot\":true,\"loading\":false,"
        + "\"checking\":" + checking + ",\"lastChecked\":1743670000,\"dueAt\":1743673600,\"error\":null}";
  }

  private static long parseTimestamp(String value) {
    if (value == null) throw new TodoFailure(400, "invalid_time");
    try {
      long parsed = Long.parseLong(value);
      if (parsed <= 0) throw new NumberFormatException("not positive");
      return parsed;
    } catch (NumberFormatException invalid) {
      throw new TodoFailure(400, "invalid_time");
    }
  }

  private static org.json.JSONArray todoViews(List<TodoPolicy.TaskView> tasks) throws org.json.JSONException {
    org.json.JSONArray result = new org.json.JSONArray();
    for (TodoPolicy.TaskView task : tasks) result.put(todoView(task));
    return result;
  }

  private static org.json.JSONObject todoView(TodoPolicy.TaskView view) throws org.json.JSONException {
    TodoTask task = view.task();
    return new org.json.JSONObject().put("id", task.id()).put("title", task.title())
        .put("date", task.assignedDate()).put("createdDate", task.createdDate())
        .put("createdAt", task.createdAt())
        .put("completedDate", task.completed() ? task.completedDate() : org.json.JSONObject.NULL)
        .put("completedAt", task.completed() ? task.completedAt() : org.json.JSONObject.NULL)
        .put("overdue", view.overdue()).put("overdueDays", view.overdueDays());
  }

  private static String weatherJson(String status, String label, String unit) {
    String source = "Bergen".equals(label) ? "automatic" : "manual";
    return "{\"status\":" + quote(status) + ",\"location\":{\"source\":" + quote(source)
        + ",\"label\":" + quote(label) + ",\"latitude\":59.9,\"longitude\":10.7,"
        + "\"timezone\":\"Europe/Oslo\",\"updatedAt\":1743670000},\"temperatureUnit\":" + quote(unit)
        + ",\"lastSuccess\":1743670000,\"failureCategory\":null,\"diagnostics\":null,"
        + "\"current\":{\"time\":1743670000000,\"temperature\":18.5,\"weatherCode\":2,\"conditionCode\":2,"
        + "\"precipitation\":0},\"hourly\":[{\"time\":1743673600000,"
        + "\"temperature\":19.0,\"weatherCode\":2,\"conditionCode\":2}],"
        + "\"clock\":{\"warning\":false,\"category\":null,\"lastChecked\":1743670000,"
        + "\"verification\":\"available\",\"verificationDetail\":\"Trusted time checked.\","
        + "\"recoveryReason\":null,\"automaticTimeEnabled\":true,"
        + "\"automaticTimeZoneEnabled\":true,\"secureSettingsGranted\":true,"
        + "\"wifiConnected\":true,\"timeZoneId\":\"Europe/Oslo\","
        + "\"detail\":\"HomeHQ uses the Frameo's Android time and time zone.\"}}";
  }

  private static String weatherRepositoryActionError(String message) {
    try {
      String repositoryState = "{\"loading\":false,\"checking\":false,\"status\":null,"
          + "\"searching\":false,\"updatingLocation\":false,\"temperatureUnit\":\"celsius\","
          + "\"lastSuccessAt\":1743670000,\"lastAttemptAt\":1743670000,\"error\":null,"
          + "\"unavailable\":false,\"location\":{\"source\":\"manual\",\"label\":\"Oslo\","
          + "\"latitude\":59.9,\"longitude\":10.7,\"timezone\":\"Europe/Oslo\",\"updatedAt\":1743670000},"
          + "\"snapshot\":{\"current\":{\"time\":1743670000000,\"temperature\":18.5,"
          + "\"apparentTemperature\":18.0,\"weatherCode\":2,\"isDay\":true,\"windSpeed\":3.0,\"windDirection\":180.0},"
          + "\"hourly\":[{\"time\":1743673600000,\"temperature\":19.0,\"precipitationProbability\":10,"
          + "\"weatherCode\":2,\"windSpeed\":3.0}],\"timezone\":\"Europe/Oslo\","
          + "\"timezoneAbbreviation\":\"CEST\",\"utcOffsetSeconds\":7200,\"locationLabel\":\"Oslo\","
          + "\"locationSource\":\"manual\",\"fetchedAt\":1743670000},"
          + "\"attribution\":{\"weather\":\"Weather data by Open-Meteo.com\","
          + "\"weatherUrl\":\"https://open-meteo.com/\",\"place\":\"Place data by GeoNames\","
          + "\"placeUrl\":\"https://www.geonames.org/\"}}";
      return new org.json.JSONObject(repositoryState)
          .put("actionError", message).toString();
    } catch (org.json.JSONException failure) {
      return "{\"actionError\":\"Fixture weather action failed.\"}";
    }
  }

  private static File photoFile(String name, byte[] contents) throws IOException {
    File result = File.createTempFile("homehq-http-" + name + "-", ".jpg");
    try (FileOutputStream output = new FileOutputStream(result)) {
      output.write(contents);
    }
    return result;
  }

  private static InputStream bytes(String value) {
    return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
  }

  private static String quote(String value) {
    return org.json.JSONObject.quote(value);
  }
}
