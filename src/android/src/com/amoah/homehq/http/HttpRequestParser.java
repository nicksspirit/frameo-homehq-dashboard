package com.amoah.homehq.http;

import com.amoah.homehq.core.QueryValueDecoder;
import com.amoah.homehq.core.Result;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

final class HttpRequestParser {
  enum Error { INVALID_REQUEST_LINE, DUPLICATE_HEADER }

  static final class Request {
    final String method;
    final String target;
    final Map<String, String> headers;

    Request(String method, String target, Map<String, String> headers) {
      this.method = method;
      this.target = target;
      this.headers = Collections.unmodifiableMap(headers);
    }
  }

  private HttpRequestParser() { }

  static Result<Request, Error> parse(InputStream input) throws IOException {
    String[] request = line(input).split(" ", -1);
    if (request.length != 3 || !request[2].equals("HTTP/1.1") || !request[1].startsWith("/")) {
      return Result.err(Error.INVALID_REQUEST_LINE);
    }
    Map<String, String> headers = new HashMap<>();
    for (int count = 0; ; count++) {
      String header = line(input);
      if (header.isEmpty()) break;
      int colon = header.indexOf(':');
      if (count >= 40 || colon <= 0) throw new IOException("Invalid HTTP headers");
      String key = header.substring(0, colon).toLowerCase(Locale.ROOT);
      if (headers.put(key, header.substring(colon + 1).trim()) != null) {
        return Result.err(Error.DUPLICATE_HEADER);
      }
    }
    return Result.ok(new Request(request[0], request[1], headers));
  }

  static Result<Map<String, String>, QueryValueDecoder.Error> query(String text) {
    return query(text, false);
  }

  static Result<Map<String, String>, QueryValueDecoder.Error> query(String text, boolean requireUniqueFields) {
    Map<String, String> values = new HashMap<>();
    if (text == null || text.isEmpty()) return Result.ok(Collections.unmodifiableMap(values));
    for (String field : text.split("&", requireUniqueFields ? -1 : 0)) {
      String[] pair = field.split("=", 2);
      if (requireUniqueFields && (pair.length != 2 || pair[0].isEmpty() || values.containsKey(pair[0]))) {
        return Result.ok(Collections.singletonMap("", ""));
      }
      if (pair.length != 2) continue;
      Result<String, QueryValueDecoder.Error> value = QueryValueDecoder.decodePercentEncoded(pair[1]);
      if (!value.isOk()) return Result.err(value.error);
      values.put(pair[0], value.value);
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
}
