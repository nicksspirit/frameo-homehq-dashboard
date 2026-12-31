package com.amoah.homehq.weather;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class WeatherSnapshot {
  public final Current current;
  public final List<Hour> hourly;
  public final String timezone;
  public final String timezoneAbbreviation;
  public final int utcOffsetSeconds;
  public final String locationLabel;
  public final String locationSource;
  public final long fetchedAt;
  public final long providerTime;

  WeatherSnapshot(Current current, List<Hour> hourly, String timezone,
      String timezoneAbbreviation, int utcOffsetSeconds, String locationLabel,
      String locationSource, long fetchedAt) {
    this.current = current;
    this.hourly = Collections.unmodifiableList(new ArrayList<>(hourly));
    this.timezone = timezone;
    this.timezoneAbbreviation = timezoneAbbreviation;
    this.utcOffsetSeconds = utcOffsetSeconds;
    this.locationLabel = locationLabel;
    this.locationSource = locationSource;
    this.fetchedAt = fetchedAt;
    this.providerTime = current.time;
  }

  public static final class Current {
    public final long time;
    public final double temperature;
    public final double apparentTemperature;
    public final int weatherCode;
    public final boolean isDay;
    public final double windSpeed;
    public final int windDirection;

    public Current(long time, double temperature, double apparentTemperature,
        int weatherCode, boolean isDay, double windSpeed, int windDirection) {
      this.time = time;
      this.temperature = temperature;
      this.apparentTemperature = apparentTemperature;
      this.weatherCode = weatherCode;
      this.isDay = isDay;
      this.windSpeed = windSpeed;
      this.windDirection = windDirection;
    }
  }

  public static final class Hour {
    public final long time;
    public final double temperature;
    public final int precipitationProbability;
    public final int weatherCode;
    public final double windSpeed;

    public Hour(long time, double temperature, int precipitationProbability,
        int weatherCode, double windSpeed) {
      this.time = time;
      this.temperature = temperature;
      this.precipitationProbability = precipitationProbability;
      this.weatherCode = weatherCode;
      this.windSpeed = windSpeed;
    }
  }
}
