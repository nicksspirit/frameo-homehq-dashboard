package com.amoah.homehq.http;

import com.amoah.homehq.core.Result;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

final class DashboardRouteCatalog {
  enum Error { UNKNOWN_ROUTE }

  enum Handler {
    WEATHER,
    WEATHER_REFRESH,
    WEATHER_UNIT,
    WEATHER_AUTOMATIC,
    WEATHER_PLACES,
    WEATHER_SELECT,
    CALENDAR,
    CALENDAR_REFRESH,
    PHOTOS,
    PHOTO_FAVOURITE,
    PHOTO_DELETE,
    PHOTO_IMAGE,
    BRIGHTNESS,
    SETTINGS_ACTION,
    TODO_LIST,
    TODO_ADD,
    TODO_COMPLETE,
    TODO_DELETE,
    OPENAPI
  }

  record Parameter(String name, String description, boolean required, String schema, String location) {
    Parameter(String name, String description, boolean required, String schema) {
      this(name, description, required, schema, "query");
    }
  }

  record RouteDefinition(
      String method,
      String path,
      String operationId,
      String summary,
      String successSchema,
      List<Parameter> query,
      String securityScheme) {
    RouteDefinition {
      query = Collections.unmodifiableList(new ArrayList<>(query));
    }
  }

  record Route(
      String method,
      String path,
      String operationId,
      String summary,
      String successSchema,
      List<Parameter> query,
      List<String> errors,
      String securityScheme) {
    Route {
      query = Collections.unmodifiableList(new ArrayList<>(query));
      errors = Collections.unmodifiableList(new ArrayList<>(errors));
      handlerFor(operationId);
    }

    Handler handler() {
      return handlerFor(operationId);
    }
  }

  static final Parameter UNIT = new Parameter("value", "Temperature unit.", false, "TemperatureUnit");
  static final Parameter QUERY = new Parameter("query", "Place search text.", false, "String");
  static final Parameter ID = new Parameter("id", "Stable photo or place identifier.", false, "String");
  static final Parameter TODO_ID = new Parameter("id", "Stable To-do task identifier.", true, "String");
  static final Parameter MANUAL = new Parameter("manual", "Set to 1 for a manual refresh.", false, "String");
  static final Parameter TODO_DATE = new Parameter("date", "Selected checklist date.", true, "DateString");
  static final Parameter TODO_TODAY = new Parameter("today", "Current local date for overdue and expiry rules.", true, "DateString");
  static final Parameter TODO_CREATED_DATE = new Parameter("createdDate", "Local creation date.", true, "DateString");
  static final Parameter TODO_CREATED_AT = new Parameter("createdAt", "Creation time as Unix epoch milliseconds.", true, "LongString");
  static final Parameter TODO_COMPLETED_DATE = new Parameter("completedDate", "Local completion date.", true, "DateString");
  static final Parameter TODO_COMPLETED_AT = new Parameter("completedAt", "Completion time as Unix epoch milliseconds.", true, "LongString");

  static final List<Route> ROUTES = Collections.unmodifiableList(Arrays.asList(
      route(new RouteDefinition("GET", "/api/weather", "getWeather", "Read dashboard weather state",
          "WeatherState", Collections.emptyList(), "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/weather/refresh", "refreshWeather", "Request a weather refresh",
          "WeatherMutationResult", Collections.emptyList(), "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/weather/unit", "setWeatherUnit", "Set the temperature unit",
          "WeatherMutationResult", Arrays.asList(UNIT), "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/weather/location/automatic", "useAutomaticLocation",
          "Use automatic frame location", "WeatherMutationResult", Collections.emptyList(), "HomeHQSession")),
      route(new RouteDefinition("GET", "/api/weather/places", "searchWeatherPlaces", "Search for weather places",
          "PlacesResponse", Arrays.asList(QUERY), "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/weather/location/select", "selectWeatherPlace",
          "Select a weather place", "WeatherMutationResult", Arrays.asList(ID), "HomeHQSession")),
      route(new RouteDefinition("GET", "/api/calendar", "getCalendar", "Read calendar state and events",
          "CalendarResponse", Arrays.asList(
              new Parameter("revision", "Known calendar revision.", false, "IntegerString"),
              new Parameter("from", "Inclusive range start.", false, "DateString"),
              new Parameter("until", "Exclusive range end.", false, "DateString"),
              new Parameter("preview", "Preview range start.", false, "DateString"),
              new Parameter("previewEnd", "Preview range end.", false, "DateString")),
          "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/calendar/refresh", "refreshCalendar", "Request a calendar refresh",
          "CalendarResponse", Arrays.asList(MANUAL), "HomeHQSession")),
      route(new RouteDefinition("GET", "/api/photos", "getPhotos", "Read photo library state",
          "PhotosResponse", Collections.emptyList(), "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/photos/favourite", "setPhotoFavourite", "Set a photo favourite",
          "PhotoMutationResult", Arrays.asList(ID,
              new Parameter("value", "1 to favourite or 0 to clear favourite.", true, "BooleanString")),
          "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/photos/delete", "deletePhoto", "Delete a photo",
          "PhotoMutationResult", Arrays.asList(ID), "HomeHQSession")),
      route(new RouteDefinition("GET", "/api/settings/brightness", "getBrightness", "Read display brightness",
          "BrightnessResponse", Collections.emptyList(), "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/settings/action", "runSettingsAction", "Run a settings action",
          "SettingsActionResult", Arrays.asList(
              new Parameter("action", "Settings action name.", false, "String"),
              new Parameter("level", "Optional action level.", false, "IntegerString")),
          "HomeHQSession")),
      route(new RouteDefinition("GET", "/api/todo", "listTodoTasks", "Read active and completed To-do tasks",
          "TodoChecklist", Arrays.asList(TODO_DATE, TODO_TODAY), "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/todo", "addTodoTask", "Add a To-do task", "TodoMutation",
          Arrays.asList(new Parameter("title", "Task title, up to 200 characters.", true, "String"),
              TODO_DATE, TODO_CREATED_DATE, TODO_CREATED_AT), "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/todo/complete", "completeTodoTask", "Complete an active To-do task",
          "TodoMutation", Arrays.asList(TODO_ID, TODO_COMPLETED_DATE, TODO_COMPLETED_AT), "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/todo/delete", "deleteTodoTask",
          "Permanently delete an active or completed To-do task", "TodoDeleteResult", Arrays.asList(TODO_ID),
          "HomeHQSession")),
      route(new RouteDefinition("GET", "/openapi.json", "getOpenApiDocument",
          "Read the generated OpenAPI document", "OpenApiDocument", Collections.emptyList(), "HomeHQSession"))
  ));

