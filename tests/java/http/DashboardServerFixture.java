package com.amoah.homehq;

import com.amoah.homehq.http.DashboardServer;
import com.amoah.homehq.http.PhotoUploadServer;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Inet4Address;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.amoah.homehq.todo.TodoFailure;
import com.amoah.homehq.todo.TodoPolicy;
import com.amoah.homehq.todo.TodoTask;
import com.amoah.homehq.shopping.ShoppingFailure;
import com.amoah.homehq.shopping.ShoppingPolicy;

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
    Inet4Address uploadAddress = (Inet4Address) InetAddress.getByName("127.0.0.1");
    PhotoUploadServer upload = new PhotoUploadServer(name -> bytes("Phone upload fixture"),
        () -> new PhotoUploadServer.WifiBinding(uploadAddress, "fixture"),
        () -> true, new File(arguments[1], "upload"), (files, receivedAt, commit) -> {
          commit.publish(() -> {});
          return Collections.singletonList("photo.jpg");
        }, () -> System.nanoTime() / 1_000_000);
    DashboardServer server = new DashboardServer(
        name -> {
          if (name.equals("openapi.json")) return new java.io.FileInputStream("src/android/openapi.json");
          if (name.equals("scripture/passages.v1.json")) {
            String override = System.getenv("HOMEHQ_TEST_SCRIPTURE_ASSET");
            return new java.io.FileInputStream(override == null ? "src/scripture/passages.v1.json" : override);
          }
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
            requireTodoId(id);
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
            requireTodoId(id);
            for (int index = 0; index < todoTasks.size(); index++) {
              if (!todoTasks.get(index).id().equals(id)) continue;
              todoTasks.remove(index);
              return new org.json.JSONObject().put("deleted", true).put("id", id).toString();
            }
            throw new TodoFailure(404, "not_found");
          }
        },
        new FixtureShoppingActions(),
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
        upload, new DashboardServer.SettingsActions() {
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

  private static void requireTodoId(String id) {
    if (id == null || id.trim().isEmpty()) throw new TodoFailure(400, "invalid_input");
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

  private static final class FixtureShoppingActions implements DashboardServer.ShoppingActions {
    private final List<ShoppingPolicy.Item> catalog = new ArrayList<>();
    private final List<ShoppingPolicy.Item> active = new ArrayList<>();
    private final List<ShoppingPolicy.Store> stores = new ArrayList<>();
    private final List<ShoppingPolicy.Usual> usuals = new ArrayList<>();
    private int nextId = 1;

    @Override public String read() throws org.json.JSONException { return snapshot(); }

    @Override public String addItem(String name, String category, String quantity, String storeId)
        throws org.json.JSONException {
      int amount = quantity(quantity);
      add(name(name), category(category), amount, optional(storeId));
      return snapshot();
    }

    @Override public String addCatalogItem(String id, String quantity, String storeId)
        throws org.json.JSONException {
      ShoppingPolicy.Item entry = catalogItem(id);
      add(entry.name(), entry.category(), quantity(quantity), optional(storeId));
      return snapshot();
    }

    @Override public String setQuantity(String id, String quantity) throws org.json.JSONException {
      int index = activeIndex(id);
      ShoppingPolicy.Item item = active.get(index);
      active.set(index, new ShoppingPolicy.Item(item.id(), item.name(), item.category(), quantity(quantity), item.storeId()));
      return snapshot();
    }

    @Override public String checkOff(String id) throws org.json.JSONException {
      active.remove(activeIndex(id));
      return snapshot();
    }

    @Override public String clear() throws org.json.JSONException { active.clear(); return snapshot(); }

    @Override public String addStore(String value) throws org.json.JSONException {
      String clean = name(value);
      if (stores.stream().anyMatch(store -> store.name().equalsIgnoreCase(clean))) {
        throw new ShoppingFailure(409, "store_exists");
      }
      stores.add(new ShoppingPolicy.Store(id(), clean));
      return snapshot();
    }

    @Override public String renameStore(String id, String value) throws org.json.JSONException {
      int index = storeIndex(id);
      ShoppingPolicy.Store before = stores.get(index);
      stores.set(index, new ShoppingPolicy.Store(id, name(value)));
      return snapshot();
    }

    @Override public String removeStore(String id) throws org.json.JSONException {
      stores.remove(storeIndex(id));
      for (int i = 0; i < active.size(); i++) {
        ShoppingPolicy.Item item = active.get(i);
        if (id.equals(item.storeId())) active.set(i, new ShoppingPolicy.Item(item.id(), item.name(),
            item.category(), item.quantity(), null));
      }
      for (int i = 0; i < usuals.size(); i++) {
        ShoppingPolicy.Usual usual = usuals.get(i);
        if (id.equals(usual.preferredStoreId())) usuals.set(i,
            new ShoppingPolicy.Usual(usual.id(), usual.name(), usual.category(), null));
      }
      return snapshot();
    }

    @Override public String addUsual(String value, String group, String preferredStoreId) throws org.json.JSONException {
      String clean = name(value);
      String cleanGroup = category(group);
      if (usuals.stream().anyMatch(usual -> usual.name().equalsIgnoreCase(clean)
          && usual.category().equalsIgnoreCase(cleanGroup))) throw new ShoppingFailure(409, "usual_exists");
      if (preferredStoreId != null && !preferredStoreId.isEmpty()) storeIndex(preferredStoreId);
      usuals.add(new ShoppingPolicy.Usual(id(), clean, cleanGroup, optional(preferredStoreId)));
      return snapshot();
    }

    @Override public String updateUsual(String id, String value, String group, String preferredStoreId)
        throws org.json.JSONException {
      int index = usualIndex(id);
      if (preferredStoreId != null && !preferredStoreId.isEmpty()) storeIndex(preferredStoreId);
      usuals.set(index, new ShoppingPolicy.Usual(id, name(value), category(group), optional(preferredStoreId)));
      return snapshot();
    }

    @Override public String removeUsual(String id) throws org.json.JSONException {
      usuals.remove(usualIndex(id));
      return snapshot();
    }

    @Override public String addUsualToList(String id) throws org.json.JSONException {
      ShoppingPolicy.Usual usual = usuals.get(usualIndex(id));
      add(usual.name(), usual.category(), 1, usual.preferredStoreId());
      return snapshot();
    }

    private void add(String value, String group, int amount, String storeId) {
      if (storeId != null) storeIndex(storeId);
      ShoppingPolicy.Item match = catalog.stream().filter(item -> item.name().equalsIgnoreCase(value)
          && item.category().equalsIgnoreCase(group)).findFirst().orElse(null);
      if (match == null) {
        match = new ShoppingPolicy.Item(id(), value, group, 1, null);
        catalog.add(match);
      }
      for (int index = 0; index < active.size(); index++) {
        ShoppingPolicy.Item current = active.get(index);
        if (!current.id().equals(match.id())) continue;
        com.amoah.homehq.core.Result<ShoppingPolicy.AddItemPlan, ShoppingPolicy.Error> planned =
            ShoppingPolicy.planAddItem(current.quantity(), amount, current.storeId(), storeId);
        if (!planned.isOk()) throw new ShoppingFailure(400, "invalid_quantity");
        active.set(index, new ShoppingPolicy.Item(current.id(), current.name(), current.category(),
            planned.value.quantity(), planned.value.storeId()));
        return;
      }
      active.add(new ShoppingPolicy.Item(match.id(), match.name(), match.category(), amount, storeId));
    }

    private String snapshot() throws org.json.JSONException {
      org.json.JSONArray activeJson = new org.json.JSONArray();
      org.json.JSONArray recyclableJson = new org.json.JSONArray();
      for (ShoppingPolicy.Item item : active) activeJson.put(new org.json.JSONObject().put("id", item.id())
          .put("name", item.name()).put("category", item.category()).put("quantity", item.quantity())
          .put("storeId", item.storeId() == null ? org.json.JSONObject.NULL : item.storeId()));
      for (ShoppingPolicy.Item item : catalog) {
        if (active.stream().anyMatch(current -> current.id().equals(item.id()))) continue;
        recyclableJson.put(new org.json.JSONObject().put("id", item.id()).put("name", item.name())
            .put("category", item.category()));
      }
      org.json.JSONArray storesJson = new org.json.JSONArray();
      for (ShoppingPolicy.Store store : stores) storesJson.put(new org.json.JSONObject().put("id", store.id())
          .put("name", store.name()));
      org.json.JSONArray usualsJson = new org.json.JSONArray();
      for (ShoppingPolicy.Usual usual : usuals) usualsJson.put(new org.json.JSONObject().put("id", usual.id())
          .put("name", usual.name()).put("category", usual.category())
          .put("preferredStoreId", usual.preferredStoreId() == null ? org.json.JSONObject.NULL : usual.preferredStoreId()));
      return new org.json.JSONObject().put("items", activeJson).put("recyclable", recyclableJson)
          .put("stores", storesJson).put("usuals", usualsJson).toString();
    }

    private ShoppingPolicy.Item catalogItem(String id) {
      return catalog.stream().filter(item -> item.id().equals(id)).findFirst().orElseThrow(this::missing);
    }
    private int activeIndex(String id) {
      for (int i = 0; i < active.size(); i++) if (active.get(i).id().equals(id)) return i;
      throw missing();
    }
    private int storeIndex(String id) {
      for (int i = 0; i < stores.size(); i++) if (stores.get(i).id().equals(id)) return i;
      throw new ShoppingFailure(404, "store_not_found");
    }
    private int usualIndex(String id) {
      for (int i = 0; i < usuals.size(); i++) if (usuals.get(i).id().equals(id)) return i;
      throw missing();
    }
    private ShoppingFailure missing() { return new ShoppingFailure(404, "not_found"); }
    private String id() { return "shopping-" + nextId++; }
    private int quantity(String value) {
      try {
        int parsed = Integer.parseInt(value);
        if (parsed < 1 || parsed > 999) throw new NumberFormatException();
        return parsed;
      } catch (RuntimeException invalid) { throw new ShoppingFailure(400, "invalid_quantity"); }
    }
    private String name(String value) {
      if (value == null || value.trim().isEmpty() || value.trim().length() > 100) {
        throw new ShoppingFailure(400, "invalid_name");
      }
      return value.trim();
    }
    private String category(String value) {
      if (value == null || value.trim().isEmpty() || value.trim().length() > 60) {
        throw new ShoppingFailure(400, "invalid_category");
      }
      return value.trim();
    }
    private String optional(String value) { return value == null || value.isEmpty() ? null : value; }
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
