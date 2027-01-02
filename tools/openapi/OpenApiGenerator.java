package com.amoah.homehq.http;

import io.swagger.v3.core.util.Json;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import io.swagger.v3.parser.core.models.SwaggerParseResult;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.NumberSchema;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;

import java.util.Arrays;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.nio.file.Files;

public final class OpenApiGenerator {
  private OpenApiGenerator() { }

  public static void main(String[] arguments) throws Exception {
    String document = Json.pretty(openApi());
    if (arguments.length == 1 && "--catalog".equals(arguments[0])) {
      System.out.println(Json.pretty(catalog()));
      return;
    }
    if (arguments.length == 2 && "--validate".equals(arguments[0])) {
      validate(new String(Files.readAllBytes(java.nio.file.Paths.get(arguments[1])), java.nio.charset.StandardCharsets.UTF_8));
      return;
    }
    if (arguments.length != 0) throw new IllegalArgumentException("Expected no arguments or --catalog");
    System.out.print(document);
  }

  private static void validate(String document) {
    SwaggerParseResult result = new OpenAPIV3Parser().readContents(document, null, new ParseOptions());
    if (result == null || result.getOpenAPI() == null) {
      throw new IllegalStateException("Swagger Parser could not parse OpenAPI document: "
          + (result == null ? "no parser result" : result.getMessages()));
    }
    if (!"3.1.0".equals(result.getOpenAPI().getOpenapi())) {
      throw new IllegalStateException("Document must declare OpenAPI 3.1.0");
    }
    if (result.getMessages() != null && !result.getMessages().isEmpty()) {
      throw new IllegalStateException("Swagger Parser reported: " + result.getMessages());
    }
  }

  private static OpenAPI openApi() {
    Components components = new Components()
        .addSecuritySchemes("HomeHQSession", new SecurityScheme().type(SecurityScheme.Type.APIKEY)
            .in(SecurityScheme.In.HEADER).name("X-Home-HQ-Session")
            .description("Temporary dashboard session token supplied by the Android host."))
        .addSecuritySchemes("PhotoImageToken", new SecurityScheme().type(SecurityScheme.Type.APIKEY)
            .in(SecurityScheme.In.QUERY).name("key")
            .description("Temporary image token. This token is separate from the dashboard session token."));
    addSchemas(components);
    Paths paths = new Paths();
    for (DashboardRouteCatalog.Route route : DashboardRouteCatalog.ROUTES) addRoute(paths, route);
    for (DashboardRouteCatalog.Route route : DashboardRouteCatalog.IMAGE_ROUTES) addRoute(paths, route);
    return new OpenAPI().openapi("3.1.0")
        .info(new Info().title("HomeHQ Dashboard Loopback API").version("0.1.0")
            .description("Authenticated loopback contract served by HomeHQ at http://127.0.0.1:8765. "
                + "Protected operations require X-Home-HQ-Session. If Origin is present it must equal http://127.0.0.1:8765; "
                + "if Sec-Fetch-Site is present it must equal same-origin. Photo downloads use a separate key query token "
                + "and do not require Origin. Static dashboard assets are excluded. Transport errors have empty bodies; "
                + "some mutation failures return HTTP 200 with actionError or error in JSON."))
        .servers(Arrays.asList(new io.swagger.v3.oas.models.servers.Server().url("http://127.0.0.1:8765")))
        .components(components).paths(paths);
  }

  private static Map<String, Object> catalog() {
    Map<String, Object> result = new LinkedHashMap<>();

    for (DashboardRouteCatalog.Route route : DashboardRouteCatalog.ROUTES) {
      result.put(route.method() + " " + route.path(), route.operationId());
    }

    for (DashboardRouteCatalog.Route route : DashboardRouteCatalog.IMAGE_ROUTES) {
      result.put(route.method() + " " + route.path(), route.operationId());
    }

    return result;
  }

