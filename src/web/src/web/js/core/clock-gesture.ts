export type ClockTapAction = 'wait-for-second-tap' | 'none';

export interface ClockTapDecision {
  readonly action: ClockTapAction;
  readonly taps: number;
  readonly lastTapAt: number | null;
}

export function recordClockTap(
  taps: number,
  lastTapAt: number | null,
  now: number,
  doubleTapMs = 400,
): ClockTapDecision {
  const withinDoubleTap = lastTapAt !== null && now - lastTapAt <= doubleTapMs;
  const nextTaps = withinDoubleTap ? taps + 1 : 1;
  if (nextTaps >= 2) return { action: 'none', taps: 0, lastTapAt: null };
  return { action: 'wait-for-second-tap', taps: 1, lastTapAt: now };
}
