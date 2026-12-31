package com.amoah.homehq;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

public final class DashboardServerFixture {
  private static final String SESSION = "host-session-token";
  private static final String IMAGE = "host-image-token";

  public static void main(String[] arguments) throws Exception {
    final boolean[] failPhotoSerialization = {false};
    File image = File.createTempFile("homehq-http-photo-", ".jpg");
    try (FileOutputStream output = new FileOutputStream(image)) {
      output.write(new byte[]{(byte) 0xff, (byte) 0xd8, 0x11, 0x22, (byte) 0xff, (byte) 0xd9});
    }
    DashboardServer server = new DashboardServer(
        name -> {
          if (name.equals("site/index.html")) return bytes("<main>contract fixture</main>");
          if (name.equals("site/app.js")) return bytes("window.fixture = true;");
          throw new IOException("Missing fixture asset");
        },
        new DashboardServer.CalendarActions() {
          @Override public String read(Map<String, String> query) {
            return "{\"calendar\":\"read\",\"query\":" + quote(query.get("from")) + "}";
          }
          @Override public void refresh(boolean manual) { }
          @Override public String state() { return "{\"calendar\":\"refreshed\"}"; }
        },
        new DashboardServer.PhotoActions() {
          @Override public String read(String key) throws org.json.JSONException {
            if (failPhotoSerialization[0]) {
              failPhotoSerialization[0] = false;
              throw new org.json.JSONException("Fixture photo JSON failure.");
            }
            return "{\"photos\":[],\"key\":" + quote(key) + "}";
          }
          @Override public void favourite(String id, boolean value) throws IOException {
            if ("json-failure".equals(id)) failPhotoSerialization[0] = true;
            if ("missing".equals(id)) throw new IOException("Photo not found.");
          }
          @Override public void delete(String id) throws IOException {
            if ("json-failure".equals(id)) failPhotoSerialization[0] = true;
            if ("missing".equals(id)) throw new IOException("Photo not found.");
          }
          @Override public File image(String id, String filename) {
            return id.equals("fixture") && filename.equals("preview.jpg") ? image : null;
          }
        },
        new DashboardServer.SettingsActions() {
          @Override public String run(String action, String level) {
            return action == null ? "Action is required." : "";
          }
          @Override public int brightness() { return 73; }
        },
        new DashboardServer.WeatherActions() {
          @Override public String state() { return "{\"weather\":\"state\"}"; }
          @Override public String refresh() { return "{\"weather\":\"refreshed\"}"; }
          @Override public String unit(String value) { return "{\"unit\":" + quote(value) + "}"; }
          @Override public String automaticLocation() { return "{\"location\":\"automatic\"}"; }
          @Override public String places(String query) { return "{\"query\":" + quote(query) + "}"; }
          @Override public String selectPlace(String id) { return "{\"selected\":" + quote(id) + "}"; }
        }, 0, SESSION, IMAGE);
    Runtime.getRuntime().addShutdownHook(new Thread(() -> {
      server.close();
      image.delete();
    }));
    System.out.println("READY " + server.port() + " " + SESSION + " " + IMAGE);
    System.out.flush();
  }

  private static InputStream bytes(String value) {
    return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
  }

  private static String quote(String value) {
    return org.json.JSONObject.quote(value);
  }
}
