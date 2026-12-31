package com.amoah.homehq;

import com.amoah.homehq.core.QueryValueDecoder;
import com.amoah.homehq.core.Result;

import android.util.Log;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Collections;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

final class DashboardServer implements AutoCloseable {
  static final String ADDRESS = "127.0.0.1";
  static final int PORT = 8765;
  static final String HOST = ADDRESS + ":" + PORT;
  static final String ORIGIN = "http://" + HOST;

  interface Assets { InputStream open(String name) throws IOException; }
  interface CalendarActions { String read(Map<String, String> query) throws org.json.JSONException, IOException; void refresh(boolean manual) throws IOException; String state() throws org.json.JSONException, IOException; }
  interface PhotoActions { String read(String imageToken) throws org.json.JSONException, IOException; void favourite(String id, boolean value) throws IOException; void delete(String id) throws IOException; File image(String id, String filename); }
  private final Assets assets;
  private final CalendarActions calendar;
  private final PhotoActions photos;
  interface WeatherActions {
    String state();
    String refresh();
    String unit(String value);
    String automaticLocation();
    String places(String query);
    String selectPlace(String id);
  }
  private final WeatherActions weatherActions;
  interface SettingsActions {
    String run(String action, String level);
    int brightness();
  }
  private final SettingsActions settingsActions;
  private volatile ServerSocket listener;
  private final ThreadPoolExecutor requests = new ThreadPoolExecutor(
      4, 4, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(16));
  private final String sessionToken;
  private final String imageToken;
  private final int requestedPort;
  private final AtomicBoolean started = new AtomicBoolean(false);
  private volatile boolean closed;

  DashboardServer(Assets assets, CalendarActions calendar, PhotoActions photos, SettingsActions settingsActions,
      WeatherActions weatherActions, int port, String sessionToken, String imageToken) throws IOException {
    this.assets = Objects.requireNonNull(assets, "assets");
    this.calendar = Objects.requireNonNull(calendar, "calendar");
    this.photos = Objects.requireNonNull(photos, "photos");
    this.settingsActions = Objects.requireNonNull(settingsActions, "settingsActions");
    this.weatherActions = Objects.requireNonNull(weatherActions, "weatherActions");
    this.sessionToken = Objects.requireNonNull(sessionToken, "sessionToken");
    this.imageToken = Objects.requireNonNull(imageToken, "imageToken");
    this.requestedPort = port;
  }

  synchronized void start() throws IOException {
    if (closed) throw new IllegalStateException("Dashboard server is closed");
    if (!started.compareAndSet(false, true)) throw new IllegalStateException("Dashboard server already started");
    ServerSocket bound = new ServerSocket();
    try {
      bound.setReuseAddress(true);
      bound.bind(new InetSocketAddress(ADDRESS, requestedPort));
      listener = bound;
      new Thread(this::accept, "dashboard-listener").start();
    } catch (IOException failure) {
      started.set(false);
      try {
        bound.close();
      } catch (IOException closeFailure) {
        failure.addSuppressed(closeFailure);
      }
      throw failure;
    }
  }

  String token() {
    return sessionToken;
  }

  int port() {
    ServerSocket bound = listener;
    if (bound == null) throw new IllegalStateException("Dashboard server has not started");
    return bound.getLocalPort();
  }
  String imageKey() { return imageToken; }

  private void accept() {
    while (!listener.isClosed()) {
      try {
        Socket socket = listener.accept();
        try {
          requests.execute(() -> respond(socket));
        } catch (RejectedExecutionException busy) {
          socket.close();
        }
      } catch (IOException failure) {
        if (!listener.isClosed()) Log.w("HomeHQ", "Dashboard listener failed");
        return;
      }
    }
  }

  private void respond(Socket connection) {
    try (Socket socket = connection) {
      socket.setSoTimeout(2500);
      InputStream input = new BufferedInputStream(socket.getInputStream());
      OutputStream output = socket.getOutputStream();
      String[] request = line(input).split(" ", -1);
      if (request.length != 3 || !request[2].equals("HTTP/1.1") || !request[1].startsWith("/")) {
        status(output, "400 Bad Request");
        return;
      }
      Map<String, String> headers = new HashMap<>();
      for (int i = 0; ; i++) {
        String header = line(input);
        if (header.isEmpty()) break;
        int colon = header.indexOf(':');
        if (i >= 40 || colon <= 0) throw new IOException("Invalid HTTP headers");
        String key = header.substring(0, colon).toLowerCase(Locale.ROOT);
        if (headers.put(key, header.substring(colon + 1).trim()) != null) {
          status(output, "400 Bad Request");
          return;
        }
      }
      if (!HOST.equals(headers.get("host"))) {
        status(output, "403 Forbidden");
        return;
      }

      URI uri = URI.create(ORIGIN + request[1]);
      String path = uri.getRawPath();
      if (path.startsWith("/api/")) {
        api(output, request[0], uri, headers);
      } else if (path.startsWith("/photo/") && request[0].equals("GET")) {
        image(output, uri, headers);
      } else if (request[0].equals("GET")) {
        asset(output, path);
      } else {
        status(output, "405 Method Not Allowed");
      }
    } catch (IOException | IllegalArgumentException ignored) {
      // Connections can end before the browser finishes sending or reading a request.
    }
  }

