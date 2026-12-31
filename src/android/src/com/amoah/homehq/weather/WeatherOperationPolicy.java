package com.amoah.homehq.weather;

import java.util.concurrent.atomic.AtomicBoolean;

public final class WeatherOperationPolicy {
  private WeatherOperationPolicy() {}

  public static boolean finish(AtomicBoolean answered) {
    return answered.compareAndSet(false, true);
  }
}
