package com.amoah.homehq;

import android.content.res.AssetManager;
import android.util.Log;
import org.json.JSONException;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

final class DashboardServer implements AutoCloseable {
  static final String ADDRESS = "127.0.0.1";
  static final int PORT = 8765;
  static final String HOST = ADDRESS + ":" + PORT;
  static final String ORIGIN = "http://" + HOST;

  private final AssetManager assets;
  private final CalendarRepository calendar;
  private final PhotoRepository photos;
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
  private final ServerSocket listener = new ServerSocket();
  private final ThreadPoolExecutor requests = new ThreadPoolExecutor(
      4, 4, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(16));
  private final String sessionToken;
  private final String imageToken;

  DashboardServer(AssetManager assets, CalendarRepository calendar, PhotoRepository photos, SettingsActions settingsActions, WeatherActions weatherActions) throws IOException {
    this.assets = assets;
    this.calendar = calendar;
    this.photos = photos;
    this.settingsActions = settingsActions;
    this.weatherActions = weatherActions;
    sessionToken = randomToken();
    imageToken = randomToken();
    try {
      listener.setReuseAddress(true);
      listener.bind(new InetSocketAddress(InetAddress.getByName(ADDRESS), PORT));
    } catch (IOException failure) {
      close();
      throw failure;
    }
    new Thread(this::accept, "dashboard-listener").start();
  }

  private static String randomToken() {
    byte[] random = new byte[32];
    new SecureRandom().nextBytes(random);
    return android.util.Base64.encodeToString(random,
        android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
  }

  String token() {
    return sessionToken;
  }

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
        if (!listener.isClosed()) Log.w(MainActivity.TAG, "Dashboard listener failed");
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
    Map<String, String> query = query(uri.getRawQuery());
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
        json = calendar.read(query).toString();
      } else if (uri.getRawPath().equals("/api/calendar/refresh") && method.equals("POST")) {
        calendar.refresh("1".equals(query.get("manual")), false);
        json = calendar.state().toString();
      } else if (uri.getRawPath().equals("/api/photos") && method.equals("GET")) {
        json = photos.read(imageToken).toString();
      } else if (uri.getRawPath().equals("/api/photos/favourite") && method.equals("POST")) {
        String value = query.get("value");
        if (!"1".equals(value) && !"0".equals(value)) {
          status(output, "400 Bad Request");
          return;
        }
        try {
          photos.favourite(query.get("id"), "1".equals(value));
          json = photos.read(imageToken).toString();
        } catch (IOException failure) {
          json = new org.json.JSONObject().put("actionError", failure.getMessage()).toString();
        }
      } else if (uri.getRawPath().equals("/api/photos/delete") && method.equals("POST")) {
        try {
          photos.delete(query.get("id"));
          json = photos.read(imageToken).toString();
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
    } catch (JSONException | IOException failure) {
      status(output, "400 Bad Request");
      return;
    } catch (android.database.SQLException failure) {
      status(output, "500 Internal Server Error");
      return;
    }
    send(output, "200 OK", "application/json; charset=utf-8", json.getBytes(StandardCharsets.UTF_8));
  }

  private void image(OutputStream output, URI uri, Map<String, String> headers) throws IOException {
    String key = query(uri.getRawQuery()).get("key");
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
    send(output, "200 OK", MainActivity.mimeFor(name), data);
  }

  private static Map<String, String> query(String text) {
    Map<String, String> values = new HashMap<>();
    if (text == null) return values;
    for (String field : text.split("&")) {
      String[] pair = field.split("=", 2);
      if (pair.length == 2) values.put(pair[0], pair[1]);
    }
    return values;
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
  public void close() {
    try {
      listener.close();
    } catch (IOException ignored) {
    }
    requests.shutdown();
  }
}
