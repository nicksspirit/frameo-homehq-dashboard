type Waiter<Result> = { resolve: (result: Result) => void; reject: (error: unknown) => void };
type Pending<Value, Result> = { value: Value; waiters: Waiter<Result>[] };

export class LatestWinsQueue<Value, Result> {
  private pending: Pending<Value, Result> | null = null;
  private running = false;
  private readonly run: (value: Value) => Promise<Result>;

  constructor(run: (value: Value) => Promise<Result>) {
    this.run = run;
  }

  enqueue(value: Value): Promise<Result> {
    return new Promise((resolve, reject) => {
      if (this.pending) {
        this.pending.value = value;
        this.pending.waiters.push({ resolve, reject });
      } else {
        this.pending = { value, waiters: [{ resolve, reject }] };
      }
      if (!this.running) void this.drain();
    });
  }

  private async drain() {
    this.running = true;
    while (this.pending) {
      const current = this.pending;
      this.pending = null;
      try {
        const result = await this.run(current.value);
        current.waiters.forEach(waiter => waiter.resolve(result));
      } catch (error) {
        current.waiters.forEach(waiter => waiter.reject(error));
      }
    }
    this.running = false;
  }
}