  private static void addRoute(Paths paths, DashboardRouteCatalog.Route route) {
    String path = route.path();
    String tag = path.startsWith("/photo/") ? "Photos"
        : path.startsWith("/api/") ? path.substring(5, path.indexOf('/', 5) < 0 ? path.length() : path.indexOf('/', 5))
        : "Documentation";
    Operation operation = new Operation().operationId(route.operationId()).summary(route.summary()).addTagsItem(tag);

    for (DashboardRouteCatalog.Parameter parameter : route.query()) {
      operation.addParametersItem(new Parameter().name(parameter.name()).in(parameter.location())
          .description(parameter.description()).required(parameter.required()).schema(parameterSchema(parameter.schema())));
    }

    operation.addSecurityItem(new SecurityRequirement().addList(route.securityScheme()));
    ApiResponses responses = new ApiResponses();
    responses.addApiResponse("200", response(route.successSchema()));

    for (String status : route.errors()) {
      boolean todoOutcome = path.startsWith("/api/todo")
          && ("400".equals(status) || "404".equals(status) || "409".equals(status));
      boolean shoppingOutcome = path.startsWith("/api/shopping")
          && ("400".equals(status) || "404".equals(status) || "409".equals(status));
      boolean scriptureOutcome = path.startsWith("/api/scripture")
          && ("400".equals(status) || "500".equals(status));
      responses.addApiResponse(status, scriptureOutcome ? scriptureErrorResponse()
          : todoOutcome ? todoErrorResponse()
          : shoppingOutcome ? shoppingErrorResponse() : response("EmptyError"));
    }

    operation.responses(responses);
    PathItem item = paths.get(path);
    if (item == null) item = new PathItem();
    item.operation(PathItem.HttpMethod.valueOf(route.method()), operation);
    paths.addPathItem(path, item);
  }

  private static ApiResponse response(String schema) {
    String description = "Empty HTTP error response";
    Content content = new Content();
    if ("EmptyError".equals(schema)) {
      content.addMediaType("text/plain; charset=utf-8", new MediaType().schema(ref(schema)));
    } else if ("JpegImage".equals(schema)) {
      description = "JPEG image bytes";
      content.addMediaType("image/jpeg", new MediaType().schema(ref(schema)));
    } else if ("OpenApiDocument".equals(schema)) {
      description = "Generated OpenAPI 3.1 JSON document";
      content.addMediaType("application/json", new MediaType().schema(ref(schema)));
    } else {
      description = "Successful JSON response";
      content.addMediaType("application/json; charset=utf-8", new MediaType().schema(ref(schema)));
    }
    return new ApiResponse().description(description).content(content);
  }

  private static ApiResponse todoErrorResponse() {
    Content content = new Content();
    content.addMediaType("application/json; charset=utf-8", new MediaType().schema(ref("TodoError")));
    content.addMediaType("text/plain; charset=utf-8", new MediaType().schema(ref("EmptyError")));
    return new ApiResponse().description("Invalid, missing, or conflicting To-do operation").content(content);
  }

  private static ApiResponse shoppingErrorResponse() {
    Content content = new Content();
    content.addMediaType("application/json; charset=utf-8", new MediaType().schema(ref("ShoppingError")));
    content.addMediaType("text/plain; charset=utf-8", new MediaType().schema(ref("EmptyError")));
    return new ApiResponse().description("Invalid, missing, or conflicting Shopping operation").content(content);
  }

  private static ApiResponse scriptureErrorResponse() {
    Content content = new Content();
    content.addMediaType("application/json; charset=utf-8", new MediaType().schema(ref("ScriptureError")));
    content.addMediaType("text/plain; charset=utf-8", new MediaType().schema(ref("EmptyError")));
    return new ApiResponse().description("Invalid query or unavailable Scripture collection").content(content);
  }

  private static Schema<?> parameterSchema(String schema) {
    if ("IntegerString".equals(schema)) return new StringSchema().pattern("^-?[0-9]+$");
    if ("LongString".equals(schema)) return new StringSchema().pattern("^[0-9]{1,16}$");
    if ("BooleanString".equals(schema)) return new StringSchema()._enum(Arrays.asList("0", "1"));
    if ("DateString".equals(schema)) return new StringSchema().format("date");
    if ("TemperatureUnit".equals(schema)) return new StringSchema()._enum(Arrays.asList("celsius", "fahrenheit"));
    if ("PhotoId".equals(schema)) return new StringSchema().pattern("^[a-f0-9]{64}$");
    if ("DateTimeString".equals(schema)) return new StringSchema().format("date-time");
    return new StringSchema();
  }

  private static Schema<?> ref(String name) {
    return new Schema<>().$ref("#/components/schemas/" + name);
  }

