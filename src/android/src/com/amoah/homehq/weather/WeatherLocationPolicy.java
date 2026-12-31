package com.amoah.homehq.weather;

public final class WeatherLocationPolicy {
  private WeatherLocationPolicy() { }

  public static boolean ownsUpdate(boolean active, boolean closed, boolean updating,
      int operation, int generation) {
    return active && !closed && updating && operation == generation;
  }
}
