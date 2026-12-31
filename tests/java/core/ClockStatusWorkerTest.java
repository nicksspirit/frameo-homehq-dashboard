package com.amoah.homehq.clock;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ClockStatusWorkerTest {
  public static void main(String[] arguments) {
    closeCancelsQueuedRefreshCallback();
    ticketCanBeCancelled();
  }

  private static void closeCancelsQueuedRefreshCallback() {
    ManualExecutor executor = new ManualExecutor();
    ClockRepository repository = new ClockRepository(
        new WallClock(), () -> ClockRepository.TrustedTime.unavailable("test"),
        new DeviceState(), () -> false);
    ClockStatusWorker worker = new ClockStatusWorker(repository, executor);
    AtomicBoolean called = new AtomicBoolean(false);
    check(worker.refresh(true, status -> called.set(true)), "refresh queues");
    worker.close();
    executor.runPending();
    check(!called.get(), "close suppresses queued callback");
  }

  private static void ticketCanBeCancelled() {
    ClockRefreshTicket ticket = new ClockRefreshTicket();
    check(ticket.isActive(), "new ticket is active");
    ticket.cancel();
    check(!ticket.isActive(), "cancel deactivates ticket");
  }

  private static final class ManualExecutor extends AbstractExecutorService {
    private Runnable pending;
    private boolean shutdown;

    @Override public void execute(Runnable command) {
      pending = command;
    }

    void runPending() {
      Runnable task = pending;
      if (task != null) task.run();
    }

    @Override public void shutdown() {
      shutdown = true;
    }

    @Override public List<Runnable> shutdownNow() {
      shutdown = true;
      return Collections.emptyList();
    }

    @Override public boolean isShutdown() {
      return shutdown;
    }

    @Override public boolean isTerminated() {
      return shutdown;
    }

    @Override public boolean awaitTermination(long timeout, TimeUnit unit) {
      return shutdown;
    }
  }

  private static final class WallClock implements ClockRepository.WallClock {
    @Override public long currentTimeMillis() {
      return 1_700_000_000_000L;
    }

    @Override public long elapsedRealtimeMillis() {
      return 1000L;
    }
  }

  private static final class DeviceState implements ClockRepository.DeviceState {
    @Override public boolean isWifiConnected() {
      return true;
    }

    @Override public boolean isAutomaticTimeEnabled() {
      return true;
    }

    @Override public boolean isAutomaticTimeZoneEnabled() {
      return true;
    }

    @Override public boolean hasSecureSettingsPermission() {
      return true;
    }

    @Override public String currentTimeZoneId() {
      return "UTC";
    }
  }

  private static void check(boolean condition, String message) {
    if (!condition) throw new AssertionError(message);
  }
}
