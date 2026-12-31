package com.amoah.homehq.core;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;

public final class QueryValueDecoder {
  public enum Error { INVALID_PERCENT_ENCODING }

  private QueryValueDecoder() { }

  public static Result<String, Error> decodePercentEncoded(String value) {
    try {
      return Result.ok(URLDecoder.decode(value.replace("+", "%2B"), "UTF-8"));
    } catch (IllegalArgumentException | UnsupportedEncodingException failure) {
      return Result.err(Error.INVALID_PERCENT_ENCODING);
    }
  }
}
