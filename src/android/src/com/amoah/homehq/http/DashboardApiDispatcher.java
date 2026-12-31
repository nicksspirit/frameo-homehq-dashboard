package com.amoah.homehq.http;

import com.amoah.homehq.core.Result;

import java.io.IOException;
import java.util.Map;
import java.util.Objects;

final class DashboardApiDispatcher {
  record Response(String status, String body) {}

  private final DashboardServer.CalendarActions calendar;
  private final DashboardServer.TodoActions todo;
  private final DashboardServer.PhotoActions photos;
  private final DashboardServer.SettingsActions settings;
  private final DashboardServer.WeatherActions weather;
  private final String imageToken;

  DashboardApiDispatcher(DashboardServer.CalendarActions calendar, DashboardServer.TodoActions todo,
      DashboardServer.PhotoActions photos,
      DashboardServer.SettingsActions settings, DashboardServer.WeatherActions weather, String imageToken) {
    this.calendar = Objects.requireNonNull(calendar, "calendar");
    this.todo = Objects.requireNonNull(todo, "todo");
    this.photos = Objects.requireNonNull(photos, "photos");
    this.settings = Objects.requireNonNull(settings, "settings");
    this.weather = Objects.requireNonNull(weather, "weather");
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
      case PHOTOS: return ok(photos.read(imageToken));
      case PHOTO_FAVOURITE: return favourite(query);
      case PHOTO_DELETE: return delete(query);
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
}
