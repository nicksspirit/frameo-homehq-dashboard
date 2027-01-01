package com.amoah.homehq.http;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONObject;

public final class PhotoUploadServerTest {
  private static final String BOUNDARY = "homehq-test-boundary";
  private static final String BATCH = "0123456789abcdef0123456789abcdef";
  private static final byte[] BODY = bytes("--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"photos\"; filename=\"test.png\"\r\nContent-Type: image/png\r\n\r\nphoto\r\n--" + BOUNDARY + "--\r\n");

  public static void main(String[] args) throws Exception {
    File directory = Files.createTempDirectory("homehq-upload-server-").toFile();
    Inet4Address loopback = (Inet4Address) InetAddress.getByName("127.0.0.1");
    AtomicReference<PhotoUploadServer.WifiBinding> wifi = new AtomicReference<>(
        new PhotoUploadServer.WifiBinding(loopback, "first"));
    AtomicBoolean storage = new AtomicBoolean(true);
    AtomicLong clock = new AtomicLong(1000);
    AtomicInteger saved = new AtomicInteger();
    AtomicBoolean failSave = new AtomicBoolean();
    AtomicBoolean holdSave = new AtomicBoolean();
    AtomicBoolean disconnectBeforeCommit = new AtomicBoolean();
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    PhotoUploadServer server = new PhotoUploadServer(
        name -> new ByteArrayInputStream(bytes(name)), wifi::get, storage::get, directory,
        (files, receivedAt, commit) -> {
          check(files.size() == 1, "One staged file is passed to the saver");
          check(Arrays.equals(Files.readAllBytes(files.get(0).toPath()), bytes("photo")), "Staged bytes are intact");
          if (failSave.get()) throw new IOException("Storage unavailable");
          if (holdSave.get()) {
            entered.countDown();
            try { check(release.await(5, TimeUnit.SECONDS), "Blocked save was released"); }
            catch (InterruptedException interrupted) { throw new IOException(interrupted); }
          }
          if (disconnectBeforeCommit.get()) wifi.set(null);
          commit.publish(() -> saved.incrementAndGet());
          return Arrays.asList("saved-" + saved.get() + ".png");
        }, clock::get);
    try {
      storage.set(false);
      check(!new JSONObject(server.start()).getBoolean("active"), "Storage denial prevents startup");
      storage.set(true);
      JSONObject session = new JSONObject(server.start());
      String url = session.getString("url");
      String status = url.replace("/upload?", "/upload/status?");
      String batch = url.replace("/upload?", "/upload/batch?");
      check(session.getLong("remainingSeconds") == 600, "Session lasts ten minutes");
      check(request(url, null, null).status == 200, "Valid upload page opens");
      check(request(status, null, null).json().getLong("remainingSeconds") == 600, "Status uses frame clock");
      check(request(status.split("\\?")[0], null, null).status == 403, "Status requires token");
      check(request(batch.split("\\?")[0], BATCH, BODY).status == 403, "Uploads require token");
      check(request(batch, "bad-batch-id", BODY).status == 400, "Batch IDs are validated");
      check(request(batch, BATCH, Arrays.copyOf(BODY, BODY.length - 10)).status == 400, "Malformed batches are rejected");
      String origin = url.substring(0, url.indexOf("/upload?"));
      check(request(origin + "/api/calendar", null, null).status == 404, "Calendar is unavailable on LAN");
      check(request(origin + "/api/photos", null, null).status == 404, "Photos are unavailable on LAN");
      Reply first = request(batch, BATCH, BODY);
      check(first.status == 200 && first.json().getJSONArray("savedNames").getString(0).equals("saved-1.png"), "Batch succeeds");
      Reply retry = request(batch, BATCH, BODY);
      check(retry.status == 200 && retry.body.equals(first.body) && saved.get() == 1, "Retry returns the same receipt");
      failSave.set(true);
      check(request(batch, "1123456789abcdef0123456789abcdef", BODY).status == 500, "Storage failure is reported");
      check(saved.get() == 1, "Storage failure does not publish");
      failSave.set(false);
      holdSave.set(true);
      AtomicReference<Throwable> threadFailure = new AtomicReference<>();
      Thread firstTransfer = new Thread(() -> {
        try { check(request(batch, "2123456789abcdef0123456789abcdef", BODY).status == 200, "First concurrent batch succeeds"); }
        catch (Throwable failure) { threadFailure.set(failure); }
      });
      firstTransfer.start();
      check(entered.await(5, TimeUnit.SECONDS), "Save started");
      check(request(batch, "3123456789abcdef0123456789abcdef", BODY).status == 409, "Concurrent transfer is bounded");
      release.countDown();
      firstTransfer.join(5000);
      if (threadFailure.get() != null) throw new AssertionError(threadFailure.get());
      holdSave.set(false);
      interruptTransfer(batch);
      Thread.sleep(200);
      for (int attempt = 0; attempt < 100 && directory.list().length != 0; attempt++) Thread.sleep(20);
      check(directory.list().length == 0, "Interrupted transfer cleans staged files");
      check(saved.get() == 2, "Interrupted transfer does not publish");
      disconnectBeforeCommit.set(true);
      check(request(batch, "5123456789abcdef0123456789abcdef", BODY).status == 410, "Network change prevents commit");
      check(saved.get() == 2, "An ended session does not publish");
      disconnectBeforeCommit.set(false);
      wifi.set(new PhotoUploadServer.WifiBinding(loopback, "second"));
      JSONObject replacement = new JSONObject(server.start());
      check(!replacement.getString("url").equals(url), "New code replaces previous session");
      String replacementStatus = replacement.getString("url").replace("/upload?", "/upload/status?");
      String oldToken = url.substring(url.indexOf("?token="));
      check(request(replacementStatus.substring(0, replacementStatus.indexOf('?')) + oldToken, null, null).status == 403,
          "Replaced token is rejected");
      clock.addAndGet(600000);
      server.state();
      check(!new JSONObject(server.state()).getBoolean("active"), "Session expires");
      server.start();
      wifi.set(new PhotoUploadServer.WifiBinding(loopback, "same-address-new-network"));
      server.networkChanged();
      check(!new JSONObject(server.state()).getBoolean("active"), "A new Wi-Fi network closes the session even with the same address");
      server.start();
      wifi.set(null);
      server.networkChanged();
      check(!new JSONObject(server.state()).getBoolean("active"), "Wi-Fi change closes the session");
      wifi.set(new PhotoUploadServer.WifiBinding(loopback, "third"));
      JSONObject closing = new JSONObject(server.start());
      check(!new JSONObject(server.close(closing.getString("sessionId"))).getBoolean("active"), "Close ends the session");
    } finally {
      release.countDown();
      server.close();
      File[] files = directory.listFiles();
      if (files != null) for (File file : files) file.delete();
      directory.delete();
    }
  }

