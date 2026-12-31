package com.amoah.homehq.clock;

import java.util.concurrent.atomic.AtomicBoolean;

public final class ClockRefreshTicket {
  private final AtomicBoolean active = new AtomicBoolean(true);

  public boolean isActive() {
    return active.get();
  }

  public void cancel() {
    active.set(false);
  }
}
