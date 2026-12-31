package com.amoah.homehq.weather;

import com.amoah.homehq.core.Strings;
import com.amoah.homehq.json.JsonObjects;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.Objects;

final class LocationRepository implements AutoCloseable {
  static final String PERMISSION = "location_unavailable";
  static final String NOT_FOUND = "location_not_found";
  static final String INTERNET = "no_internet";
  private static final String GEOCODING_URL = "https://geocoding-api.open-meteo.com/v1/search";
  private static final long LOCATION_TIMEOUT_MS = 15_000;
  private static final int AUTOMATIC_CONNECT_TIMEOUT_MS = 7_000;
  private static final int AUTOMATIC_READ_TIMEOUT_MS = 8_000;
  private static final long GEOCODER_TIMEOUT_MS = 8_000;
  private static final int SEARCH_CONNECT_TIMEOUT_MS = 4_000;
  private static final int SEARCH_READ_TIMEOUT_MS = 4_000;
  private static final int SEARCH_RESULTS = 8;
  private static final int MAX_RESPONSE_BYTES = 256 * 1024;

  interface AutomaticCallback {
    void complete(Place place, LocationOutcome outcome);
  }

  interface SearchCallback {
    void complete(List<Place> places, LocationOutcome outcome);
  }

  record Place(String id, String label, double latitude, double longitude, String timezone) {
    Place {
      timezone = timezone == null ? "" : timezone;
    }
  }

  enum PlaceDecodeStatus { COMPLETE, MALFORMED_PLACE }

  record PlaceDecodeResult(List<Place> places, PlaceDecodeStatus status) {
    PlaceDecodeResult {
      places = Collections.unmodifiableList(
          new ArrayList<>(Objects.requireNonNull(places, "places")));
      status = Objects.requireNonNull(status, "status");
    }
  }

  private final Context context;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ThreadPoolExecutor geocoder = new ThreadPoolExecutor(2, 2, 0, TimeUnit.MILLISECONDS,
      new ArrayBlockingQueue<>(8), runnable -> {
        Thread thread = new Thread(runnable, "homehq-geocoder");
        thread.setDaemon(true);
        return thread;
      });
  private final AtomicBoolean started = new AtomicBoolean(false);
  private final AtomicBoolean closed = new AtomicBoolean(false);

  LocationRepository(Context context) {
    this.context = Objects.requireNonNull(context, "context").getApplicationContext();
  }

  void start() {
    if (closed.get()) throw new IllegalStateException("Location repository is closed");
    if (!started.compareAndSet(false, true)) throw new IllegalStateException("Location repository already started");
  }

  static boolean permitted(Context context) {
    return true;
  }

