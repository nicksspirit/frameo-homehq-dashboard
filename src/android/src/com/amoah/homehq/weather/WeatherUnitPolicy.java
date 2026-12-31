package com.amoah.homehq.weather;

public final class WeatherUnitPolicy {
  public static final String FAHRENHEIT = "fahrenheit";
  public static final String CELSIUS = "celsius";

  private WeatherUnitPolicy() {}

  public static String normalize(String unit) {
    if (CELSIUS.equals(unit)) return CELSIUS;
    if (FAHRENHEIT.equals(unit)) return FAHRENHEIT;
    return null;
  }

  public static boolean ownsSave(boolean active, boolean closed) {
    return active && !closed;
  }
}
