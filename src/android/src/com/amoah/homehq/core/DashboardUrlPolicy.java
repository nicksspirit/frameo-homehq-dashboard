package com.amoah.homehq.core;

import java.net.URI;
import java.net.URISyntaxException;

public final class DashboardUrlPolicy {
  public enum Error { INVALID_URL }

  private DashboardUrlPolicy() { }

  public static Result<Boolean, Error> isWebUrl(String value) {
    Result<URI, Error> parsed = parse(value);
    if (!parsed.isOk()) return Result.err(parsed.error);
    String scheme = parsed.value.getScheme();
    return Result.ok("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme));
  }

  public static Result<Boolean, Error> isBundledUrl(String value, String authority) {
    Result<URI, Error> parsed = parse(value);
    if (!parsed.isOk()) return Result.err(parsed.error);
    URI uri = parsed.value;
    return Result.ok("http".equalsIgnoreCase(uri.getScheme()) && authority.equals(uri.getRawAuthority()));
  }

  public static Result<String, Error> safeLogValue(String value) {
    Result<URI, Error> parsed = parse(value);
    if (!parsed.isOk()) return Result.err(parsed.error);
    URI uri = parsed.value;
    String port = uri.getPort() == -1 ? "" : ":" + uri.getPort();
    String path = uri.getRawPath() == null ? "" : uri.getRawPath();
    boolean hidden = uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null;
    String safe = uri.getScheme() + "://" + uri.getHost() + port + path
        + (hidden ? " (query, fragment or user info not logged)" : "");
    return Result.ok(safe);
  }

  private static Result<URI, Error> parse(String value) {
    if (value == null) return Result.err(Error.INVALID_URL);
    try {
      return Result.ok(new URI(value));
    } catch (URISyntaxException failure) {
      return Result.err(Error.INVALID_URL);
    }
  }
}
