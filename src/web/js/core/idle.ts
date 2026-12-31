export interface IdleState {
  elapsedSeconds: number;
  page: string;
  displayMode: 'day' | 'ambient' | 'night' | 'nightdash';
  floatingViewOpen: boolean;
}

export interface IdlePolicy {
  homeAfterSeconds: number;
  screensaverAfterSeconds: number;
  nightDashboardAfterSeconds: number;
  isNight(now: Date): boolean;
}

export interface IdleEffect {
  page?: string;
  displayMode?: IdleState['displayMode'];
  dismissFloatingView?: boolean;
}

export function advanceIdle(state: IdleState, now: Date, policy: IdlePolicy): { state: IdleState; effect: IdleEffect } {
  const elapsedSeconds = state.elapsedSeconds + 1;
  if (state.displayMode === 'nightdash' && elapsedSeconds >= policy.nightDashboardAfterSeconds) {
    return {
      state: { ...state, elapsedSeconds, displayMode: 'night' },
      effect: { displayMode: 'night', dismissFloatingView: state.floatingViewOpen },
    };
  }
  if (state.displayMode !== 'day') return { state: { ...state, elapsedSeconds }, effect: {} };
  if (elapsedSeconds >= policy.screensaverAfterSeconds) {
    const displayMode = policy.isNight(now) ? 'night' : 'ambient';
    return {
      state: { ...state, elapsedSeconds, page: 'home', displayMode, floatingViewOpen: false },
      effect: { page: 'home', displayMode, dismissFloatingView: state.floatingViewOpen },
    };
  }
  if (elapsedSeconds === policy.homeAfterSeconds && state.page !== 'home') {
    return {
      state: { ...state, elapsedSeconds, page: 'home', floatingViewOpen: false },
      effect: { page: 'home', dismissFloatingView: state.floatingViewOpen },
    };
  }
  return { state: { ...state, elapsedSeconds }, effect: {} };
}

export interface IdleScheduler {
  setInterval(callback: () => void, delayMs: number): unknown;
  clearInterval(handle: unknown): void;
}

export function startIdleClock(
  onTick: (now: Date) => void,
  now: () => Date,
  scheduler: IdleScheduler = {
    setInterval: (callback, delayMs) => globalThis.setInterval(callback, delayMs),
    clearInterval: handle => globalThis.clearInterval(handle as ReturnType<typeof setInterval>),
  },
): () => void {
  const handle = scheduler.setInterval(() => onTick(now()), 1000);
  return () => scheduler.clearInterval(handle);
}
