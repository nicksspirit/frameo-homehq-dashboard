package com.amoah.homehq.core;

import java.util.List;
import java.util.Objects;

public final class Strings {
  private Strings() { }

  public static String join(String delimiter, List<String> values) {
    Objects.requireNonNull(delimiter, "delimiter");
    Objects.requireNonNull(values, "values");
    StringBuilder result = new StringBuilder();
    for (String value : values) {
      if (result.length() > 0) result.append(delimiter);
      result.append(value);
    }
    return result.toString();
  }
}
