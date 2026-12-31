package com.amoah.homehq.calendar;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Locale;

public final class CalendarSource {
  public static final int MAX_FEED_BYTES = 4 * 1024 * 1024;

  static URI subscription(String value) throws IOException {
    try {
      String link = value.trim();
      if (link.regionMatches(true, 0, "webcal:", 0, 7)) link = "https:" + link.substring(7);
      URI uri = URI.create(link);
      String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
      if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getRawUserInfo() == null
          && uri.getRawFragment() == null && (uri.getPort() == -1 || uri.getPort() == 443)
          && (host.equals("icloud.com") || host.endsWith(".icloud.com"))) return uri;
    } catch (IllegalArgumentException ignored) {
    }
    throw new IOException("Paste the public calendar link copied from iCloud.");
  }

  static Response fetch(URI source, String etag, String lastModified) throws IOException {
    URI target = source;
    for (int redirects = 0; redirects <= 4; redirects++) {
      HttpURLConnection connection = (HttpURLConnection) target.toURL().openConnection();
      try {
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(8000);
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setRequestProperty("Accept", "text/calendar, application/octet-stream;q=0.8");
        connection.setRequestProperty("Cache-Control", "no-cache");
        if (etag != null) connection.setRequestProperty("If-None-Match", etag);
        else if (lastModified != null) connection.setRequestProperty("If-Modified-Since", lastModified);
        int status = connection.getResponseCode();
        if (status == 304 && (etag != null || lastModified != null)) {
          return new Response(null, connection.getHeaderField("ETag"), connection.getHeaderField("Last-Modified"));
        }
        if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
          String location = connection.getHeaderField("Location");
          if (location == null) break;
          target = subscription(target.resolve(location).toString());
          continue;
        }
        if (status != 200) throw new Unavailable(status, retryAt(connection.getHeaderField("Retry-After")));
        try (InputStream input = connection.getInputStream()) {
          return new Response(readText(input, MAX_FEED_BYTES), connection.getHeaderField("ETag"),
              connection.getHeaderField("Last-Modified"));
        }
      } finally {
        connection.disconnect();
      }
    }
    throw new IOException("The calendar link redirects too many times.");
  }

  public static String readText(InputStream input, int maxBytes) throws IOException {
    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    byte[] bytes = new byte[8192];
    int count;
    while ((count = input.read(bytes)) != -1) {
      if (buffer.size() + count > maxBytes) throw new IOException("Calendar is too large");
      buffer.write(bytes, 0, count);
    }
    return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
  }

  private static long retryAt(String header) {
    if (header == null) return 0;
    try {
      return System.currentTimeMillis() + Math.min(86400L * 365, Long.parseLong(header)) * 1000;
    } catch (NumberFormatException ignored) {
      try {
        return new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).parse(header).getTime();
      } catch (ParseException ignoredDate) {
        return 0;
      }
    }
  }

  static final class Unavailable extends IOException {
    final int status;
    final long retryAt;

    Unavailable(int status, long retryAt) {
      this.status = status;
      this.retryAt = retryAt;
    }
  }

  static final class Response {
    final String text;
    final String etag;
    final String lastModified;

    Response(String text, String etag, String lastModified) {
      this.text = text;
      this.etag = etag;
      this.lastModified = lastModified;
    }
  }
}
