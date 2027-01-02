package com.amoah.homehq.weather;

import com.amoah.homehq.db.HomeHQDatabase;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.Objects;

public final class WeatherRepository implements AutoCloseable {
  public interface OperationCallback {
    void complete(WeatherOperation result);
  }

  public interface SearchCallback {
    void complete(JSONArray places, String error);
  }

  public interface PermissionCallback {
    void complete(boolean granted);
  }

  static final String CHECKING = "Checking weather\u2026";
  static final String INTERNET = LocationRepository.INTERNET;
  static final String UNAVAILABLE = "weather_unavailable";
  private static final long REFRESH_INTERVAL_MS = 30L * 60L * 1000L;
  private static final int MAX_RESPONSE_BYTES = 512 * 1024;
  private static final long OPERATION_TIMEOUT_SECONDS = 30;
  private static final String FORECAST_URL = "https://api.open-meteo.com/v1/forecast";

  private final Context context;
  private final HomeHQDatabase database;
  private final WeatherSource source = new WeatherSource();
  private final LocationRepository locations;
  private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
  private final Map<String, LocationRepository.Place> searchedPlaces = new ConcurrentHashMap<>();
  private final AtomicBoolean started = new AtomicBoolean(false);
  private volatile State published = new State();
  private volatile WeatherSnapshot snapshot;
  private volatile String error;
  private ScheduledFuture<?> scheduled;
  private boolean loading = true;
  private boolean active;
  private boolean requesting;
  private boolean updatingLocation;
  private boolean searching;
  private long nextRefreshElapsedAt;
  private final WeatherPolicy.RetrySchedule retries = new WeatherPolicy.RetrySchedule();
  private int generation;
  private boolean closed;
  private WeatherOperationTicket unitTicket;

  public WeatherRepository(Context context) {
    this.context = Objects.requireNonNull(context, "context").getApplicationContext();
    this.database = new HomeHQDatabase(this.context);
    this.locations = new LocationRepository(this.context);
  }

  public synchronized void start() {
    if (closed) throw new IllegalStateException("Weather repository is closed");
    if (!started.compareAndSet(false, true)) throw new IllegalStateException("Weather repository already started");
    locations.start();
    worker.execute(this::restore);
  }

  public synchronized void active(boolean value) {
    boolean resumed = value && !active;
    active = value;
    if (!value) {
      ++generation;
      requesting = false;
      updatingLocation = false;
      if (scheduled != null) scheduled.cancel(false);
      scheduled = null;
      return;
    }
    if (resumed) nextRefreshElapsedAt = 0;
    schedule();
  }

  public synchronized JSONObject state() throws JSONException {
    State state = published;
    boolean checking = requesting || loading;
    JSONObject result = new JSONObject()
        .put("loading", loading)
        .put("checking", checking)
        .put("status", checking ? CHECKING : JSONObject.NULL)
        .put("searching", searching)
        .put("updatingLocation", updatingLocation)
        .put("temperatureUnit", state.temperatureUnit)
        .put("lastSuccessAt", state.lastSuccessAt)
        .put("lastAttemptAt", state.lastAttemptAt)
        .put("error", error == null ? JSONObject.NULL : error)
        .put("unavailable", snapshot == null)
        .put("location", locationJson(state.location))
        .put("snapshot", snapshot == null ? JSONObject.NULL : snapshotJson(snapshot))
        .put("attribution", new JSONObject()
            .put("weather", "Weather data by Open-Meteo.com")
            .put("weatherUrl", "https://open-meteo.com/")
            .put("place", "Place data by GeoNames")
            .put("placeUrl", "https://www.geonames.org/"));
    if (error != null && state.failureCategory != null) {
      result.put("details", new JSONObject()
          .put("category", state.failureCategory)
          .put("message", message(state.failureCategory))
          .put("technical", state.failureDetail == null ? JSONObject.NULL : state.failureDetail));
    }
    return result;
  }

  public synchronized Status status() {
    State state = published;
    return new Status(loading || requesting, searching, updatingLocation,
        state.temperatureUnit, state.lastSuccessAt, error, state.failureCategory,
        state.failureDetail, state.location == null ? null : new LocationStatus(state.location),
        snapshot);
  }