  private void api(OutputStream output, String method, URI uri, Map<String, String> headers)
      throws IOException {
    String origin = headers.get("origin");
    String site = headers.get("sec-fetch-site");
    String supplied = headers.get("x-home-hq-session");
    if ((origin != null && !ORIGIN.equals(origin))
        || (site != null && !"same-origin".equals(site))
        || supplied == null || !MessageDigest.isEqual(
            sessionToken.getBytes(StandardCharsets.US_ASCII), supplied.getBytes(StandardCharsets.US_ASCII))) {
      status(output, "403 Forbidden");
      return;
    }
    Result<Map<String, String>, QueryValueDecoder.Error> parsedQuery = query(uri.getRawQuery());
    if (!parsedQuery.isOk()) {
      status(output, "400 Bad Request");
      return;
    }
    Map<String, String> query = parsedQuery.value;
    String json;
    try {
      if (uri.getRawPath().equals("/api/weather") && method.equals("GET")) {
        json = weatherActions.state();
      } else if (uri.getRawPath().equals("/api/weather/refresh") && method.equals("POST")) {
        json = weatherActions.refresh();
      } else if (uri.getRawPath().equals("/api/weather/unit") && method.equals("POST")) {
        json = weatherActions.unit(query.get("value"));
      } else if (uri.getRawPath().equals("/api/weather/location/automatic") && method.equals("POST")) {
        json = weatherActions.automaticLocation();
      } else if (uri.getRawPath().equals("/api/weather/places") && method.equals("GET")) {
        json = weatherActions.places(query.get("query"));
      } else if (uri.getRawPath().equals("/api/weather/location/select") && method.equals("POST")) {
        json = weatherActions.selectPlace(query.get("id"));
      } else if (uri.getRawPath().equals("/api/calendar") && method.equals("GET")) {
        json = calendar.read(query);
      } else if (uri.getRawPath().equals("/api/calendar/refresh") && method.equals("POST")) {
        calendar.refresh("1".equals(query.get("manual")));
        json = calendar.state();
      } else if (uri.getRawPath().equals("/api/photos") && method.equals("GET")) {
        json = photos.read(imageToken);
      } else if (uri.getRawPath().equals("/api/photos/favourite") && method.equals("POST")) {
        String value = query.get("value");
        if (!"1".equals(value) && !"0".equals(value)) {
          status(output, "400 Bad Request");
          return;
        }
        try {
          photos.favourite(query.get("id"), "1".equals(value));
          json = photos.read(imageToken);
        } catch (IOException failure) {
          json = new org.json.JSONObject().put("actionError", failure.getMessage()).toString();
        }
      } else if (uri.getRawPath().equals("/api/photos/delete") && method.equals("POST")) {
        try {
          photos.delete(query.get("id"));
          json = photos.read(imageToken);
        } catch (IOException failure) {
          json = new org.json.JSONObject().put("actionError", failure.getMessage()).toString();
        }
      } else if (uri.getRawPath().equals("/api/settings/brightness") && method.equals("GET")) {
        json = new org.json.JSONObject().put("brightness", settingsActions.brightness()).toString();
      } else if (uri.getRawPath().equals("/api/settings/action") && method.equals("POST")) {
        json = new org.json.JSONObject().put("error",
            settingsActions.run(query.get("action"), query.get("level"))).toString();
      } else {
        status(output, "404 Not Found");
        return;
      }
    } catch (org.json.JSONException | IOException failure) {
      status(output, "400 Bad Request");
      return;
    } catch (android.database.SQLException failure) {
      status(output, "500 Internal Server Error");
      return;
    }
    send(output, "200 OK", "application/json; charset=utf-8", json.getBytes(StandardCharsets.UTF_8));
  }

