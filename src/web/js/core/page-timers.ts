export interface PageTimerDriver {
  now(): number;
  setTimeout(callback: () => void, delay: number): unknown;
  clearTimeout(handle: unknown): void;
}

interface PendingTimer {
  callback: () => void;
  remaining: number;
  startedAt: number | null;
  handle: unknown;
}

export class PageTimers {
  private readonly timers = new Set<PendingTimer>();
  private paused = false;
  private readonly driver: PageTimerDriver;

  constructor(driver?: PageTimerDriver) {
    this.driver = driver || {
      now: () => performance.now(),
      setTimeout: (callback, delay) => globalThis.setTimeout(callback, delay),
      clearTimeout: handle => globalThis.clearTimeout(handle as ReturnType<typeof setTimeout>),
    };
  }

  schedule(callback: () => void, delay: number) {
    const timer: PendingTimer = { callback, remaining: Math.max(0, delay), startedAt: null, handle: null };
    this.timers.add(timer);
    if (!this.paused) this.start(timer);
    return () => this.cancel(timer);
  }

  pause() {
    if (this.paused) return;
    this.paused = true;
    for (const timer of this.timers) {
      if (timer.handle === null) continue;
      this.driver.clearTimeout(timer.handle);
      timer.remaining = Math.max(0, timer.remaining - (this.driver.now() - (timer.startedAt ?? this.driver.now())));
      timer.handle = null;
      timer.startedAt = null;
    }
  }

  resume() {
    if (!this.paused) return;
    this.paused = false;
    for (const timer of this.timers) this.start(timer);
  }

  private start(timer: PendingTimer) {
    if (timer.handle !== null || !this.timers.has(timer)) return;
    timer.startedAt = this.driver.now();
    timer.handle = this.driver.setTimeout(() => {
      this.timers.delete(timer);
      timer.handle = null;
      timer.callback();
    }, timer.remaining);
  }

  private cancel(timer: PendingTimer) {
    if (!this.timers.delete(timer)) return;
    if (timer.handle !== null) this.driver.clearTimeout(timer.handle);
    timer.handle = null;
  }
}
