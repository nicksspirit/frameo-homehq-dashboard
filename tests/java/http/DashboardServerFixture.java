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
  private static final String PHOTO_ID = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

  public static void main(String[] arguments) throws Exception {
    final boolean[] failPhotoSerialization = {false};
    final boolean[] favourite = {false};
    final boolean[] deleted = {false};
    final boolean[] manualRefresh = {false};
    File display = photoFile("display", new byte[]{(byte) 0xff, (byte) 0xd8, 0x11, 0x22, (byte) 0xff, (byte) 0xd9});
    File thumbnail = photoFile("thumbnail", new byte[]{(byte) 0xff, (byte) 0xd8, 0x33, 0x44, (byte) 0xff, (byte) 0xd9});
    DashboardServer server = new DashboardServer(
        name -> {
          if (name.equals("site/index.html")) return bytes("<main>contract fixture</main>");
          if (name.equals("site/app.js")) return bytes("window.fixture = true;");
          if (name.equals("site/app.txt")) return bytes("fixture text");
          throw new IOException("Missing fixture asset");
        },
        new DashboardServer.CalendarActions() {
          @Override public String read(Map<String, String> query) throws IOException {
            if (query.containsKey("database")) throw new android.database.SQLException("Fixture database failure.");
            if ("io-failure".equals(query.get("from"))) throw new IOException("Invalid calendar range.");
            return calendarState(manualRefresh[0]);
          }
          @Override public void refresh(boolean manual) { manualRefresh[0] = manual; }
          @Override public String state() {
            String result = calendarState(manualRefresh[0]);
            manualRefresh[0] = false;
            return result;
          }
        },
        new DashboardServer.PhotoActions() {
          @Override public String read(String key) throws org.json.JSONException {
            if (failPhotoSerialization[0]) {
              failPhotoSerialization[0] = false;
              throw new org.json.JSONException("Fixture photo JSON failure.");
            }
            boolean currentFavourite = favourite[0];
            boolean currentDeleted = deleted[0];
            favourite[0] = false;
            deleted[0] = false;
            String photos = currentDeleted ? "[]" : "[{\"id\":" + quote(PHOTO_ID)
                + ",\"url\":\"/photo/" + PHOTO_ID + "/display.jpg?key=" + key
                + "\",\"thumbnailUrl\":\"/photo/" + PHOTO_ID + "/thumb.jpg?key=" + key
                + "\",\"date\":\"2025-04-03\",\"place\":\"Oslo\",\"title\":\"Fixture photo\","
                + "\"width\":4,\"height\":3,\"fav\":" + currentFavourite + "}]";
            return "{\"photos\":" + photos + ",\"loading\":false,\"error\":null}";
          }
          @Override public void favourite(String id, boolean value) throws IOException {
            if ("json-failure".equals(id)) {
              failPhotoSerialization[0] = true;
              return;
            }
            if (!PHOTO_ID.equals(id) && !"json-failure".equals(id)) throw new IOException("Photo not found.");
            favourite[0] = value;
          }
          @Override public void delete(String id) throws IOException {
            if ("json-failure".equals(id)) {
              failPhotoSerialization[0] = true;
              return;
            }
            if (!PHOTO_ID.equals(id) && !"json-failure".equals(id)) throw new IOException("Photo not found.");
            deleted[0] = true;
          }
          @Override public File image(String id, String filename) {
            if (!PHOTO_ID.equals(id)) return null;
            if ("display.jpg".equals(filename)) return display;
            if ("thumb.jpg".equals(filename)) return thumbnail;
            return null;
          }
        },
        new DashboardServer.SettingsActions() {
          @Override public String run(String action, String level) {
            if ("brightness".equals(action) && "42".equals(level)) return null;
            if ("brightness".equals(action)) return "Invalid brightness.";
            return action == null ? "Action is required." : "Unknown settings action.";
          }
          @Override public int brightness() { return 73; }
        },
        new DashboardServer.WeatherActions() {
          @Override public String state() { return "{\"status\":\"available\",\"location\":{\"name\":\"Oslo\"},"
              + "\"temperatureUnit\":\"celsius\",\"lastSuccess\":1743670000,\"failureCategory\":null,"
              + "\"diagnostics\":null,\"current\":{\"temperature_2m\":18.5,\"conditionCode\":2,"
              + "\"precipitation\":0},\"hourly\":[{\"time\":\"2025-04-03T12:00\","
              + "\"temperature_2m\":19.0,\"conditionCode\":2}],\"clock\":{\"warning\":false,"
              + "\"detail\":\"HomeHQ uses the Frameo's Android time and time zone.\"}}"; }
          @Override public String refresh() { return "{\"status\":\"loading\"}"; }
          @Override public String unit(String value) { return "{\"temperatureUnit\":" + quote(value) + "}"; }
          @Override public String automaticLocation() { return "{\"status\":\"loading\"}"; }
          @Override public String places(String query) { return "{\"query\":" + quote(query) + "}"; }
          @Override public String selectPlace(String id) { return "{\"location\":" + quote(id) + "}"; }
        }, 0, SESSION, IMAGE);
    Runtime.getRuntime().addShutdownHook(new Thread(() -> {
      server.close();
      display.delete();
      thumbnail.delete();
    }));
    System.out.println("READY " + server.port() + " " + SESSION + " " + IMAGE);
    System.out.flush();
  }

  private static String calendarState(boolean manual) {
    return "{\"revision\":4,\"configured\":true,\"hasSnapshot\":true,\"loading\":false,"
        + "\"checking\":false,\"lastChecked\":1743670000,\"dueAt\":1743673600,\"error\":null,"
        + "\"manualRefresh\":" + manual + ",\"events\":[{\"id\":\"event-1\","
        + "\"title\":\"Fixture event\",\"startsAt\":1743670800}]}";
  }

  private static File photoFile(String name, byte[] contents) throws IOException {
    File result = File.createTempFile("homehq-http-" + name + "-", ".jpg");
    try (FileOutputStream output = new FileOutputStream(result)) {
      output.write(contents);
    }
    return result;
  }

  private static InputStream bytes(String value) {
    return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
  }

  private static String quote(String value) {
    return org.json.JSONObject.quote(value);
  }
}
