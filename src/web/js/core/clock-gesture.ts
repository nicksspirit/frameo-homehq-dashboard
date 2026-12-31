export interface ClockGestureState {
  readonly phase: 'idle' | 'awaiting-second-tap';
  readonly lastTapAt: number | null;
}

export type ClockGestureEvent =
  | { readonly type: 'tap'; readonly now: number }
  | { readonly type: 'hold' }
  | { readonly type: 'cancel' };

export type ClockGestureEffect = 'none' | 'wait-for-second-tap' | 'open-screensaver' | 'toggle-night-dashboard';

export interface ClockGestureTransition {
  readonly state: ClockGestureState;
  readonly effect: ClockGestureEffect;
}

export const initialClockGestureState: ClockGestureState = { phase: 'idle', lastTapAt: null };

export function transitionClockGesture(
  state: ClockGestureState,
  event: ClockGestureEvent,
  doubleTapMs = 400,
): ClockGestureTransition {
  switch (event.type) {
    case 'tap':
      if (state.phase === 'awaiting-second-tap' && state.lastTapAt !== null
          && event.now - state.lastTapAt <= doubleTapMs) {
        return { state: initialClockGestureState, effect: 'open-screensaver' };
      }
      return { state: { phase: 'awaiting-second-tap', lastTapAt: event.now }, effect: 'wait-for-second-tap' };
    case 'hold':
      return { state: initialClockGestureState, effect: 'toggle-night-dashboard' };
    case 'cancel':
      return { state: initialClockGestureState, effect: 'none' };
  }
}
