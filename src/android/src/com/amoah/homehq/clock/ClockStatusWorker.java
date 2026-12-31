package com.amoah.homehq.clock;

import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ClockStatusWorker implements AutoCloseable {
  public interface Callback {
    void complete(ClockRepository.ClockStatus status);
  }

  private final ClockRepository repository;
  private final ExecutorService executor;
  private final AtomicBoolean refreshing = new AtomicBoolean(false);
  private final AtomicBoolean closed = new AtomicBoolean(false);
  private volatile ClockRefreshTicket activeTicket;

  public ClockStatusWorker(ClockRepository repository, ExecutorService executor) {
    this.repository = Objects.requireNonNull(repository, "repository");
    this.executor = Objects.requireNonNull(executor, "executor");
  }

  public boolean refresh(boolean startup, Callback callback) {
    Objects.requireNonNull(callback, "callback");
    if (closed.get() || !refreshing.compareAndSet(false, true)) return false;
    ClockRefreshTicket ticket = new ClockRefreshTicket();
    activeTicket = ticket;
    try {
      executor.execute(() -> {
        ClockRepository.ClockStatus status;
        try {
          if (!ticket.isActive() || closed.get()) return;
          status = repository.refresh(startup);
        } finally {
          refreshing.set(false);
        }
        if (ticket.isActive() && !closed.get()) callback.complete(status);
      });
      return true;
    } catch (RejectedExecutionException failure) {
      ticket.cancel();
      refreshing.set(false);
      if (!closed.get()) throw failure;
      return false;
    }
  }

  @Override public void close() {
    if (!closed.compareAndSet(false, true)) return;
    ClockRefreshTicket ticket = activeTicket;
    if (ticket != null) ticket.cancel();
    executor.shutdownNow();
  }
}
