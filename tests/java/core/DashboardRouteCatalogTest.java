package com.amoah.homehq.http;

import java.util.ArrayList;
import java.util.List;

public final class DashboardRouteCatalogTest {
  public static void main(String[] arguments) {
    preservesRouteAndParameterValues();
    defaultsParameterLocationToQuery();
    makesRouteCollectionsImmutable();
    rejectsUnknownDispatcherOperations();
  }

  private static void preservesRouteAndParameterValues() {
    DashboardRouteCatalog.Route route = DashboardRouteCatalog.find(
        "GET", "/api/weather/places").value;
    DashboardRouteCatalog.Parameter parameter = route.query().get(0);

    equal("GET", route.method());
    equal("/api/weather/places", route.path());
    equal("searchWeatherPlaces", route.operationId());
    equal(DashboardRouteCatalog.Handler.WEATHER_PLACES, route.handler());
    equal("query", parameter.name());
    equal("query", parameter.location());
    equal(false, parameter.required());
    equal(List.of("400", "403", "404", "500"), route.errors());
    equal(List.of("400", "403", "404", "405"),
        DashboardRouteCatalog.IMAGE_ROUTES.get(0).errors());
    DashboardRouteCatalog.Route todoCompletion = DashboardRouteCatalog.find(
        "POST", "/api/todo/complete").value;
    equal(DashboardRouteCatalog.Handler.TODO_COMPLETE, todoCompletion.handler());
    equal(List.of("400", "403", "404", "409", "500"), todoCompletion.errors());
    DashboardRouteCatalog.Route shopping = DashboardRouteCatalog.find("GET", "/api/shopping").value;
    equal(DashboardRouteCatalog.Handler.SHOPPING_LIST, shopping.handler());
    equal(List.of("400", "403", "404", "409", "500"), shopping.errors());
    equal(DashboardRouteCatalog.Handler.SHOPPING_ADD_USUAL_TO_LIST,
        DashboardRouteCatalog.find("POST", "/api/shopping/usuals/add").value.handler());
  }

  private static void defaultsParameterLocationToQuery() {
    DashboardRouteCatalog.Parameter parameter =
        new DashboardRouteCatalog.Parameter("name", "Description", true, "String");

    equal("query", parameter.location());
  }

  private static void makesRouteCollectionsImmutable() {
    List<DashboardRouteCatalog.Parameter> query = new ArrayList<>();
    query.add(new DashboardRouteCatalog.Parameter("value", "Value.", false, "String"));
    DashboardRouteCatalog.RouteDefinition definition = new DashboardRouteCatalog.RouteDefinition(
        "POST", "/api/weather/unit", "setWeatherUnit", "Set the temperature unit",
        "WeatherMutationResult", query, "HomeHQSession");
    query.clear();

    equal(1, definition.query().size());
    expectThrows(UnsupportedOperationException.class,
        () -> definition.query().add(new DashboardRouteCatalog.Parameter("extra", "Extra.", false, "String")));
    DashboardRouteCatalog.Route route = DashboardRouteCatalog.find(
        "POST", "/api/weather/unit").value;
    expectThrows(UnsupportedOperationException.class,
        () -> DashboardRouteCatalog.ROUTES.add(route));
  }

  private static void rejectsUnknownDispatcherOperations() {
    expectThrows(IllegalArgumentException.class, () -> new DashboardRouteCatalog.Route(
        "GET", "/unknown", "unknown", "Unknown route", "Unknown",
        List.of(), List.of(), "HomeHQSession"));
  }

  private static void expectThrows(Class<? extends Throwable> type, Runnable action) {
    try {
      action.run();
    } catch (Throwable failure) {
      if (type.isInstance(failure)) return;
      throw new AssertionError("Expected " + type.getSimpleName(), failure);
    }

    throw new AssertionError("Expected " + type.getSimpleName());
  }

  private static void equal(Object expected, Object actual) {
    if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + " but got " + actual);
  }
}