  private void image(OutputStream output, URI uri, Map<String, String> headers) throws IOException {
    Result<Map<String, String>, QueryValueDecoder.Error> parsedQuery = query(uri.getRawQuery());
    if (!parsedQuery.isOk()) {
      status(output, "400 Bad Request");
      return;
    }
    String key = parsedQuery.value.get("key");
    String site = headers.get("sec-fetch-site");
    if (key == null || !MessageDigest.isEqual(imageToken.getBytes(StandardCharsets.US_ASCII),
        key.getBytes(StandardCharsets.US_ASCII)) || (site != null && !"same-origin".equals(site))) {
      status(output, "403 Forbidden");
      return;
    }
    String[] parts = uri.getRawPath().split("/");
    File image = parts.length == 4 ? photos.image(parts[2], parts[3]) : null;
    if (image == null) {
      status(output, "404 Not Found");
      return;
    }
    try (InputStream input = new FileInputStream(image)) {
      responseHeaders(output, "200 OK", "image/jpeg", image.length());
      byte[] buffer = new byte[8192];
      for (int count; (count = input.read(buffer)) != -1;) output.write(buffer, 0, count);
    }
  }

  private void asset(OutputStream output, String path) throws IOException {
    if (!path.matches("/[a-zA-Z0-9_./-]*") || path.contains("..") || path.contains("//")) {
      status(output, "404 Not Found");
      return;
    }
    String name = path.endsWith("/") ? path + "index.html" : path;
    byte[] data;
    try (InputStream asset = assets.open("site" + name)) {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      byte[] buffer = new byte[8192];
      int count;
      while ((count = asset.read(buffer)) != -1) bytes.write(buffer, 0, count);
      data = bytes.toByteArray();
    } catch (IOException missing) {
      status(output, "404 Not Found");
      return;
    }
    send(output, "200 OK", mimeFor(name), data);
  }

  private static String mimeFor(String name) {
    String lower = name.toLowerCase(Locale.ROOT);
    if (lower.endsWith(".html") || lower.endsWith(".htm")) return "text/html";
    if (lower.endsWith(".js") || lower.endsWith(".mjs")) return "text/javascript";
    if (lower.endsWith(".css")) return "text/css";
    if (lower.endsWith(".json")) return "application/json";
    if (lower.endsWith(".svg")) return "image/svg+xml";
    if (lower.endsWith(".png")) return "image/png";
    if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
    if (lower.endsWith(".webp")) return "image/webp";
    if (lower.endsWith(".gif")) return "image/gif";
    if (lower.endsWith(".woff2")) return "font/woff2";
    if (lower.endsWith(".txt")) return "text/plain";
    return "application/octet-stream";
  }

  private static Result<Map<String, String>, QueryValueDecoder.Error> query(String text) {
    Map<String, String> values = new HashMap<>();
    if (text == null) return Result.ok(Collections.unmodifiableMap(values));
    for (String field : text.split("&")) {
      String[] pair = field.split("=", 2);
      if (pair.length == 2) {
        Result<String, QueryValueDecoder.Error> key = QueryValueDecoder.decodePercentEncoded(pair[0]);
        Result<String, QueryValueDecoder.Error> value = QueryValueDecoder.decodePercentEncoded(pair[1]);
        if (!key.isOk()) return Result.err(key.error);
        if (!value.isOk()) return Result.err(value.error);
        values.put(key.value, value.value);
      }
    }
    return Result.ok(Collections.unmodifiableMap(values));
  }

  private static String line(InputStream input) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    while (bytes.size() < 4096) {
      int character = input.read();
      if (character == -1) break;
      if (character == '\r') {
        if (input.read() == '\n') return new String(bytes.toByteArray(), StandardCharsets.US_ASCII);
        break;
      }
      bytes.write(character);
    }
    throw new IOException("Invalid HTTP line");
  }

  private static void status(OutputStream output, String status) throws IOException {
    send(output, status, "text/plain; charset=utf-8", new byte[0]);
  }

  private static void send(OutputStream output, String status, String mime, byte[] content) throws IOException {
    responseHeaders(output, status, mime, content.length);
    output.write(content);
  }

  private static void responseHeaders(OutputStream output, String status, String mime, long length) throws IOException {
    String headers = "HTTP/1.1 " + status + "\r\nContent-Type: " + mime
        + "\r\nContent-Length: " + length
        + "\r\nCache-Control: no-store\r\nConnection: close\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\n\r\n";
    output.write(headers.getBytes(StandardCharsets.US_ASCII));
  }

  @Override
  public synchronized void close() {
    closed = true;
    ServerSocket bound = listener;
    try {
      if (bound != null) bound.close();
    } catch (IOException ignored) {
    }
    requests.shutdown();
  }
}
