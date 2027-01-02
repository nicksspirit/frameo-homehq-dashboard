package com.amoah.homehq.http;

import com.amoah.homehq.core.Result;

import java.io.IOException;
import java.util.Map;
import java.util.Objects;

final class DashboardApiDispatcher {
  record Response(String status, String body) {}

  private final DashboardServer.CalendarActions calendar;
  private final DashboardServer.TodoActions todo;
  private final DashboardServer.ShoppingActions shopping;
  private final DashboardServer.PhotoActions photos;
  private final DashboardServer.PhotoUploadActions upload;
  private final DashboardServer.SettingsActions settings;
  private final DashboardServer.WeatherActions weather;
  private final ScriptureEndpoint scripture;
  private final String imageToken;

  DashboardApiDispatcher(DashboardServer.CalendarActions calendar, DashboardServer.TodoActions todo,
      DashboardServer.ShoppingActions shopping,
      DashboardServer.PhotoActions photos, DashboardServer.PhotoUploadActions upload,
      DashboardServer.SettingsActions settings, DashboardServer.WeatherActions weather,
      DashboardServer.Assets assets, String imageToken) {
    this.calendar = Objects.requireNonNull(calendar, "calendar");
    this.todo = Objects.requireNonNull(todo, "todo");
    this.shopping = Objects.requireNonNull(shopping, "shopping");
    this.photos = Objects.requireNonNull(photos, "photos");
    this.upload = Objects.requireNonNull(upload, "upload");
    this.settings = Objects.requireNonNull(settings, "settings");
    this.weather = Objects.requireNonNull(weather, "weather");
    this.scripture = new ScriptureEndpoint(assets);
    this.imageToken = Objects.requireNonNull(imageToken, "imageToken");
  }

  Response dispatch(String method, String path, Map<String, String> query)
      throws org.json.JSONException, IOException {
    Result<DashboardRouteCatalog.Route, DashboardRouteCatalog.Error> match =
        DashboardRouteCatalog.find(method, path);
    if (!match.isOk()) return new Response("404 Not Found", null);
    switch (match.value.handler()) {
      case WEATHER: return ok(weather.state());
      case WEATHER_REFRESH: return ok(weather.refresh());
      case WEATHER_UNIT: return ok(weather.unit(query.get("value")));
      case WEATHER_AUTOMATIC: return ok(weather.automaticLocation());
      case WEATHER_PLACES: return ok(weather.places(query.get("query")));
      case WEATHER_SELECT: return ok(weather.selectPlace(query.get("id")));
      case CALENDAR: return ok(calendar.read(query));
      case CALENDAR_REFRESH:
        calendar.refresh("1".equals(query.get("manual")));
        return ok(calendar.state());
      case SCRIPTURE_LIST: return scripture.page(query);
      case SCRIPTURE_WEEKLY: return scripture.weekly(query);
      case PHOTOS: return ok(photos.read(imageToken));
      case PHOTO_FAVOURITE: return favourite(query);
      case PHOTO_DELETE: return delete(query);
      case PHOTO_UPLOAD_START:
        return ok(upload.start());
      case PHOTO_UPLOAD_STATUS:
        return ok(upload.state());
      case PHOTO_UPLOAD_CLOSE:
        String sessionId = query.get("sessionId");
        if (sessionId == null || !sessionId.matches("[0-9a-f]{32}")) return new Response("400 Bad Request", null);
        return ok(upload.close(sessionId));
      case BRIGHTNESS:
        return ok(new org.json.JSONObject().put("brightness", settings.brightness()).toString());
      case SETTINGS_ACTION:
        return ok(new org.json.JSONObject().put("error",
            settings.run(query.get("action"), query.get("level"))).toString());
      case TODO_LIST:
        return ok(todo.list(query.get("date"), query.get("today")));
      case TODO_ADD:
        return ok(todo.add(query.get("title"), query.get("date"), query.get("createdDate"), query.get("createdAt")));
      case TODO_COMPLETE:
        return ok(todo.complete(query.get("id"), query.get("completedDate"), query.get("completedAt")));
      case TODO_DELETE:
        return ok(todo.delete(query.get("id")));
      case SHOPPING_LIST: return ok(shopping.read());
      case SHOPPING_ADD_ITEM:
        return ok(shopping.addItem(query.get("name"), query.get("category"),
            defaultValue(query.get("quantity"), "1"), query.get("storeId")));
      case SHOPPING_ADD_CATALOG:
        return ok(shopping.addCatalogItem(query.get("id"), defaultValue(query.get("quantity"), "1"),
            query.get("storeId")));
      case SHOPPING_QUANTITY: return ok(shopping.setQuantity(query.get("id"), query.get("quantity")));
      case SHOPPING_CHECK: return ok(shopping.checkOff(query.get("id")));
      case SHOPPING_CLEAR: return ok(shopping.clear());
      case SHOPPING_ADD_STORE: return ok(shopping.addStore(query.get("name")));
      case SHOPPING_RENAME_STORE: return ok(shopping.renameStore(query.get("id"), query.get("name")));
      case SHOPPING_REMOVE_STORE: return ok(shopping.removeStore(query.get("id")));
      case SHOPPING_ADD_USUAL:
        return ok(shopping.addUsual(query.get("name"), query.get("category"), query.get("preferredStoreId")));
      case SHOPPING_UPDATE_USUAL:
        return ok(shopping.updateUsual(query.get("id"), query.get("name"), query.get("category"),
            query.get("preferredStoreId")));
      case SHOPPING_REMOVE_USUAL: return ok(shopping.removeUsual(query.get("id")));
      case SHOPPING_ADD_USUAL_TO_LIST: return ok(shopping.addUsualToList(query.get("id")));
      default: return new Response("404 Not Found", null);
    }
  }

  private Response favourite(Map<String, String> query) throws org.json.JSONException {
    String value = query.get("value");
    if (!"1".equals(value) && !"0".equals(value)) return new Response("400 Bad Request", null);
    try {
      photos.favourite(query.get("id"), "1".equals(value));
      return ok(photos.read(imageToken));
    } catch (IOException failure) {
      return ok(new org.json.JSONObject().put("actionError", failure.getMessage()).toString());
    }
  }

  private Response delete(Map<String, String> query) throws org.json.JSONException {
    try {
      photos.delete(query.get("id"));
      return ok(photos.read(imageToken));
    } catch (IOException failure) {
      return ok(new org.json.JSONObject().put("actionError", failure.getMessage()).toString());
    }
  }

  private static Response ok(String body) {
    return new Response("200 OK", body);
  }

  private static String defaultValue(String value, String fallback) {
    return value == null ? fallback : value;
  }
}