  public synchronized void refresh(boolean manual) {
    long now = SystemClock.elapsedRealtime();
    WeatherPolicy.RefreshInput input = new WeatherPolicy.RefreshInput(
        active && !closed,
        loading,
        manual,
        nextRefreshElapsedAt,
        now,
        requesting,
        updatingLocation);
    WeatherPolicy.RefreshPlan plan = WeatherPolicy.planRefresh(input);
    if (plan.action() == WeatherPolicy.Action.SKIP) return;
    retries.beginRequest();
    requesting = true;
    snapshot = null;
    error = null;
    schedule();
    int operation = ++generation;
    long attemptAt = System.currentTimeMillis();
    worker.execute(() -> updateWeather(operation, attemptAt));
  }

  public synchronized void networkAvailable() {
    if (closed || !active || updatingLocation) return;
    boolean connectionFailed = error != null && INTERNET.equals(published.failureCategory);
    if (retries.onNetworkAvailable(loading || requesting, connectionFailed)) {
      nextRefreshElapsedAt = 0;
      schedule();
    }
  }

  public synchronized void updateLocation(OperationCallback callback) {
    if (closed || loading) {
      callback.complete(WeatherOperation.failed(WeatherOperation.Failure.BUSY,
          "Weather is busy. Try again in a moment."));
      return;
    }
    if (!LocationRepository.permitted(context)) {
      callback.complete(WeatherOperation.failed(WeatherOperation.Failure.PERMISSION,
          "Approximate location permission is needed."));
      return;
    }
    if (updatingLocation || requesting) {
      callback.complete(WeatherOperation.failed(WeatherOperation.Failure.BUSY,
          "Weather is busy. Try again in a moment."));
      return;
    }
    updatingLocation = true;
    error = null;
    schedule();
    int operation = ++generation;
    AtomicBoolean answered = new AtomicBoolean();
    Runnable timeout = () -> {
      if (!WeatherOperationPolicy.finish(answered)) return;
      synchronized (WeatherRepository.this) {
        if (operation != generation) return;
        updatingLocation = false;
        snapshot = null;
        error = "Android did not return a location.";
        recordFailure(LocationRepository.NOT_FOUND, "Location request timed out.");
        schedule();
      }
      callback.complete(WeatherOperation.failed(WeatherOperation.Failure.TIMEOUT,
          "Android did not return a location."));
    };
    worker.schedule(timeout, 25, TimeUnit.SECONDS);
    worker.execute(() -> locations.automatic((place, outcome) -> {
      if (!WeatherOperationPolicy.finish(answered)) return;
      if (place == null) {
        WeatherOperation.Failure failure = outcome.failure == LocationOutcome.Failure.TIMEOUT
            ? WeatherOperation.Failure.TIMEOUT : WeatherOperation.Failure.NOT_FOUND;
        String category = outcome.category();
        String detail = outcome.message;
        synchronized (WeatherRepository.this) {
          if (operation != generation) return;
          updatingLocation = false;
          snapshot = null;
          error = detail;
          recordFailure(category, detail);
          schedule();
        }
        callback.complete(WeatherOperation.failed(failure, detail));
        return;
      }
      worker.execute(() -> {
        String timezone = resolveLocationTimezone(place);
        String problem;
        synchronized (WeatherRepository.this) {
          if (!ownsLocationUpdate(operation)) return;
          problem = timezone == null ? "Weather service did not return the location time zone."
              : saveLocation("automatic", place.label(), place.latitude(), place.longitude(), timezone);
          updatingLocation = false;
          if (problem != null) error = problem;
          schedule();
        }
        WeatherOperation result = problem == null ? WeatherOperation.success()
            : WeatherOperation.failed(problem.equals("Could not save Frame Location. Try again.")
                ? WeatherOperation.Failure.STORAGE : WeatherOperation.Failure.UNAVAILABLE, problem);
        callback.complete(result);
        if (result.succeeded()) refresh(true);
      });
    }));
  }

