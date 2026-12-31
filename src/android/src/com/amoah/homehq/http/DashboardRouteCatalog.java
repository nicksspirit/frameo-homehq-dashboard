package com.amoah.homehq.http;

import com.amoah.homehq.core.Result;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

final class DashboardRouteCatalog {
  enum Error { UNKNOWN_ROUTE }
  enum Handler { WEATHER, WEATHER_REFRESH, WEATHER_UNIT, WEATHER_AUTOMATIC, WEATHER_PLACES, WEATHER_SELECT,
    CALENDAR, CALENDAR_REFRESH, PHOTOS, PHOTO_FAVOURITE, PHOTO_DELETE, PHOTO_IMAGE, BRIGHTNESS, SETTINGS_ACTION, OPENAPI }

  static final class Parameter {
    final String name;
    final String description;
    final boolean required;
    final String schema;
    final String location;

    Parameter(String name, String description, boolean required, String schema) {
      this(name, description, required, schema, "query");
    }

    Parameter(String name, String description, boolean required, String schema, String location) {
      this.name = name;
      this.description = description;
      this.required = required;
      this.schema = schema;
      this.location = location;
    }
  }

  static final class Route {
    final String method;
    final String path;
    final String operationId;
    final String summary;
    final String successSchema;
    final List<Parameter> query;
    final List<String> errors;
    final String securityScheme;
    final Handler handler;

    Route(String method, String path, String operationId, String summary, String successSchema,
        List<Parameter> query, String securityScheme, String... errors) {
      this.method = method;
      this.path = path;
      this.operationId = operationId;
      this.summary = summary;
      this.successSchema = successSchema;
      this.query = Collections.unmodifiableList(query);
      this.errors = Collections.unmodifiableList(Arrays.asList(errors));
      this.securityScheme = securityScheme;
      this.handler = handlerFor(operationId);
    }
  }

  static final Parameter UNIT = new Parameter("value", "Temperature unit.", false, "TemperatureUnit");
  static final Parameter QUERY = new Parameter("query", "Place search text.", false, "String");
  static final Parameter ID = new Parameter("id", "Stable photo or place identifier.", false, "String");
  static final Parameter MANUAL = new Parameter("manual", "Set to 1 for a manual refresh.", false, "String");

  static final List<Route> ROUTES = Collections.unmodifiableList(Arrays.asList(
      route("GET", "/api/weather", "getWeather", "Read dashboard weather state", "WeatherState", 400, 403, 404, 500),
      route("POST", "/api/weather/refresh", "refreshWeather", "Request a weather refresh", "WeatherMutationResult", 400, 403, 404, 500),
      route("POST", "/api/weather/unit", "setWeatherUnit", "Set the temperature unit", "WeatherMutationResult", 400, 403, 404, 500, UNIT),
      route("POST", "/api/weather/location/automatic", "useAutomaticLocation", "Use automatic frame location", "WeatherMutationResult", 400, 403, 404, 500),
      route("GET", "/api/weather/places", "searchWeatherPlaces", "Search for weather places", "PlacesResponse", 400, 403, 404, 500, QUERY),
      route("POST", "/api/weather/location/select", "selectWeatherPlace", "Select a weather place", "WeatherMutationResult", 400, 403, 404, 500, ID),
      route("GET", "/api/calendar", "getCalendar", "Read calendar state and events", "CalendarResponse", 400, 403, 404, 500,
          new Parameter("revision", "Known calendar revision.", false, "IntegerString"),
          new Parameter("from", "Inclusive range start.", false, "DateString"),
          new Parameter("until", "Exclusive range end.", false, "DateString"),
          new Parameter("preview", "Preview range start.", false, "DateString"),
          new Parameter("previewEnd", "Preview range end.", false, "DateString")),
      route("POST", "/api/calendar/refresh", "refreshCalendar", "Request a calendar refresh", "CalendarResponse", 400, 403, 404, 500, MANUAL),
      route("GET", "/api/photos", "getPhotos", "Read photo library state", "PhotosResponse", 400, 403, 404, 500),
      route("POST", "/api/photos/favourite", "setPhotoFavourite", "Set a photo favourite", "PhotoMutationResult", 400, 403, 404, 500,
          ID, new Parameter("value", "1 to favourite or 0 to clear favourite.", true, "BooleanString")),
      route("POST", "/api/photos/delete", "deletePhoto", "Delete a photo", "PhotoMutationResult", 400, 403, 404, 500, ID),
      route("GET", "/api/settings/brightness", "getBrightness", "Read display brightness", "BrightnessResponse", 400, 403, 404, 500),
      route("POST", "/api/settings/action", "runSettingsAction", "Run a settings action", "SettingsActionResult", 400, 403, 404, 500,
          new Parameter("action", "Settings action name.", false, "String"),
          new Parameter("level", "Optional action level.", false, "IntegerString")),
      route("GET", "/openapi.json", "getOpenApiDocument", "Read the generated OpenAPI document", "OpenApiDocument", 400, 403, 404, 500)
  ));

  static final List<Route> IMAGE_ROUTES = Collections.unmodifiableList(Arrays.asList(
      new Route("GET", "/photo/{id}/display.jpg", "getPhotoDisplay", "Download a keyed display image", "JpegImage",
          Arrays.asList(new Parameter("id", "64-character lowercase hexadecimal photo identifier.", true, "PhotoId", "path"),
              new Parameter("key", "Temporary photo image access token.", true, "String")), "PhotoImageToken", "400", "403", "404", "405"),
      new Route("GET", "/photo/{id}/thumb.jpg", "getPhotoThumbnail", "Download a keyed photo thumbnail", "JpegImage",
          Arrays.asList(new Parameter("id", "64-character lowercase hexadecimal photo identifier.", true, "PhotoId", "path"),
              new Parameter("key", "Temporary photo image access token.", true, "String")), "PhotoImageToken", "400", "403", "404", "405")
  ));

  private DashboardRouteCatalog() { }

  static Result<Route, Error> find(String method, String path) {
    for (Route route : ROUTES) {
      if (route.method.equals(method) && route.path.equals(path)) return Result.ok(route);
    }
    return Result.err(Error.UNKNOWN_ROUTE);
  }

  static Result<Route, Error> findImage(String method, String path) {
    String[] parts = path.split("/");
    if (parts.length != 4 || !"photo".equals(parts[1])) return Result.err(Error.UNKNOWN_ROUTE);
    String template = "/photo/{id}/" + parts[3];
    for (Route route : IMAGE_ROUTES) {
      if (route.method.equals(method) && route.path.equals(template)) return Result.ok(route);
    }
    return Result.err(Error.UNKNOWN_ROUTE);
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
      case "getOpenApiDocument": return Handler.OPENAPI;
      case "getPhotoDisplay":
      case "getPhotoThumbnail": return Handler.PHOTO_IMAGE;
      default: throw new IllegalArgumentException("Route has no dispatcher handler: " + operationId);
    }
  }

  private static Route route(String method, String path, String operationId, String summary, String schema,
      int error400, int error403, int error404, int error500, Parameter... parameters) {
    return route(method, path, operationId, summary, schema, Arrays.asList(parameters),
        error400, error403, error404, error500);
  }

  private static Route route(String method, String path, String operationId, String summary, String schema,
      List<Parameter> parameters, int... errors) {
    String[] codes = new String[errors.length];
    for (int index = 0; index < errors.length; index++) codes[index] = String.valueOf(errors[index]);
    return new Route(method, path, operationId, summary, schema, parameters, "HomeHQSession", codes);
  }
}
