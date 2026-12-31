package com.amoah.homehq.weather;

import com.amoah.homehq.core.Result;

import java.util.ArrayList;
import java.util.List;

public final class WeatherForecastPolicy {
  public enum Error { INVALID_TIMEZONE, INVALID_CURRENT, INCOMPLETE_HOURLY, INVALID_HOURLY }
  private static final long HOUR_SECONDS = 60L * 60L;

  private WeatherForecastPolicy() { }

  public static Result<WeatherSnapshot, Error> project(String timezone, String abbreviation,
      int utcOffsetSeconds, WeatherSnapshot.Current current, List<WeatherSnapshot.Hour> hourly,
      String locationLabel, String locationSource, long fetchedAt) {
    if (timezone == null || timezone.isEmpty()) return Result.err(Error.INVALID_TIMEZONE);
    if (current == null || !bounded(current.temperature, -150, 150)
        || !bounded(current.apparentTemperature, -150, 150)
        || !bounded(current.weatherCode, 0, 99) || !bounded(current.windSpeed, 0, 500)
        || !bounded(current.windDirection, 0, 360)) return Result.err(Error.INVALID_CURRENT);
    if (hourly == null || hourly.size() < 12) return Result.err(Error.INCOMPLETE_HOURLY);
    long previous = Long.MIN_VALUE;
    List<WeatherSnapshot.Hour> accepted = new ArrayList<>(12);
    for (int index = 0; index < 12; index++) {
      WeatherSnapshot.Hour hour = hourly.get(index);
      if (hour == null || hour.time() <= 0 || (previous != Long.MIN_VALUE
          && hour.time() - previous != HOUR_SECONDS)
          || !bounded(hour.temperature(), -150, 150)
          || !bounded(hour.precipitationProbability(), 0, 100)
          || !bounded(hour.weatherCode(), 0, 99) || !bounded(hour.windSpeed(), 0, 500)) {
        return Result.err(Error.INVALID_HOURLY);
      }
      previous = hour.time();
      accepted.add(hour);
    }
    if (Math.abs(accepted.get(0).time() - current.time) > 2 * HOUR_SECONDS) {
      return Result.err(Error.INVALID_HOURLY);
    }
    return Result.ok(new WeatherSnapshot(current, accepted, timezone, abbreviation,
        utcOffsetSeconds, locationLabel, locationSource, fetchedAt));
  }

  private static boolean bounded(double value, double minimum, double maximum) {
    return Double.isFinite(value) && value >= minimum && value <= maximum;
  }
}