  public synchronized void updateLocation(String query, SearchCallback callback) {
    if (closed || loading) {
      callback.complete(new JSONArray(), "Weather is busy. Try again in a moment.");
      return;
    }
    if (searching) {
      callback.complete(new JSONArray(), "Place search is already in progress.");
      return;
    }
    searching = true;
    worker.execute(() -> locations.search(query, (places, outcome) -> {
      JSONArray result = new JSONArray();
      for (LocationRepository.Place place : places) {
        try {
          result.put(new JSONObject().put("id", place.id()).put("label", place.label())
              .put("latitude", place.latitude()).put("longitude", place.longitude())
              .put("timezone", place.timezone()));
          searchedPlaces.put(place.id(), place);
        } catch (JSONException ignored) {
        }
      }
      synchronized (WeatherRepository.this) {
        searching = false;
        if (!outcome.succeeded()) error = outcome.message;
      }
      callback.complete(result, outcome.succeeded() ? null : outcome.message);
    }));
  }

  public synchronized void selectPlace(String id,
      OperationCallback callback) {
    if (closed || loading) {
      callback.complete(WeatherOperation.failed(WeatherOperation.Failure.BUSY,
          "Weather is busy. Try again in a moment."));
      return;
    }
    if (id == null || id.isEmpty()) {
      callback.complete(WeatherOperation.failed(WeatherOperation.Failure.MISSING_PLACE,
          "Select a place from the search results."));
      return;
    }
    if (updatingLocation || requesting) {
      callback.complete(WeatherOperation.failed(WeatherOperation.Failure.BUSY,
          "Weather is busy. Try again in a moment."));
      return;
    }
    updatingLocation = true;
    error = null;
    schedule();
    int operation = ++generation;
    AtomicBoolean answered = new AtomicBoolean();
    Runnable timeout = () -> {
      if (!WeatherOperationPolicy.finish(answered)) return;
      synchronized (WeatherRepository.this) {
        if (!ownsLocationUpdate(operation)) return;
        updatingLocation = false;
        snapshot = null;
        error = "Weather action timed out. Try again.";
        recordFailure(UNAVAILABLE, "Manual location selection timed out.");
        schedule();
      }
      callback.complete(WeatherOperation.failed(WeatherOperation.Failure.TIMEOUT,
          "Weather action timed out. Try again."));
    };
    worker.schedule(timeout, OPERATION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    worker.execute(() -> {
      LocationRepository.Place place = null;
      String timezone = null;
      WeatherOperation result = null;
      try {
        place = findPlace(id);
        if (place != null) timezone = resolveLocationTimezone(place);
      } catch (RuntimeException failure) {
        result = WeatherOperation.failed(WeatherOperation.Failure.STORAGE,
            "Could not save that place. Try again.");
      }
      synchronized (WeatherRepository.this) {
        if (result == null && (!ownsLocationUpdate(operation)
            || !WeatherOperationPolicy.finish(answered))) return;
        if (result == null) {
          if (place == null) {
            result = WeatherOperation.failed(WeatherOperation.Failure.NOT_FOUND,
                "That place is no longer available. Search again.");
          } else if (timezone == null) {
            result = WeatherOperation.failed(WeatherOperation.Failure.UNAVAILABLE,
                "Weather service did not return the location time zone.");
          } else {
            try {
              String problem = saveLocation("manual", place.label(), place.latitude(),
                  place.longitude(), timezone);
              result = problem == null ? WeatherOperation.success()
                  : WeatherOperation.failed(WeatherOperation.Failure.STORAGE, problem);
            } catch (RuntimeException failure) {
              result = WeatherOperation.failed(WeatherOperation.Failure.STORAGE,
                  "Could not save that place. Try again.");
            }
          }
        }
        updatingLocation = false;
        if (!result.succeeded()) {
          snapshot = null;
          error = result.message;
          recordFailure(UNAVAILABLE, result.message);
        }
        schedule();
      }
      callback.complete(result);
      if (result.succeeded()) refresh(true);
    });
  }

  public synchronized void setTemperatureUnit(String unit,
      OperationCallback callback) {
    String value = WeatherUnitPolicy.normalize(unit);
    if (value == null) {
      callback.complete(WeatherOperation.failed(WeatherOperation.Failure.INVALID_UNIT,
          "Choose Fahrenheit or Celsius."));
      return;
    }
    if (closed) {
      callback.complete(WeatherOperation.failed(WeatherOperation.Failure.UNAVAILABLE,
          "Weather is unavailable."));
      return;
    }
    WeatherOperationTicket ticket = new WeatherOperationTicket();
    unitTicket = ticket;
    AtomicBoolean answered = new AtomicBoolean();
    Runnable timeout = () -> {
      if (!ticket.begin() || !WeatherOperationPolicy.finish(answered)) return;
      callback.complete(WeatherOperation.failed(WeatherOperation.Failure.TIMEOUT,
          "Saving the temperature unit took too long. Try again."));
    };
    worker.schedule(timeout, OPERATION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    worker.execute(() -> {
      WeatherOperation result;
      synchronized (WeatherRepository.this) {
        if (!ticket.begin()) {
          if (WeatherOperationPolicy.finish(answered)) {
            callback.complete(WeatherOperation.failed(WeatherOperation.Failure.CANCELLED,
                "Weather action cancelled."));
          }
          return;
        }
        if (!WeatherOperationPolicy.finish(answered)) return;
        result = WeatherOperation.success();
        try {
          ContentValues values = new ContentValues();
          values.put("temperature_unit", value);
          database.getWritableDatabase().update("weather_preferences", values, "id=1", null);
          published = new State(value, published.lastSuccessAt, published.lastAttemptAt,
              published.failureCategory, published.failureDetail, published.location);
          schedule();
        } catch (RuntimeException failure) {
          result = WeatherOperation.failed(WeatherOperation.Failure.STORAGE,
              "Could not save the temperature unit.");
          error = result.message;
        }
      }
      callback.complete(result);
      if (result.succeeded()) refresh(true);
    });
  }

  public synchronized void onPermissionResult(String permission, boolean granted, PermissionCallback callback) {
    if (!LocationRepository.PERMISSION.equals(permission)) {
      callback.complete(false);
      return;
    }
    callback.complete(granted);
  }

  private void restore() {
    State state;
    synchronized (this) {
      if (closed) return;
      try {
        state = readState();
        published = state;
      } catch (RuntimeException failure) {
        loading = false;
        error = "Weather settings could not be opened.";
        schedule();
        return;
      }
      if (state.location == null) {
        loading = false;
        error = LocationRepository.permitted(context)
            ? "Frame Location is not set. Update the location." : "Location permission is needed.";
        recordFailure(LocationRepository.permitted(context)
            ? LocationRepository.NOT_FOUND : LocationRepository.PERMISSION, error);
        schedule();
        return;
      }
    }
    try {
      Location location = state.location;
      WeatherSnapshot weather = source.forecast(location, state.temperatureUnit);
      synchronized (this) {
        if (closed) return;
        publish(weather, location, System.currentTimeMillis());
        loading = false;
        schedule();
      }
    } catch (WeatherFailure failure) {
      synchronized (this) {
        if (closed) return;
        loading = false;
        error = failure.publicMessage;
        nextRefreshElapsedAt = nextFailureAttempt(failure.category);
        recordFailure(failure.category, failure.technical);
        schedule();
      }
    } catch (RuntimeException failure) {
      synchronized (this) {
        if (closed) return;
        loading = false;
        error = "Weather service unavailable.";
        recordFailure(UNAVAILABLE, failure.getClass().getSimpleName());
        schedule();
      }
    }
  }

  private void updateWeather(int operation, long attemptAt) {
    State state;
    try {
      synchronized (this) {
        if (closed || operation != generation) return;
        state = readState();
        published = state;
      }
    } catch (RuntimeException failure) {
      finishFailure(operation, new WeatherFailure(UNAVAILABLE, "Weather service unavailable.",
          failure.getClass().getSimpleName()));
      return;
    }
    if (state.location == null) {
      String category = LocationRepository.permitted(context) ? LocationRepository.NOT_FOUND
          : LocationRepository.PERMISSION;
      finishFailure(operation, new WeatherFailure(category,
          "Weather needs a Frame Location. Update the location.", "Frame Location is not set."));
      return;
    }
    try {
      WeatherSnapshot weather = source.forecast(state.location, state.temperatureUnit);
      synchronized (this) {
        if (closed || operation != generation) return;
        publish(weather, state.location, attemptAt);
      }
    } catch (WeatherFailure failure) {
      finishFailure(operation, failure);
    } catch (RuntimeException failure) {
      finishFailure(operation, new WeatherFailure(UNAVAILABLE, "Weather service unavailable.",
          failure.getClass().getSimpleName()));
    } finally {
      synchronized (this) {
        if (!closed && operation == generation) {
          requesting = false;
          schedule();
        }
      }
    }
  }

  private void finishFailure(int operation, WeatherFailure failure) {
    synchronized (this) {
      if (closed || operation != generation) return;
      snapshot = null;
      error = failure.publicMessage;
      nextRefreshElapsedAt = nextFailureAttempt(failure.category);
      recordFailure(failure.category, failure.technical);
      requesting = false;
      schedule();
    }
  }

  private synchronized void publish(WeatherSnapshot weather, Location location, long attemptAt) {
    if (closed) return;
    retries.afterSuccess();
    snapshot = weather;
    error = null;
    nextRefreshElapsedAt = SystemClock.elapsedRealtime() + REFRESH_INTERVAL_MS;
    ContentValues values = new ContentValues();
    values.put("last_success_at", attemptAt);
    values.put("last_attempt_at", attemptAt);
    values.putNull("failure_category");
    values.putNull("failure_detail");
    values.put("failure_at", 0);
    database.getWritableDatabase().update("weather_preferences", values, "id=1", null);
    published = new State(published, published.location, attemptAt, attemptAt, null, null);
  }

  private long nextFailureAttempt(String category) {
    return retries.afterFailure(INTERNET.equals(category), SystemClock.elapsedRealtime(),
        REFRESH_INTERVAL_MS);
  }

  private synchronized void recordFailure(String category, String detail) {
    ContentValues values = new ContentValues();
    values.put("last_attempt_at", System.currentTimeMillis());
    values.put("failure_category", category);
    values.put("failure_detail", detail);
    values.put("failure_at", System.currentTimeMillis());
    try {
      database.getWritableDatabase().update("weather_preferences", values, "id=1", null);
    } catch (RuntimeException ignored) {
    }
    published = new State(published, published.location, published.lastSuccessAt,
        values.getAsLong("last_attempt_at"), category, detail);
  }

  private State readState() {
    SQLiteDatabase db = database.getReadableDatabase();
    String temperatureUnit = HomeHQDatabase.FAHRENHEIT;
    long lastSuccessAt = 0;
    long lastAttemptAt = 0;
    String failureCategory = null;
    String failureDetail = null;
    Location location = null;
    try (Cursor row = db.query("weather_preferences",
        new String[]{"temperature_unit", "last_success_at", "last_attempt_at",
            "failure_category", "failure_detail"}, "id=1", null, null, null, null)) {
      if (row.moveToFirst()) {
        temperatureUnit = row.getString(0);
        lastSuccessAt = row.getLong(1);
        lastAttemptAt = row.getLong(2);
        failureCategory = row.isNull(3) ? null : row.getString(3);
        failureDetail = row.isNull(4) ? null : row.getString(4);
      }
    }
    try (Cursor row = db.query("frame_location",
        new String[]{"source", "label", "latitude", "longitude", "timezone", "updated_at"},
        "id=1", null, null, null, null)) {
      if (row.moveToFirst()) {
        location = new Location(row.getString(0), row.getString(1), row.getDouble(2),
            row.getDouble(3), row.getString(4), row.getLong(5));
      }
    }
    return new State(temperatureUnit, lastSuccessAt, lastAttemptAt, failureCategory,
        failureDetail, location);
  }

  private boolean ownsLocationUpdate(int operation) {
    return WeatherLocationPolicy.ownsUpdate(active, closed, updatingLocation, operation, generation);
  }

  private String resolveLocationTimezone(LocationRepository.Place place) {
    String timezone = place.timezone();
    if (timezone == null || timezone.isEmpty()) {
      try {
        JSONObject response = source.json(FORECAST_URL + "?latitude=" + place.latitude()
            + "&longitude=" + place.longitude() + "&timezone=auto&current=temperature_2m");
        timezone = response.optString("timezone", "");
        if (timezone.isEmpty()) return null;
      } catch (IOException | JSONException failure) {
        return null;
      }
    }
    return timezone;
  }

  private String saveLocation(String source, String label, double latitude, double longitude,
      String timezone) {
    try {
      ContentValues values = new ContentValues();
      values.put("id", 1);
      values.put("source", source);
      values.put("label", label);
      values.put("latitude", latitude);
      values.put("longitude", longitude);
      values.put("timezone", timezone);
      values.put("updated_at", System.currentTimeMillis());
      database.getWritableDatabase().insertWithOnConflict("frame_location", null, values,
          SQLiteDatabase.CONFLICT_REPLACE);
      published = new State(published,
          new Location(source, label, latitude, longitude, timezone, values.getAsLong("updated_at")),
          published.lastSuccessAt, published.lastAttemptAt, published.failureCategory,
          published.failureDetail);
      return null;
    } catch (RuntimeException failure) {
      android.util.Log.w("HomeHQ", "Could not save Frame Location", failure);
      return "Could not save Frame Location. Try again.";
    }
  }

  private LocationRepository.Place findPlace(String id) {
    return searchedPlaces.get(id);
  }

  private void schedule() {
    if (scheduled != null) scheduled.cancel(false);
    scheduled = null;
    if (closed || !active || loading) return;
    long now = SystemClock.elapsedRealtime();
    long delay = Math.max(0, nextRefreshElapsedAt - now);
    scheduled = worker.schedule(() -> refresh(false), delay, TimeUnit.MILLISECONDS);
  }

  private static Object locationJson(Location location) throws JSONException {
    if (location == null) return JSONObject.NULL;
    return new JSONObject().put("source", location.source).put("label", location.label)
        .put("latitude", location.latitude).put("longitude", location.longitude)
        .put("timezone", location.timezone).put("updatedAt", location.updatedAt);
  }

  private static JSONObject snapshotJson(WeatherSnapshot snapshot) throws JSONException {
    JSONObject current = new JSONObject()
        .put("time", snapshot.current.time)
        .put("temperature", snapshot.current.temperature)
        .put("apparentTemperature", snapshot.current.apparentTemperature)
        .put("weatherCode", snapshot.current.weatherCode)
        .put("isDay", snapshot.current.isDay)
        .put("windSpeed", snapshot.current.windSpeed)
        .put("windDirection", snapshot.current.windDirection);
    JSONArray hourly = new JSONArray();
    for (WeatherSnapshot.Hour hour : snapshot.hourly) {
      hourly.put(new JSONObject().put("time", hour.time()).put("temperature", hour.temperature())
          .put("precipitationProbability", hour.precipitationProbability())
          .put("weatherCode", hour.weatherCode()).put("windSpeed", hour.windSpeed()));
    }
    return new JSONObject().put("current", current).put("hourly", hourly)
        .put("timezone", snapshot.timezone)
        .put("timezoneAbbreviation", snapshot.timezoneAbbreviation)
        .put("utcOffsetSeconds", snapshot.utcOffsetSeconds)
        .put("locationLabel", snapshot.locationLabel)
        .put("locationSource", snapshot.locationSource).put("fetchedAt", snapshot.fetchedAt);
  }

  private static String message(String category) {
    if (LocationRepository.PERMISSION.equals(category)) return "Location permission is needed.";
    if (LocationRepository.NOT_FOUND.equals(category)) return "Frame Location could not be found.";
    if (INTERNET.equals(category)) return "No internet connection.";
    return "Weather service unavailable.";
  }

  @Override public synchronized void close() {
    closed = true;
    ++generation;
    updatingLocation = false;
    searching = false;
    if (unitTicket != null) unitTicket.cancel();
    if (scheduled != null) scheduled.cancel(false);
    worker.shutdownNow();
    locations.close();
    database.close();
  }

  private static final class State {
    final String temperatureUnit;
    final long lastSuccessAt;
    final long lastAttemptAt;
    final String failureCategory;
    final String failureDetail;
    final Location location;

    State() {
      this(HomeHQDatabase.FAHRENHEIT, 0, 0, null, null, null);
    }

    State(String temperatureUnit, long lastSuccessAt, long lastAttemptAt,
        String failureCategory, String failureDetail, Location location) {
      this.temperatureUnit = temperatureUnit;
      this.lastSuccessAt = lastSuccessAt;
      this.lastAttemptAt = lastAttemptAt;
      this.failureCategory = failureCategory;
      this.failureDetail = failureDetail;
      this.location = location;
    }

    State(State previous, Location location, long lastSuccessAt, long lastAttemptAt,
        String failureCategory, String failureDetail) {
      this(previous.temperatureUnit, lastSuccessAt, lastAttemptAt, failureCategory,
          failureDetail, location);
    }
  }

  public static final class Status {
    public final boolean checking;
    public final boolean searching;
    public final boolean updatingLocation;
    public final String temperatureUnit;
    public final long lastSuccessAt;
    public final String error;
    public final String failureCategory;
    public final String failureDetail;
    public final LocationStatus location;
    public final WeatherSnapshot snapshot;

    private Status(boolean checking, boolean searching, boolean updatingLocation,
        String temperatureUnit, long lastSuccessAt, String error, String failureCategory,
        String failureDetail, LocationStatus location, WeatherSnapshot snapshot) {
      this.checking = checking;
      this.searching = searching;
      this.updatingLocation = updatingLocation;
      this.temperatureUnit = temperatureUnit;
      this.lastSuccessAt = lastSuccessAt;
      this.error = error;
      this.failureCategory = failureCategory;
      this.failureDetail = failureDetail;
      this.location = location;
      this.snapshot = snapshot;
    }
  }

  public static final class LocationStatus {
    public final String source;
    public final String label;
    public final double latitude;
    public final double longitude;
    public final String timezone;
    public final long updatedAt;

    private LocationStatus(Location location) {
      source = location.source;
      label = location.label;
      latitude = location.latitude;
      longitude = location.longitude;
      timezone = location.timezone;
      updatedAt = location.updatedAt;
    }
  }

  private static final class Location {
    final String source;
    final String label;
    final double latitude;
    final double longitude;
    final String timezone;
    final long updatedAt;

    Location(String source, String label, double latitude, double longitude, String timezone,
        long updatedAt) {
      this.source = source;
      this.label = label;
      this.latitude = latitude;
      this.longitude = longitude;
      this.timezone = timezone;
      this.updatedAt = updatedAt;
    }
  }

  private static final class WeatherFailure extends Exception {
    final String category;
    final String publicMessage;
    final String technical;

    WeatherFailure(String category, String publicMessage, String technical) {
      super(publicMessage);
      this.category = category;
      this.publicMessage = publicMessage;
      this.technical = technical;
    }
  }

  private final class WeatherSource {
    WeatherSnapshot forecast(Location location, String temperatureUnit) throws WeatherFailure {
      try {
        boolean fahrenheit = HomeHQDatabase.FAHRENHEIT.equals(temperatureUnit);
        String url = FORECAST_URL
            + "?latitude=" + location.latitude + "&longitude=" + location.longitude
            + "&current=temperature_2m,apparent_temperature,weather_code,is_day,"
            + "wind_speed_10m,wind_direction_10m"
            + "&hourly=temperature_2m,precipitation_probability,weather_code,wind_speed_10m"
            + "&forecast_hours=12&timezone=auto&timeformat=unixtime"
            + "&temperature_unit=" + (fahrenheit ? "fahrenheit" : "celsius")
            + "&wind_speed_unit=mph&precipitation_unit=inch";
        JSONObject response = json(url);
        return validate(response, location);
      } catch (WeatherFailure failure) {
        throw failure;
      } catch (IOException failure) {
        String category = WeatherPolicy.isConnectionFailure(failure) ? INTERNET : UNAVAILABLE;
        throw new WeatherFailure(category, "Weather service unavailable.", failure.toString());
      } catch (JSONException | RuntimeException failure) {
        throw new WeatherFailure(UNAVAILABLE, "Weather service unavailable.", failure.toString());
      }
    }

    private WeatherSnapshot validate(JSONObject response, Location location)
        throws JSONException, WeatherFailure {
      String timezone = response.optString("timezone", null);
      if (timezone == null || timezone.isEmpty())
        throw invalid("Missing weather timezone");
      JSONObject current = response.getJSONObject("current");
      JSONObject hourly = response.getJSONObject("hourly");
      if (!current.has("time")) throw invalid("Missing time");
      long currentTime = current.getLong("time");
      double temperature = number(current, "temperature_2m", -150, 150);
      double apparent = number(current, "apparent_temperature", -150, 150);
      int code = (int) number(current, "weather_code", 0, 99);
      int daylight = (int) number(current, "is_day", 0, 1);
      double wind = number(current, "wind_speed_10m", 0, 500);
      int windDirection = (int) number(current, "wind_direction_10m", 0, 360);
      JSONArray times = hourly.getJSONArray("time");
      JSONArray temperatures = hourly.getJSONArray("temperature_2m");
      JSONArray probabilities = hourly.getJSONArray("precipitation_probability");
      JSONArray codes = hourly.getJSONArray("weather_code");
      JSONArray winds = hourly.getJSONArray("wind_speed_10m");
      if (times.length() < 12 || temperatures.length() < 12 || probabilities.length() < 12
          || codes.length() < 12 || winds.length() < 12)
        throw invalid("Incomplete hourly forecast");
      java.util.List<WeatherSnapshot.Hour> result = new java.util.ArrayList<>();
      for (int i = 0; i < 12; i++) {
        long time = times.getLong(i);
        double hourlyTemperature = bounded(temperatures.getDouble(i), -150, 150,
            "Hourly temperature");
        int probability = (int) bounded(probabilities.getDouble(i), 0, 100,
            "Hourly precipitation probability");
        int hourlyCode = (int) bounded(codes.getDouble(i), 0, 99, "Hourly weather code");
        double hourlyWind = bounded(winds.getDouble(i), 0, 500, "Hourly wind");
        result.add(new WeatherSnapshot.Hour(time, hourlyTemperature, probability,
            hourlyCode, hourlyWind));
      }
      WeatherSnapshot.Current currentSnapshot = new WeatherSnapshot.Current(currentTime,
          temperature, apparent, code, daylight == 1, wind, windDirection);
      com.amoah.homehq.core.Result<WeatherSnapshot, WeatherForecastPolicy.Error> projected =
          WeatherForecastPolicy.project(timezone, response.optString("timezone_abbreviation"),
              response.optInt("utc_offset_seconds"), currentSnapshot, result, location.label,
              location.source, System.currentTimeMillis());
      if (!projected.isOk()) throw invalid(projected.error.name());
      return projected.value;
    }

    JSONObject json(String url) throws IOException, JSONException {
      HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
      try {
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(10_000);
        connection.setUseCaches(false);
        connection.setRequestProperty("Accept", "application/json");
        int status = connection.getResponseCode();
        WeatherPolicy.requireSuccessfulResponse(status);
        try (InputStream input = connection.getInputStream()) {
          ByteArrayOutputStream bytes = new ByteArrayOutputStream();
          byte[] buffer = new byte[8192];
          for (int count; (count = input.read(buffer)) != -1;) {
            if (bytes.size() + count > MAX_RESPONSE_BYTES) throw new IOException("Provider response too large");
            bytes.write(buffer, 0, count);
          }
          return new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
        }
      } finally {
        connection.disconnect();
      }
    }

    private double number(JSONObject object, String name, double min, double max)
        throws JSONException, WeatherFailure {
      if (!object.has(name)) throw invalid("Missing " + name);
      return bounded(object.getDouble(name), min, max, name);
    }

    private double bounded(double value, double min, double max, String name)
        throws WeatherFailure {
      if (!Double.isFinite(value) || value < min || value > max) throw invalid("Invalid " + name);
      return value;
    }

    private WeatherFailure invalid(String detail) {
      return new WeatherFailure(UNAVAILABLE, "Weather service unavailable.", detail);
    }
  }

}