  void automatic(AutomaticCallback callback) {
    AtomicBoolean completed = new AtomicBoolean();
    Runnable timeout = () -> {
      if (!completed.compareAndSet(false, true) || closed.get()) return;
      callback.complete(null, LocationOutcome.failed(LocationOutcome.Failure.TIMEOUT,
          "Location lookup took too long. Try again."));
    };
    main.postDelayed(timeout, LOCATION_TIMEOUT_MS);
    geocoder.execute(() -> {
      Place place = null;
      LocationOutcome outcome;
      HttpURLConnection connection = null;
      try {
        connection = (HttpURLConnection) URI.create("https://ipwho.is/").toURL().openConnection();
        connection.setConnectTimeout(AUTOMATIC_CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(AUTOMATIC_READ_TIMEOUT_MS);
        connection.setUseCaches(false);
        connection.setRequestProperty("Accept", "application/json");
        int status = connection.getResponseCode();
        if (status != 200) throw new IOException("Location HTTP " + status);
        JSONObject result = readJson(connection);
        if (!result.optBoolean("success", true)) {
          outcome = LocationOutcome.failed(LocationOutcome.Failure.NOT_FOUND,
              result.optString("message", "Internet location was not found."));
        } else {
          double latitude = result.getDouble("latitude");
          double longitude = result.getDouble("longitude");
          JSONObject timezone = result.optJSONObject("timezone");
          String zone = timezone == null ? "" : timezone.optString("id", "");
          List<String> parts = new ArrayList<>();
          add(parts, result.optString("city", ""));
          add(parts, result.optString("region", ""));
          add(parts, result.optString("country", ""));
          String label = parts.isEmpty() ? "Approximate internet location" : Strings.join(", ", parts);
          place = new Place(id(latitude, longitude), label, latitude, longitude, zone);
          outcome = LocationOutcome.success();
        }
      } catch (IOException failure) {
        outcome = LocationOutcome.fromIOException(failure);
      } catch (org.json.JSONException | RuntimeException failure) {
        outcome = LocationOutcome.failed(LocationOutcome.Failure.INTERNET,
            "Internet location is unavailable. Check Wi-Fi or search for a place.");
      } finally {
        if (connection != null) connection.disconnect();
      }

      Place resultPlace = place;
      LocationOutcome resultOutcome = outcome;
      main.post(() -> {
        if (!completed.compareAndSet(false, true)) return;
        main.removeCallbacks(timeout);
        if (closed.get()) return;
        callback.complete(resultPlace, resultOutcome);
      });
    });
  }

  void search(String query, SearchCallback callback) {
    String text = query == null ? "" : query.trim();
    if (text.length() < 2) {
      callback.complete(new ArrayList<>(), LocationOutcome.success());
      return;
    }
    AtomicBoolean completed = new AtomicBoolean();
    LocationOutcome timeoutOutcome = LocationOutcome.failed(LocationOutcome.Failure.TIMEOUT,
        "Place search took too long. Try again.");
    Runnable timeout = () -> {
      if (completed.compareAndSet(false, true) && !closed.get()) {
        callback.complete(new ArrayList<>(), timeoutOutcome);
      }
    };
    main.postDelayed(timeout, GEOCODER_TIMEOUT_MS);
    geocoder.execute(() -> {
      List<Place> places = new ArrayList<>();
      LocationOutcome outcome = LocationOutcome.success();
      try {
        String url = GEOCODING_URL + "?name="
            + URLEncoder.encode(text, StandardCharsets.UTF_8.name())
            + "&count=" + SEARCH_RESULTS + "&language=en&format=json";
        HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
        try {
          connection.setConnectTimeout(SEARCH_CONNECT_TIMEOUT_MS);
          connection.setReadTimeout(SEARCH_READ_TIMEOUT_MS);
          connection.setUseCaches(false);
          connection.setRequestProperty("Accept", "application/json");
          int status = connection.getResponseCode();
          if (status == 400) {
            outcome = LocationOutcome.success();
          } else if (status != 200) {
            outcome = LocationOutcome.failed(LocationOutcome.Failure.INTERNET,
                "Place search service is unavailable.");
          } else {
            JSONObject response = readJson(connection);
            JSONArray results = response.optJSONArray("results");
            if (results != null) {
              PlaceDecodeResult decoded = readPlaces(results, SEARCH_RESULTS);
              places = decoded.places();
              if (decoded.status() == PlaceDecodeStatus.MALFORMED_PLACE) {
                outcome = LocationOutcome.failed(LocationOutcome.Failure.INTERNET,
                    "No internet connection.");
              }
            }
          }
        } finally {
          connection.disconnect();
        }
      } catch (IOException failure) {
        outcome = LocationOutcome.fromIOException(failure);
      } catch (RuntimeException failure) {
        outcome = LocationOutcome.failed(LocationOutcome.Failure.INTERNET,
            "No internet connection.");
      }
      List<Place> result = places;
      LocationOutcome resultOutcome = outcome;
      main.post(() -> {
        if (!completed.compareAndSet(false, true)) return;
        main.removeCallbacks(timeout);
        if (closed.get()) return;
        callback.complete(result, resultOutcome);
      });
    });
  }

  static PlaceDecodeResult readPlaces(final JSONArray results, final int limit) {
    List<Place> places = new ArrayList<>();
    for (JSONObject result : JsonObjects.iterObjects(results, limit)) {
      if (result == null || !result.has("latitude") || !result.has("longitude")) continue;

      double latitude;
      double longitude;
      String id;
      try {
        latitude = result.getDouble("latitude");
        longitude = result.getDouble("longitude");
        id = result.has("id") ? result.get("id").toString() : id(latitude, longitude);
      } catch (org.json.JSONException failure) {
        return new PlaceDecodeResult(places, PlaceDecodeStatus.MALFORMED_PLACE);
      }

      places.add(new Place(id, placeLabel(result), latitude, longitude,
          result.optString("timezone", "")));
    }

    return new PlaceDecodeResult(places, PlaceDecodeStatus.COMPLETE);
  }

  private static JSONObject readJson(HttpURLConnection connection) throws IOException {
    try (InputStream input = connection.getInputStream()) {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      byte[] buffer = new byte[8192];
      for (int count; (count = input.read(buffer)) != -1;) {
        if (bytes.size() + count > MAX_RESPONSE_BYTES)
          throw new IOException("Place response too large");
        bytes.write(buffer, 0, count);
      }
      try {
        return new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
      } catch (org.json.JSONException failure) {
        throw new IOException("Invalid place response", failure);
      }
    }
  }

  private static String placeLabel(JSONObject place) {
    List<String> parts = new ArrayList<>();
    add(parts, place.optString("name", ""));
    add(parts, place.optString("admin1", ""));
    add(parts, place.optString("country", ""));
    return parts.isEmpty() ? "Approximate location" : Strings.join(", ", parts);
  }

  private static String id(double latitude, double longitude) {
    return String.format(Locale.US, "geocoder:%.5f,%.5f", latitude, longitude);
  }

  private static void add(List<String> parts, String value) {
    if (value != null && !value.trim().isEmpty() && !parts.contains(value.trim())) parts.add(value.trim());
  }

  @Override public void close() {
    if (!closed.compareAndSet(false, true)) return;
    geocoder.shutdownNow();
    main.removeCallbacksAndMessages(null);
  }
}