  private static void addSchemas(Components components) {
    components.addSchemas("EmptyError", new StringSchema().maxLength(0).description("The server sends zero bytes for this response."));
    components.addSchemas("JpegImage", new StringSchema().format("binary").description("JPEG image bytes."));
    components.addSchemas("OpenApiDocument", object(property("openapi", string()),
        property("info", new Schema<>().type("object")), property("paths", new Schema<>().type("object")),
        property("components", new Schema<>().type("object"))));
    components.addSchemas("WeatherLocation", required(object(property("source", string()._enum(Arrays.asList("automatic", "manual"))), property("label", string()),
        property("latitude", number()), property("longitude", number()), property("timezone", string()),
        property("updatedAt", nullableLong())), "source", "label", "latitude", "longitude", "timezone", "updatedAt"));
    components.addSchemas("CurrentWeather", object(property("time", longInteger()), property("temperature", number()),
        property("apparentTemperature", number()), property("weatherCode", integer()),
        property("conditionCode", integer()), property("isDay", bool()), property("windSpeed", number()),
        property("windDirection", number()), property("precipitation", number())));
    components.addSchemas("HourlyWeather", object(property("time", longInteger()), property("temperature", number()),
        property("precipitationProbability", number()), property("weatherCode", integer()),
        property("conditionCode", integer()), property("windSpeed", number())));
    components.addSchemas("ClockStatus", object(property("warning", bool()), property("category", nullableString()),
        property("lastChecked", nullableLong()), property("verification", string()),
        property("verificationDetail", nullableString()), property("recoveryReason", nullableString()),
        property("automaticTimeEnabled", bool()), property("automaticTimeZoneEnabled", bool()),
        property("secureSettingsGranted", bool()), property("wifiConnected", bool()),
        property("timeZoneId", string()), property("detail", nullableString())));
    components.addSchemas("WeatherState", weatherState());
    components.addSchemas("WeatherStateActionError", weatherRepositoryState(true));
    components.addSchemas("ActionError", required(closed(object(property("actionError", string()))), "actionError"));
    components.addSchemas("WeatherMutationResult", oneOf(ref("WeatherState"),
        ref("WeatherStateActionError"), ref("ActionError")));
    components.addSchemas("PlacesResponse", required(object(
        property("places", array(ref("Place"))), property("error", nullableString())), "places"));
    components.addSchemas("Place", required(object(property("id", string()), property("label", string()),
        property("latitude", number()), property("longitude", number()), property("timezone", string())),
        "id", "label", "latitude", "longitude", "timezone"));
    components.addSchemas("CalendarResponse", required(object(property("revision", longInteger()),
        property("configured", bool()), property("hasSnapshot", bool()), property("loading", bool()),
        property("checking", bool()), property("lastChecked", nullableLong()),
        property("dueAt", nullableLong()), property("error", nullableString()),
        property("rangeError", nullableString()), property("events", array(ref("CalendarEvent")))),
        "revision", "configured", "hasSnapshot", "loading", "checking", "lastChecked", "dueAt", "error"));
    components.addSchemas("CalendarEvent", required(object(property("id", string()), property("title", string()),
        property("start", oneOf(string(), longInteger())), property("end", oneOf(string(), longInteger())),
        property("allDay", bool()), property("color", nullableString()), property("location", nullableString()),
        property("notes", nullableString())), "id", "title", "start", "end", "allDay", "color", "location", "notes"));
    components.addSchemas("ScripturePassage", required(closed(object(property("id", string()),
        property("reference", string()), property("translation", string()), property("text", string()))),
        "id", "reference", "translation", "text"));
    components.addSchemas("ScripturePage", required(closed(object(property("collectionVersion", string()),
        property("total", integer()), property("offset", integer()), property("limit", integer()),
        property("nextOffset", nullable(integer())), property("passages", array(ref("ScripturePassage"))))),
        "collectionVersion", "total", "offset", "limit", "nextOffset", "passages"));
    components.addSchemas("ScriptureWeekly", required(closed(object(property("collectionVersion", string()),
        property("weekStart", string().format("date")), property("passage", ref("ScripturePassage")))),
        "collectionVersion", "weekStart", "passage"));
    ObjectSchema scriptureError = required(closed(object(property("code", string()._enum(
        Arrays.asList("invalid_query", "scripture_unavailable"))), property("message", string()))), "code", "message");
    components.addSchemas("ScriptureError", required(closed(object(property("error", scriptureError))), "error"));
    components.addSchemas("PhotosResponse", required(closed(object(property("photos", array(ref("Photo"))),
        property("loading", bool()), property("error", nullableString()))),
        "photos", "loading", "error"));
    components.addSchemas("PhotoMutationResult", oneOf(ref("PhotosResponse"), ref("ActionError")));
    components.addSchemas("PhotoUploadSession", required(closed(object(property("active", bool()),
        property("remainingSeconds", integer()), property("revision", longInteger()),
        property("sessionId", string().pattern("^[0-9a-f]{32}$")), property("url", string().format("uri")),
        property("error", string()))), "active", "remainingSeconds", "revision"));
    components.addSchemas("Photo", required(object(property("id", string()), property("url", string().format("uri-reference")),
        property("thumbnailUrl", string().format("uri-reference")), property("date", nullableString()), property("place", nullableString()),
        property("title", nullableString()), property("width", integer()), property("height", integer()), property("fav", bool())),
        "id", "url", "thumbnailUrl", "date", "place", "title", "width", "height", "fav"));
    components.addSchemas("BrightnessResponse", required(object(property("brightness", integer())), "brightness"));
    components.addSchemas("SettingsActionSuccess", new ObjectSchema().maxProperties(0));
    components.addSchemas("SettingsActionFailure", required(closed(object(property("error", string()))), "error"));
    components.addSchemas("SettingsActionResult", oneOf(ref("SettingsActionSuccess"), ref("SettingsActionFailure")));
    components.addSchemas("TodoTask", required(closed(object(property("id", string()), property("title", string()),
        property("date", string().format("date")), property("createdDate", string().format("date")),
        property("createdAt", longInteger()), property("completedDate", nullableString()),
        property("completedAt", nullableLong()), property("overdue", bool()), property("overdueDays", integer()))),
        "id", "title", "date", "createdDate", "createdAt", "completedDate", "completedAt", "overdue", "overdueDays"));
    components.addSchemas("TodoChecklist", required(
        closed(object(property("selectedDate", string().format("date")),
            property("active", array(ref("TodoTask"))), property("completed", array(ref("TodoTask"))))),
        "selectedDate", "active", "completed"));
    components.addSchemas("TodoMutation", required(closed(object(property("task", ref("TodoTask")))), "task"));
    components.addSchemas("TodoDeleteResult", required(closed(object(property("deleted", bool()),
        property("id", string()))), "deleted", "id"));
    components.addSchemas("TodoError", required(
        closed(object(property("error", string()._enum(Arrays.asList(
            "invalid_input", "invalid_title", "invalid_date", "invalid_time", "not_found", "already_completed"))))),
        "error"));
    components.addSchemas("ShoppingCatalogItem", required(closed(object(property("id", string()),
        property("name", string()), property("category", string()))), "id", "name", "category"));
    components.addSchemas("ShoppingItem", required(closed(object(property("id", string()), property("name", string()),
        property("category", string()), property("quantity", integer().minimum(BigDecimal.ONE).maximum(BigDecimal.valueOf(999))),
        property("storeId", nullableString()))), "id", "name", "category", "quantity", "storeId"));
    components.addSchemas("ShoppingStore", required(closed(object(property("id", string()), property("name", string()))),
        "id", "name"));
    components.addSchemas("ShoppingUsual", required(closed(object(property("id", string()), property("name", string()),
        property("category", string()), property("preferredStoreId", nullableString()))),
        "id", "name", "category", "preferredStoreId"));
    components.addSchemas("ShoppingSnapshot", required(closed(object(property("items", array(ref("ShoppingItem"))),
        property("recyclable", array(ref("ShoppingCatalogItem"))), property("stores", array(ref("ShoppingStore"))),
        property("usuals", array(ref("ShoppingUsual"))))), "items", "recyclable", "stores", "usuals"));
    components.addSchemas("ShoppingError", required(closed(object(property("error", string()._enum(Arrays.asList(
        "invalid_name", "invalid_category", "invalid_quantity", "invalid_store", "invalid_id", "not_found",
        "store_not_found", "store_exists", "usual_exists"))))), "error"));
  }

