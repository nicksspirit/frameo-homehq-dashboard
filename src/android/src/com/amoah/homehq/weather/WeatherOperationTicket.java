package com.amoah.homehq.weather;

import java.util.concurrent.atomic.AtomicBoolean;

public final class WeatherOperationTicket {
  private final AtomicBoolean active = new AtomicBoolean(true);

  public boolean begin() {
    return active.compareAndSet(true, false);
  }

  public boolean isActive() {
    return active.get();
  }

  public void cancel() {
    active.set(false);
  }
}
