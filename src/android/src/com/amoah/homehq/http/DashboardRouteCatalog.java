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
    SCRIPTURE_LIST,
    SCRIPTURE_WEEKLY,
    PHOTOS,
    PHOTO_FAVOURITE,
    PHOTO_DELETE,
    PHOTO_UPLOAD_START,
    PHOTO_UPLOAD_STATUS,
    PHOTO_UPLOAD_CLOSE,
    PHOTO_IMAGE,
    BRIGHTNESS,
    SETTINGS_ACTION,
    TODO_LIST,
    TODO_ADD,
    TODO_COMPLETE,
    TODO_DELETE,
    SHOPPING_LIST,
    SHOPPING_ADD_ITEM,
    SHOPPING_ADD_CATALOG,
    SHOPPING_QUANTITY,
    SHOPPING_CHECK,
    SHOPPING_CLEAR,
    SHOPPING_ADD_STORE,
    SHOPPING_RENAME_STORE,
    SHOPPING_REMOVE_STORE,
    SHOPPING_ADD_USUAL,
    SHOPPING_UPDATE_USUAL,
    SHOPPING_REMOVE_USUAL,
    SHOPPING_ADD_USUAL_TO_LIST,
    OPENAPI
  }

  enum PhoneUpload {
    PAGE("GET", "/upload", true),
    SCRIPT("GET", "/photo-upload/upload.js", false),
    STYLE("GET", "/photo-upload/upload.css", false),
    STATUS("GET", "/upload/status", true),
    BATCH("POST", "/upload/batch", true);

    final String method;
    final String path;
    final boolean requiresToken;

    PhoneUpload(String method, String path, boolean requiresToken) {
      this.method = method;
      this.path = path;
      this.requiresToken = requiresToken;
    }

    static PhoneUpload find(String method, String path) {
      for (PhoneUpload route : values()) {
        if (route.method.equals(method) && route.path.equals(path)) return route;
      }
      return null;
    }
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
  static final Parameter SHOPPING_ID = new Parameter("id", "Stable Shopping item, Store, or Usual identifier.", true, "String");
  static final Parameter SHOPPING_NAME = new Parameter("name", "Shopping item, Store, or Usual name.", true, "String");
  static final Parameter SHOPPING_CATEGORY = new Parameter("category", "Shopping item category.", true, "String");
  static final Parameter SHOPPING_QUANTITY = new Parameter("quantity", "Positive item quantity, from 1 through 999.", false, "IntegerString");
  static final Parameter SHOPPING_STORE = new Parameter("storeId", "Store identifier, or empty for No store.", false, "String");
  static final Parameter SHOPPING_PREFERRED_STORE = new Parameter("preferredStoreId", "Preferred Store identifier, or empty for No store.", false, "String");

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
      route(new RouteDefinition("GET", "/api/scripture", "listScripture", "List Scripture passages in collection order",
          "ScripturePage", Arrays.asList(
              new Parameter("offset", "Nonnegative decimal offset. Defaults to 0.", false, "IntegerString"),
              new Parameter("limit", "Page size from 1 through 100. Defaults to 20.", false, "IntegerString")),
          "HomeHQSession")),
      route(new RouteDefinition("GET", "/api/scripture/weekly", "getWeeklyScripture",
          "Read the passage for the current local Monday-to-Sunday week",
          "ScriptureWeekly", Collections.emptyList(), "HomeHQSession")),
      route(new RouteDefinition("GET", "/api/photos", "getPhotos", "Read photo library state",
          "PhotosResponse", Collections.emptyList(), "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/photos/favourite", "setPhotoFavourite", "Set a photo favourite",
          "PhotoMutationResult", Arrays.asList(ID,
              new Parameter("value", "1 to favourite or 0 to clear favourite.", true, "BooleanString")),
          "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/photos/delete", "deletePhoto", "Delete a photo",
          "PhotoMutationResult", Arrays.asList(ID), "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/photos/upload-session", "startPhotoUpload",
          "Start or replace a phone upload session", "PhotoUploadSession", Collections.emptyList(), "HomeHQSession")),
      route(new RouteDefinition("GET", "/api/photos/upload-session", "getPhotoUpload",
          "Read phone upload session status and photo revision", "PhotoUploadSession", Collections.emptyList(), "HomeHQSession")),
      route(new RouteDefinition("DELETE", "/api/photos/upload-session", "closePhotoUpload",
          "Close the specified phone upload session", "PhotoUploadSession", Arrays.asList(
              new Parameter("sessionId", "Identifier returned by the session start operation.", true, "String")),
          "HomeHQSession")),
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
      route(new RouteDefinition("GET", "/api/shopping", "getShopping", "Read the Shopping list and reusable entries",
          "ShoppingSnapshot", Collections.emptyList(), "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/shopping/items", "addShoppingItem", "Add an item to the active Shopping list",
          "ShoppingSnapshot", Arrays.asList(SHOPPING_NAME, SHOPPING_CATEGORY, SHOPPING_QUANTITY, SHOPPING_STORE), "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/shopping/items/catalog", "addShoppingCatalogItem", "Add a recyclable item to Shopping",
          "ShoppingSnapshot", Arrays.asList(SHOPPING_ID, SHOPPING_QUANTITY, SHOPPING_STORE), "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/shopping/items/quantity", "setShoppingQuantity", "Set an active item quantity",
          "ShoppingSnapshot", Arrays.asList(SHOPPING_ID, new Parameter("quantity", "Positive item quantity.", true, "IntegerString")), "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/shopping/items/check", "checkOffShoppingItem", "Check off and recycle an item",
          "ShoppingSnapshot", Arrays.asList(SHOPPING_ID), "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/shopping/clear", "clearShoppingList", "Clear active items into the recyclable catalog",
          "ShoppingSnapshot", Collections.emptyList(), "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/shopping/stores", "addShoppingStore", "Add a Store",
          "ShoppingSnapshot", Arrays.asList(SHOPPING_NAME), "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/shopping/stores/rename", "renameShoppingStore", "Rename a Store",
          "ShoppingSnapshot", Arrays.asList(SHOPPING_ID, SHOPPING_NAME), "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/shopping/stores/remove", "removeShoppingStore", "Remove a Store and move its items to No store",
          "ShoppingSnapshot", Arrays.asList(SHOPPING_ID), "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/shopping/usuals", "addShoppingUsual", "Add a reusable Shopping Usual",
          "ShoppingSnapshot", Arrays.asList(SHOPPING_NAME, SHOPPING_CATEGORY, SHOPPING_PREFERRED_STORE), "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/shopping/usuals/update", "updateShoppingUsual", "Update a reusable Shopping Usual",
          "ShoppingSnapshot", Arrays.asList(SHOPPING_ID, SHOPPING_NAME, SHOPPING_CATEGORY, SHOPPING_PREFERRED_STORE), "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/shopping/usuals/remove", "removeShoppingUsual", "Remove a reusable Shopping Usual",
          "ShoppingSnapshot", Arrays.asList(SHOPPING_ID), "HomeHQSession")),
      route(new RouteDefinition("POST", "/api/shopping/usuals/add", "addShoppingUsualToList", "Add a Usual to the active Shopping list",
          "ShoppingSnapshot", Arrays.asList(SHOPPING_ID), "HomeHQSession")),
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
        : path.startsWith("/api/shopping") ? new int[] {400, 403, 404, 409, 500}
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
      case "listScripture": return Handler.SCRIPTURE_LIST;
      case "getWeeklyScripture": return Handler.SCRIPTURE_WEEKLY;
      case "getPhotos": return Handler.PHOTOS;
      case "setPhotoFavourite": return Handler.PHOTO_FAVOURITE;
      case "deletePhoto": return Handler.PHOTO_DELETE;
      case "startPhotoUpload": return Handler.PHOTO_UPLOAD_START;
      case "getPhotoUpload": return Handler.PHOTO_UPLOAD_STATUS;
      case "closePhotoUpload": return Handler.PHOTO_UPLOAD_CLOSE;
      case "getBrightness": return Handler.BRIGHTNESS;
      case "runSettingsAction": return Handler.SETTINGS_ACTION;
      case "listTodoTasks": return Handler.TODO_LIST;
      case "addTodoTask": return Handler.TODO_ADD;
      case "completeTodoTask": return Handler.TODO_COMPLETE;
      case "deleteTodoTask": return Handler.TODO_DELETE;
      case "getShopping": return Handler.SHOPPING_LIST;
      case "addShoppingItem": return Handler.SHOPPING_ADD_ITEM;
      case "addShoppingCatalogItem": return Handler.SHOPPING_ADD_CATALOG;
      case "setShoppingQuantity": return Handler.SHOPPING_QUANTITY;
      case "checkOffShoppingItem": return Handler.SHOPPING_CHECK;
      case "clearShoppingList": return Handler.SHOPPING_CLEAR;
      case "addShoppingStore": return Handler.SHOPPING_ADD_STORE;
      case "renameShoppingStore": return Handler.SHOPPING_RENAME_STORE;
      case "removeShoppingStore": return Handler.SHOPPING_REMOVE_STORE;
      case "addShoppingUsual": return Handler.SHOPPING_ADD_USUAL;
      case "updateShoppingUsual": return Handler.SHOPPING_UPDATE_USUAL;
      case "removeShoppingUsual": return Handler.SHOPPING_REMOVE_USUAL;
      case "addShoppingUsualToList": return Handler.SHOPPING_ADD_USUAL_TO_LIST;
      case "getOpenApiDocument": return Handler.OPENAPI;
      case "getPhotoDisplay":
      case "getPhotoThumbnail": return Handler.PHOTO_IMAGE;
      default: throw new IllegalArgumentException("Route has no dispatcher handler: " + operationId);
    }
  }
}