  private static ObjectSchema weatherState() {
    return weatherState(false);
  }

  private static ObjectSchema weatherState(boolean actionError) {
    ObjectSchema schema = closed(object(property("status", string()._enum(Arrays.asList("available", "loading", "unavailable"))),
        property("location", nullable(ref("WeatherLocation"))), property("temperatureUnit", string()),
        property("lastSuccess", nullableLong()), property("failureCategory", nullableString()),
        property("diagnostics", nullableString()), property("current", nullable(ref("CurrentWeather"))),
        property("hourly", array(ref("HourlyWeather"))), property("clock", ref("ClockStatus"))));
    if (actionError) schema.addProperties("actionError", string());
    return required(schema, actionError ? new String[]{"status", "temperatureUnit", "hourly", "actionError"}
        : new String[]{"status", "temperatureUnit", "hourly"});
  }

  private static ObjectSchema weatherRepositoryState(boolean actionError) {
    ObjectSchema details = required(closed(object(property("category", string()), property("message", string()),
        property("technical", nullableString()))), "category", "message", "technical");
    ObjectSchema attribution = required(closed(object(property("weather", string()), property("weatherUrl", string()),
        property("place", string()), property("placeUrl", string()))), "weather", "weatherUrl", "place", "placeUrl");
    ObjectSchema snapshotCurrent = required(closed(object(property("time", longInteger()),
        property("temperature", number()), property("apparentTemperature", number()),
        property("weatherCode", integer()), property("isDay", bool()), property("windSpeed", number()),
        property("windDirection", number()))), "time", "temperature", "apparentTemperature", "weatherCode",
        "isDay", "windSpeed", "windDirection");
    ObjectSchema snapshotHour = required(closed(object(property("time", longInteger()), property("temperature", number()),
        property("precipitationProbability", number()), property("weatherCode", integer()), property("windSpeed", number()))),
        "time", "temperature", "precipitationProbability", "weatherCode", "windSpeed");
    ObjectSchema snapshot = required(closed(object(property("current", snapshotCurrent),
        property("hourly", array(snapshotHour)), property("timezone", string()), property("timezoneAbbreviation", string()),
        property("utcOffsetSeconds", integer()), property("locationLabel", string()),
        property("locationSource", string()), property("fetchedAt", longInteger()))), "current", "hourly", "timezone",
        "timezoneAbbreviation", "utcOffsetSeconds", "locationLabel", "locationSource", "fetchedAt");
    ObjectSchema schema = closed(object(property("loading", bool()), property("checking", bool()),
        property("status", nullableString()), property("searching", bool()), property("updatingLocation", bool()),
        property("temperatureUnit", string()), property("lastSuccessAt", longInteger()), property("lastAttemptAt", longInteger()),
        property("error", nullableString()), property("unavailable", bool()), property("location", nullable(ref("WeatherLocation"))),
        property("snapshot", nullable(snapshot)), property("attribution", attribution), property("details", nullable(details))));
    if (actionError) schema.addProperties("actionError", string());
    ObjectSchema result = required(schema, "loading", "checking", "status", "searching", "updatingLocation",
        "temperatureUnit", "lastSuccessAt", "lastAttemptAt", "error", "unavailable", "location", "snapshot", "attribution");
    if (actionError) result.addRequiredItem("actionError");
    return result;
  }