  private static final class Reply {
    final int status;
    final String body;
    Reply(int status, String body) { this.status = status; this.body = body; }
    JSONObject json() throws Exception { return new JSONObject(body); }
  }

  private static Reply request(String url, String batchId, byte[] body) throws Exception {
    HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
    connection.setConnectTimeout(5000);
    connection.setReadTimeout(5000);
    if (body != null) {
      connection.setRequestMethod("POST");
      connection.setDoOutput(true);
      connection.setFixedLengthStreamingMode(body.length);
      connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + BOUNDARY);
      connection.setRequestProperty("X-HomeHQ-Batch-Id", batchId);
      try (OutputStream output = connection.getOutputStream()) { output.write(body); }
    }
    int status = connection.getResponseCode();
    InputStream input = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
    ByteArrayOutputStream result = new ByteArrayOutputStream();
    if (input != null) try (InputStream stream = input) {
      byte[] buffer = new byte[4096];
      for (int count; (count = stream.read(buffer)) != -1;) result.write(buffer, 0, count);
    }
    connection.disconnect();
    return new Reply(status, new String(result.toByteArray(), StandardCharsets.UTF_8));
  }

  private static void interruptTransfer(String batch) throws Exception {
    URL url = new URL(batch);
    try (Socket socket = new Socket(url.getHost(), url.getPort())) {
      String target = url.getFile();
      String headers = "POST " + target + " HTTP/1.1\r\nHost: " + url.getAuthority()
          + "\r\nContent-Type: multipart/form-data; boundary=" + BOUNDARY
          + "\r\nContent-Length: 5000\r\nX-HomeHQ-Batch-Id: 4123456789abcdef0123456789abcdef\r\n\r\n";
      socket.getOutputStream().write(bytes(headers));
      socket.getOutputStream().write(BODY, 0, BODY.length - 10);
    }
  }

  private static byte[] bytes(String text) { return text.getBytes(StandardCharsets.UTF_8); }
  private static void check(boolean condition, String message) {
    if (!condition) throw new AssertionError(message);
  }
}
