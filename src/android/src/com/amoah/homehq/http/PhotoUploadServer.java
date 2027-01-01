package com.amoah.homehq.http;

import com.amoah.homehq.core.Result;
import com.amoah.homehq.photos.PhotoUploadFailure;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public final class PhotoUploadServer implements AutoCloseable, DashboardServer.PhotoUploadActions {
  public interface WifiAddress { WifiBinding current(); }
  public static final class WifiBinding {
    final Inet4Address address;
    final Object network;

    public WifiBinding(Inet4Address address, Object network) {
      this.address = address;
      this.network = network;
    }
  }
  public interface StorageAccess { boolean available(); }
  public interface Clock { long millis(); }
  public interface IoAction { void run() throws IOException; }
  public interface Commit { void publish(IoAction action) throws IOException; }
  public interface BatchSaver {
    List<String> save(List<File> staged, long receivedAt, Commit commit) throws IOException;
  }

  private static final long SESSION_MILLIS = TimeUnit.MINUTES.toMillis(10);
  private static final long REQUEST_MILLIS = TimeUnit.SECONDS.toMillis(150);
  private static final String SESSION_ENDED = "Scan a new code on the frame to send photos.";
  private static final SecureRandom RANDOM = new SecureRandom();
  private static final char[] HEX = "0123456789abcdef".toCharArray();

  private final DashboardServer.Assets assets;
  private final WifiAddress wifi;
  private final StorageAccess storage;
  private final File staging;
  private final BatchSaver save;
  private final Clock clock;
  private final Semaphore transfer = new Semaphore(1);
  private Session current;
  private long revision;
  private boolean closed;

  private static final class Session {
    final String id = randomHex(16);
    final String token = randomHex(24);
    final ServerSocket listener;
    final WifiBinding binding;
    final long deadline;
    final String host;
    final String origin;
    final Map<String, List<String>> receipts = new HashMap<>();
    final Set<Socket> connections = Collections.synchronizedSet(new HashSet<>());
    final ThreadPoolExecutor requests = new ThreadPoolExecutor(3, 3, 0, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(4));

    Session(ServerSocket listener, WifiBinding binding, long deadline) {
      this.listener = listener;
      this.binding = binding;
      this.deadline = deadline;
      host = binding.address.getHostAddress() + ":" + listener.getLocalPort();
      origin = "http://" + host;
    }
  }

  public PhotoUploadServer(DashboardServer.Assets assets, WifiAddress wifi, StorageAccess storage,
      File staging, BatchSaver save, Clock clock) {
    this.assets = assets;
    this.wifi = wifi;
    this.storage = storage;
    this.staging = staging;
    this.save = save;
    this.clock = clock;
    File[] abandoned = staging.listFiles((directory, name) -> name.endsWith(".part"));
    if (abandoned != null) for (File file : abandoned) file.delete();
  }

  @Override public synchronized String start() throws JSONException {
    stopCurrent();
    if (closed) return snapshot("Open Photos to start an upload.");
    WifiBinding binding = wifi.current();
    if (binding == null) return snapshot("Connect the frame to Wi-Fi, then select New code.");
    if (!storage.available()) return snapshot("Allow storage access and check shared Pictures on the frame. Then select New code.");
    ServerSocket listener = null;
    try {
      listener = new ServerSocket();
      listener.bind(new InetSocketAddress(binding.address, 0), 4);
      listener.setSoTimeout(1000);
      Session session = new Session(listener, binding, clock.millis() + SESSION_MILLIS);
      current = session;
      new Thread(() -> accept(session), "photo-upload-listener").start();
      return snapshot(null);
    } catch (IOException failure) {
      if (listener != null) closeListener(listener);
      return snapshot("The frame could not start upload. Select New code to try again.");
    }
  }

  @Override public synchronized String state() throws JSONException {
    networkChanged();
    return snapshot(null);
  }

  @Override public synchronized String close(String sessionId) throws JSONException {
    if (current != null && current.id.equals(sessionId)) stopCurrent();
    return state();
  }

  public synchronized void networkChanged() {
    if (current != null && !valid(current)) stopCurrent();
  }

  public synchronized void stop() { stopCurrent(); }

  @Override public synchronized void close() {
    closed = true;
    stopCurrent();
  }

  private String snapshot(String error) throws JSONException {
    JSONObject response = new JSONObject().put("active", current != null).put("revision", revision)
        .put("remainingSeconds", current == null ? 0 : remaining(current));
    if (error != null) response.put("error", error);
    if (current != null) response.put("sessionId", current.id)
        .put("url", current.origin + "/upload?token=" + current.token);
    return response.toString();
  }

  private long remaining(Session session) {
    return Math.max(0, (session.deadline - clock.millis() + 999) / 1000);
  }

  private synchronized boolean valid(Session session) {
    if (current != session || remaining(session) == 0) return false;
    WifiBinding binding = wifi.current();
    return binding != null && session.binding.network.equals(binding.network)
        && session.binding.address.equals(binding.address);
  }

  private void accept(Session session) {
    try {
      while (valid(session)) {
        try {
          Socket socket = session.listener.accept();
          synchronized (this) {
            if (current != session) {
              closeConnection(socket);
              return;
            }
            session.connections.add(socket);
            try {
              session.requests.execute(() -> respond(session, socket));
            } catch (RejectedExecutionException busy) {
              session.connections.remove(socket);
              closeConnection(socket);
            }
          }
        } catch (SocketTimeoutException idle) {
          // Recheck the deadline and Wi-Fi even when no phone is connected.
        }
      }
    } catch (IOException closedListener) {
      // Closing the listener releases accept().
    } finally {
      synchronized (this) {
        if (current == session) stopCurrent();
      }
    }
  }

  private void respond(Session session, Socket connection) {
    try (Socket socket = connection) {
      socket.setSoTimeout(8000);
      long endsAt = clock.millis() + REQUEST_MILLIS;
      InputStream input = new BufferedInputStream(new FilterInputStream(socket.getInputStream()) {
        private void checkTime() throws SocketTimeoutException {
          if (clock.millis() >= endsAt) throw new SocketTimeoutException();
        }

        @Override public int read() throws IOException {
          checkTime();
          return super.read();
        }

        @Override public int read(byte[] bytes, int offset, int length) throws IOException {
          checkTime();
          return super.read(bytes, offset, length);
        }
      });
      OutputStream output = socket.getOutputStream();
      Result<HttpRequestParser.Request, HttpRequestParser.Error> parsed = HttpRequestParser.parse(input);
      if (!parsed.isOk()) {
        error(output, 400, "The upload request is invalid.", -1);
        return;
      }
      HttpRequestParser.Request request = parsed.value;
      if (!allowedHost(session, request.headers)) {
        error(output, 403, SESSION_ENDED, -1);
        return;
      }
      URI uri = URI.create(session.origin + request.target);
      DashboardRouteCatalog.PhoneUpload route = DashboardRouteCatalog.PhoneUpload.find(request.method, uri.getRawPath());
      if (route == null) {
        error(output, 404, "This upload page is unavailable.", -1);
        return;
      }
      if (!valid(session) || (route.requiresToken && !hasToken(session, uri))) {
        if (route == DashboardRouteCatalog.PhoneUpload.PAGE) expiredPage(output);
        else error(output, 403, SESSION_ENDED, -1);
        return;
      }
      switch (route) {
        case PAGE: asset(output, "index.html", "text/html; charset=utf-8"); break;
        case SCRIPT: asset(output, "upload.js", "application/javascript; charset=utf-8"); break;
        case STYLE: asset(output, "upload.css", "text/css; charset=utf-8"); break;
        case STATUS: json(output, 200, new JSONObject().put("remainingSeconds", remaining(session))); break;
        case BATCH: batch(session, request.headers, input, output); break;
      }
    } catch (IOException | JSONException | IllegalArgumentException disconnected) {
      // The phone can retry after a disconnected or incomplete transfer.
    } finally {
      session.connections.remove(connection);
    }
  }

  private void batch(Session session, Map<String, String> headers, InputStream input, OutputStream output)
      throws IOException, JSONException {
    String id = headers.get("x-homehq-batch-id");
    String length = headers.get("content-length");
    if (id == null || !id.matches("[0-9a-f]{32}") || headers.containsKey("transfer-encoding")
        || length == null || !length.matches("[0-9]{1,12}")) {
      error(output, 400, "The upload request is invalid.", -1);
      return;
    }
    if (!transfer.tryAcquire()) {
      error(output, 409, "The frame is receiving another batch. Try again.", -1);
      return;
    }
    List<File> files = Collections.emptyList();
    List<String> names;
    try {
      long contentLength = Long.parseLong(length);
      if (contentLength > PhotoUploadMultipart.MAX_BODY_BYTES) {
        error(output, 413, "The upload is too large.", -1);
        return;
      }
      synchronized (this) {
        if (!valid(session)) throw new SessionEnded();
        names = session.receipts.get(id);
      }
      if (names == null) {
        long receivedAt = System.currentTimeMillis();
        files = PhotoUploadMultipart.stage(input, headers.get("content-type"), contentLength, staging);
        names = save.save(files, receivedAt, action -> publish(session, action));
        synchronized (this) {
          session.receipts.put(id, new ArrayList<>(names));
        }
      } else {
        consumeRetry(input, contentLength);
      }
    } catch (SessionEnded ended) {
      error(output, 410, SESSION_ENDED, -1);
      return;
    } catch (PhotoUploadMultipart.BadUpload invalid) {
      error(output, invalid.status, invalid.getMessage(), invalid.fileIndex);
      return;
    } catch (PhotoUploadFailure invalid) {
      error(output, invalid.status, invalid.getMessage(), invalid.fileIndex);
      return;
    } catch (SocketTimeoutException timeout) {
      error(output, 408, "The upload took too long. Try again.", -1);
      return;
    } catch (IOException failure) {
      error(output, 500, "The frame could not save the photos. Check storage and try again.", -1);
      return;
    } finally {
      for (File file : files) file.delete();
      transfer.release();
    }
    json(output, 200, new JSONObject().put("savedNames", new JSONArray(names)));
  }

  private static void consumeRetry(InputStream input, long remaining) throws IOException {
    byte[] buffer = new byte[8192];
    while (remaining > 0) {
      int count = input.read(buffer, 0, (int) Math.min(remaining, buffer.length));
      if (count < 0) throw new IOException("Incomplete retry request");
      remaining -= count;
    }
  }

  private synchronized void publish(Session session, IoAction action) throws IOException {
    if (!valid(session)) throw new SessionEnded();
    action.run();
    revision++;
  }

  private static final class SessionEnded extends IOException { }

  private static boolean allowedHost(Session session, Map<String, String> headers) {
    String origin = headers.get("origin");
    return session.host.equals(headers.get("host")) && (origin == null || session.origin.equals(origin));
  }

  private static boolean hasToken(Session session, URI uri) {
    String query = uri.getRawQuery();
    return query != null && MessageDigest.isEqual(("token=" + session.token).getBytes(StandardCharsets.US_ASCII),
        query.getBytes(StandardCharsets.US_ASCII));
  }

  private void asset(OutputStream output, String name, String type) throws IOException {
    try (InputStream asset = assets.open("site/photo-upload/" + name)) {
      headers(output, 200, type, -1);
      byte[] bytes = new byte[8192];
      for (int count; (count = asset.read(bytes)) != -1;) output.write(bytes, 0, count);
    }
  }

  private static void expiredPage(OutputStream output) throws IOException {
    send(output, 403, "text/html; charset=utf-8", ("<!doctype html><html lang=\"en\"><meta charset=\"utf-8\">"
        + "<meta name=\"viewport\" content=\"width=device-width\"><title>Upload session ended</title>"
        + "<p>" + SESSION_ENDED + "</p></html>").getBytes(StandardCharsets.UTF_8));
  }

  private static void error(OutputStream output, int status, String message, int index) throws IOException, JSONException {
    JSONObject payload = new JSONObject().put("error", message);
    if (index >= 0) payload.put("fileIndex", index);
    json(output, status, payload);
  }

  private static void json(OutputStream output, int status, JSONObject payload) throws IOException {
    send(output, status, "application/json; charset=utf-8", payload.toString().getBytes(StandardCharsets.UTF_8));
  }

  private static void send(OutputStream output, int status, String type, byte[] data) throws IOException {
    headers(output, status, type, data.length);
    output.write(data);
  }

  private static void headers(OutputStream output, int status, String type, int length) throws IOException {
    String reason;
    switch (status) {
      case 200: reason = "OK"; break;
      case 400: reason = "Bad Request"; break;
      case 403: reason = "Forbidden"; break;
      case 404: reason = "Not Found"; break;
      case 408: reason = "Request Timeout"; break;
      case 409: reason = "Conflict"; break;
      case 410: reason = "Gone"; break;
      case 411: reason = "Length Required"; break;
      case 413: reason = "Content Too Large"; break;
      case 415: reason = "Unsupported Media Type"; break;
      case 422: reason = "Unprocessable Content"; break;
      case 503: reason = "Service Unavailable"; break;
      default: reason = "Server Error"; break;
    }
    String response = "HTTP/1.1 " + status + " " + reason + "\r\nContent-Type: " + type
        + "\r\nConnection: close\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer"
        + "\r\nX-Content-Type-Options: nosniff\r\nContent-Security-Policy: default-src 'none'; "
        + "script-src 'self'; style-src 'self'; img-src 'self' blob:; connect-src 'self'; "
        + "base-uri 'none'; frame-ancestors 'none'; form-action 'none'\r\n"
        + (length >= 0 ? "Content-Length: " + length + "\r\n" : "") + "\r\n";
    output.write(response.getBytes(StandardCharsets.US_ASCII));
  }

  private void stopCurrent() {
    Session session = current;
    if (session == null) return;
    current = null;
    closeListener(session.listener);
    synchronized (session.connections) {
      for (Socket socket : session.connections) closeConnection(socket);
      session.connections.clear();
    }
    session.requests.shutdownNow();
  }

  private static void closeListener(ServerSocket socket) {
    try { socket.close(); } catch (IOException ignored) { }
  }

  private static void closeConnection(Socket socket) {
    try { socket.close(); } catch (IOException ignored) { }
  }

  private static String randomHex(int size) {
    byte[] bytes = new byte[size];
    RANDOM.nextBytes(bytes);
    char[] chars = new char[size * 2];
    for (int index = 0; index < size; index++) {
      chars[index * 2] = HEX[(bytes[index] & 255) >>> 4];
      chars[index * 2 + 1] = HEX[bytes[index] & 15];
    }
    return new String(chars);
  }
}