  private static ObjectSchema object(Map.Entry<String, Schema<?>>... properties) {
    ObjectSchema schema = new ObjectSchema();
    for (Map.Entry<String, Schema<?>> property : properties) schema.addProperties(property.getKey(), property.getValue());
    return schema;
  }

  private static ObjectSchema required(ObjectSchema schema, String... names) {
    for (String name : names) schema.addRequiredItem(name);
    return schema;
  }

  private static ObjectSchema closed(ObjectSchema schema) {
    schema.additionalProperties(false);
    return schema;
  }

  private static Map.Entry<String, Schema<?>> property(String name, Schema<?> schema) {
    return new java.util.AbstractMap.SimpleImmutableEntry<>(name, schema);
  }

  private static Schema<?> array(Schema<?> items) { return new ArraySchema().items(items); }
  private static StringSchema string() { return new StringSchema(); }
  private static Schema<?> nullableString() { return oneOf(string(), new Schema<>().type("null")); }
  private static Schema<?> nullableLong() { return oneOf(longInteger(), new Schema<>().type("null")); }
  private static Schema<?> longInteger() { return new IntegerSchema().format("int64"); }
  private static Schema<?> nullable(Schema<?> schema) { return oneOf(schema, new Schema<>().type("null")); }
  private static Schema<?> oneOf(Schema<?>... schemas) { return new Schema<>().oneOf(Arrays.asList(schemas)); }
  private static Schema<?> number() { return new NumberSchema(); }
  private static Schema<?> integer() { return new IntegerSchema(); }
  private static Schema<?> bool() { return new Schema<>().type("boolean"); }
}