  static final List<Route> IMAGE_ROUTES = Collections.unmodifiableList(Arrays.asList(
      route(new RouteDefinition("GET", "/photo/{id}/display.jpg", "getPhotoDisplay",
          "Download a keyed display image", "JpegImage", Arrays.asList(
              new Parameter("id", "64-character lowercase hexadecimal photo identifier.", true, "PhotoId", "path"),
              new Parameter("key", "Temporary photo image access token.", true, "String")),
          "PhotoImageToken")),
      route(new RouteDefinition("GET", "/photo/{id}/thumb.jpg", "getPhotoThumbnail",
          "Download a keyed photo thumbnail", "JpegImage", Arrays.asList(
              new Parameter("id", "64-character lowercase hexadecimal photo identifier.", true, "PhotoId", "path"),
              new Parameter("key", "Temporary photo image access token.", true, "String")),
          "PhotoImageToken"))
  ));

  private DashboardRouteCatalog() { }

  static Result<Route, Error> find(String method, String path) {
    for (Route route : ROUTES) {
      if (route.method().equals(method) && route.path().equals(path)) return Result.ok(route);
    }

    return Result.err(Error.UNKNOWN_ROUTE);
  }

  static Result<Route, Error> findImage(String method, String path) {
    String[] parts = path.split("/");
    if (parts.length != 4 || !"photo".equals(parts[1])) return Result.err(Error.UNKNOWN_ROUTE);

    String template = "/photo/{id}/" + parts[3];
    for (Route route : IMAGE_ROUTES) {
      if (route.method().equals(method) && route.path().equals(template)) return Result.ok(route);
    }

    return Result.err(Error.UNKNOWN_ROUTE);
  }

  private static Route route(RouteDefinition definition) {
    return new Route(definition.method(), definition.path(), definition.operationId(),
        definition.summary(), definition.successSchema(), definition.query(), errorsFor(definition.path()),
        definition.securityScheme());
  }

  private static List<String> errorsFor(String path) {
    int[] statuses = path.startsWith("/photo/") ? new int[] {400, 403, 404, 405}
        : "/api/todo/complete".equals(path) ? new int[] {400, 403, 404, 409, 500}
        : new int[] {400, 403, 404, 500};
    List<String> result = new ArrayList<>(statuses.length);

    for (int status : statuses) result.add(String.valueOf(status));

    return result;
  }

  private static Handler handlerFor(String operationId) {
    switch (operationId) {
      case "getWeather": return Handler.WEATHER;
      case "refreshWeather": return Handler.WEATHER_REFRESH;
      case "setWeatherUnit": return Handler.WEATHER_UNIT;
      case "useAutomaticLocation": return Handler.WEATHER_AUTOMATIC;
      case "searchWeatherPlaces": return Handler.WEATHER_PLACES;
      case "selectWeatherPlace": return Handler.WEATHER_SELECT;
      case "getCalendar": return Handler.CALENDAR;
      case "refreshCalendar": return Handler.CALENDAR_REFRESH;
      case "getPhotos": return Handler.PHOTOS;
      case "setPhotoFavourite": return Handler.PHOTO_FAVOURITE;
      case "deletePhoto": return Handler.PHOTO_DELETE;
      case "getBrightness": return Handler.BRIGHTNESS;
      case "runSettingsAction": return Handler.SETTINGS_ACTION;
      case "listTodoTasks": return Handler.TODO_LIST;
      case "addTodoTask": return Handler.TODO_ADD;
      case "completeTodoTask": return Handler.TODO_COMPLETE;
      case "deleteTodoTask": return Handler.TODO_DELETE;
      case "getOpenApiDocument": return Handler.OPENAPI;
      case "getPhotoDisplay":
      case "getPhotoThumbnail": return Handler.PHOTO_IMAGE;
      default: throw new IllegalArgumentException("Route has no dispatcher handler: " + operationId);
    }
  }
}
