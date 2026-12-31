package com.amoah.homehq.http;

import com.amoah.homehq.core.Result;

final class DashboardRouteCatalog {
  enum Error { UNKNOWN_ROUTE }
  enum Route {
    WEATHER("GET", "/api/weather"),
    WEATHER_REFRESH("POST", "/api/weather/refresh"),
    WEATHER_UNIT("POST", "/api/weather/unit"),
    WEATHER_AUTOMATIC("POST", "/api/weather/location/automatic"),
    WEATHER_PLACES("GET", "/api/weather/places"),
    WEATHER_SELECT("POST", "/api/weather/location/select"),
    CALENDAR("GET", "/api/calendar"),
    CALENDAR_REFRESH("POST", "/api/calendar/refresh"),
    PHOTOS("GET", "/api/photos"),
    PHOTO_FAVOURITE("POST", "/api/photos/favourite"),
    PHOTO_DELETE("POST", "/api/photos/delete"),
    BRIGHTNESS("GET", "/api/settings/brightness"),
    SETTINGS_ACTION("POST", "/api/settings/action");

    final String method;
    final String path;

    Route(String method, String path) {
      this.method = method;
      this.path = path;
    }
  }

  private DashboardRouteCatalog() { }

  static Result<Route, Error> find(String method, String path) {
    for (Route route : Route.values()) {
      if (route.method.equals(method) && route.path.equals(path)) return Result.ok(route);
    }
    return Result.err(Error.UNKNOWN_ROUTE);
  }
}
