package com.amoah.homehq.http;

import com.amoah.homehq.core.QueryValueDecoder;
import com.amoah.homehq.core.Result;
import com.amoah.homehq.todo.TodoFailure;
import com.amoah.homehq.shopping.ShoppingFailure;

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
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public final class DashboardServer implements AutoCloseable {
  public static final String ADDRESS = "127.0.0.1";
  public static final int PORT = 8765;
  public static final String HOST = ADDRESS + ":" + PORT;
  public static final String ORIGIN = "http://" + HOST;

  public interface Assets { InputStream open(String name) throws IOException; }
  public interface CalendarActions { String read(Map<String, String> query) throws org.json.JSONException, IOException; void refresh(boolean manual) throws IOException; String state() throws org.json.JSONException, IOException; }
  public interface TodoActions {
    String list(String selectedDate, String today) throws org.json.JSONException;
    String add(String title, String assignedDate, String createdDate, String createdAt) throws org.json.JSONException;
    String complete(String id, String completedDate, String completedAt) throws org.json.JSONException;
    String delete(String id) throws org.json.JSONException;
  }
  public interface ShoppingActions {
    String read() throws org.json.JSONException;
    String addItem(String name, String category, String quantity, String storeId) throws org.json.JSONException;
    String addCatalogItem(String id, String quantity, String storeId) throws org.json.JSONException;
    String setQuantity(String id, String quantity) throws org.json.JSONException;
    String checkOff(String id) throws org.json.JSONException;
    String clear() throws org.json.JSONException;
    String addStore(String name) throws org.json.JSONException;
    String renameStore(String id, String name) throws org.json.JSONException;
    String removeStore(String id) throws org.json.JSONException;
    String addUsual(String name, String category, String preferredStoreId) throws org.json.JSONException;
    String updateUsual(String id, String name, String category, String preferredStoreId) throws org.json.JSONException;
    String removeUsual(String id) throws org.json.JSONException;
    String addUsualToList(String id) throws org.json.JSONException;
  }
  public interface PhotoActions { String read(String imageToken) throws org.json.JSONException, IOException; void favourite(String id, boolean value) throws IOException; void delete(String id) throws IOException; File image(String id, String filename); }
  public interface PhotoUploadActions {
    String start() throws org.json.JSONException;
    String state() throws org.json.JSONException;
    String close(String sessionId) throws org.json.JSONException;
  }
  private final Assets assets;
  private final PhotoActions photos;
  public interface WeatherActions {
    String state();
    String refresh();
    String unit(String value);
    String automaticLocation();
    String places(String query);
    String selectPlace(String id);
  }
  public interface SettingsActions {
    String run(String action, String level);
    int brightness();
  }
  private final DashboardApiDispatcher dispatcher;
  private final Set<Socket> connections = Collections.synchronizedSet(new HashSet<Socket>());
  private volatile ServerSocket listener;
  private final ThreadPoolExecutor requests = new ThreadPoolExecutor(
      4, 4, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(16));
  private final String sessionToken;
  private final String imageToken;
  private final int requestedPort;
  private final AtomicBoolean started = new AtomicBoolean(false);
  private volatile boolean closed;

  public DashboardServer(Assets assets, CalendarActions calendar, TodoActions todo, ShoppingActions shopping,
      PhotoActions photos, PhotoUploadActions upload, SettingsActions settingsActions,
      WeatherActions weatherActions, int port, String sessionToken, String imageToken) {
    this.assets = Objects.requireNonNull(assets, "assets");
    this.photos = Objects.requireNonNull(photos, "photos");
    this.sessionToken = Objects.requireNonNull(sessionToken, "sessionToken");
    this.imageToken = Objects.requireNonNull(imageToken, "imageToken");
    this.dispatcher = new DashboardApiDispatcher(calendar, todo, shopping, photos, upload, settingsActions, weatherActions, assets, imageToken);
    this.requestedPort = port;
  }

  public synchronized void start() throws IOException {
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

  public String token() {
    return sessionToken;
  }

  public int port() {
    ServerSocket bound = listener;
    if (bound == null) throw new IllegalStateException("Dashboard server has not started");
    return bound.getLocalPort();
  }
  public String imageKey() { return imageToken; }

  public static String[] routeCatalog() {
    String[] operations = new String[DashboardRouteCatalog.ROUTES.size() + DashboardRouteCatalog.IMAGE_ROUTES.size()];
    int index = 0;
    for (DashboardRouteCatalog.Route route : DashboardRouteCatalog.ROUTES) {
      operations[index++] = route.method() + " " + route.path();
    }
    for (DashboardRouteCatalog.Route route : DashboardRouteCatalog.IMAGE_ROUTES) {
      operations[index++] = route.method() + " " + route.path();
    }
    return operations;
  }

  private void accept() {
    while (!listener.isClosed()) {
      try {
        Socket socket = listener.accept();
        connections.add(socket);
        try {
          requests.execute(() -> respond(socket));
        } catch (RejectedExecutionException busy) {
          connections.remove(socket);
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
      Result<HttpRequestParser.Request, HttpRequestParser.Error> parsed = HttpRequestParser.parse(input);
      if (!parsed.isOk()) {
        status(output, "400 Bad Request");
        return;
      }
      HttpRequestParser.Request request = parsed.value;
      Map<String, String> headers = request.headers;
      if (!HOST.equals(headers.get("host"))) {
        status(output, "403 Forbidden");
        return;
      }

      URI uri;
      try {
        uri = URI.create(ORIGIN + request.target);
      } catch (IllegalArgumentException malformedTarget) {
        status(output, "400 Bad Request");
        return;
      }
      String path = uri.getRawPath();
      Result<DashboardRouteCatalog.Route, DashboardRouteCatalog.Error> route =
          DashboardRouteCatalog.find(request.method, path);
      if (route.isOk() && route.value.handler() == DashboardRouteCatalog.Handler.OPENAPI) {
        openapi(output, headers);
      } else if (path.equals("/upload") || path.startsWith("/upload/") || path.startsWith("/photo-upload/")) {
        status(output, "404 Not Found");
      } else if (path.startsWith("/api/")) {
        api(output, request.method, uri, headers);
      } else if (DashboardRouteCatalog.findImage(request.method, path).isOk()) {
        image(output, uri, headers);
      } else if (request.method.equals("GET")) {
        asset(output, path);
      } else {
        status(output, "405 Method Not Allowed");
      }
    } catch (IOException | IllegalArgumentException ignored) {
      // Connections can end before the browser finishes sending or reading a request.
    } finally {
      connections.remove(connection);
    }
  }

  private void api(OutputStream output, String method, URI uri, Map<String, String> headers)
      throws IOException {
    if (!authorized(headers, sessionToken)) {
      status(output, "403 Forbidden");
      return;
    }
    boolean scripture = "/api/scripture".equals(uri.getRawPath())
        || "/api/scripture/weekly".equals(uri.getRawPath());
    Result<Map<String, String>, QueryValueDecoder.Error> parsedQuery =
        HttpRequestParser.query(uri.getRawQuery(), scripture);
    if (!parsedQuery.isOk()) {
      status(output, "400 Bad Request");
      return;
    }
    Map<String, String> query = parsedQuery.value;
    try {
      DashboardApiDispatcher.Response response = dispatcher.dispatch(method, uri.getRawPath(), query);
      if (response.body() == null) {
        status(output, response.status());
        return;
      }
      send(output, response.status(), "application/json; charset=utf-8",
          response.body().getBytes(StandardCharsets.UTF_8));
    } catch (org.json.JSONException | IOException failure) {
      status(output, "400 Bad Request");
      return;
    } catch (TodoFailure failure) {
      jsonError(output, failure.statusCode, failure.code);
      return;
    } catch (ShoppingFailure failure) {
      jsonError(output, failure.statusCode, failure.code);
      return;
    } catch (android.database.SQLException failure) {
      status(output, "500 Internal Server Error");
      return;
    }
  }

  private static void jsonError(OutputStream output, int statusCode, String code) throws IOException {
    String status = statusCode == 400 ? "400 Bad Request"
        : statusCode == 404 ? "404 Not Found"
        : statusCode == 409 ? "409 Conflict" : "500 Internal Server Error";
    try {
      byte[] body = new org.json.JSONObject().put("error", code).toString().getBytes(StandardCharsets.UTF_8);
      send(output, status, "application/json; charset=utf-8", body);
    } catch (org.json.JSONException impossible) {
      status(output, "500 Internal Server Error");
    }
  }

  private void openapi(OutputStream output, Map<String, String> headers) throws IOException {
    if (!authorized(headers, sessionToken)) {
      status(output, "403 Forbidden");
      return;
    }
    byte[] document;
    try (InputStream input = assets.open("openapi.json")) {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      byte[] buffer = new byte[8192];
      for (int count; (count = input.read(buffer)) != -1;) bytes.write(buffer, 0, count);
      document = bytes.toByteArray();
    } catch (IOException missing) {
      status(output, "404 Not Found");
      return;
    }
    send(output, "200 OK", "application/json", document);
  }

  private static boolean authorized(Map<String, String> headers, String expectedToken) {
    String origin = headers.get("origin");
    String site = headers.get("sec-fetch-site");
    String supplied = headers.get("x-home-hq-session");
    return (origin == null || ORIGIN.equals(origin))
        && (site == null || "same-origin".equals(site))
        && supplied != null && MessageDigest.isEqual(
            expectedToken.getBytes(StandardCharsets.US_ASCII), supplied.getBytes(StandardCharsets.US_ASCII));
  }

  private void image(OutputStream output, URI uri, Map<String, String> headers) throws IOException {
    Result<Map<String, String>, QueryValueDecoder.Error> parsedQuery = HttpRequestParser.query(uri.getRawQuery());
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
    } catch (IOException failure) {
      Log.w("HomeHQ", "Could not close dashboard listener", failure);
    }
    synchronized (connections) {
      for (Socket connection : connections) {
        try {
          connection.close();
        } catch (IOException failure) {
          Log.w("HomeHQ", "Could not close dashboard connection", failure);
        }
      }
      connections.clear();
    }
    requests.shutdownNow();
  }
}
