export type PageView = 'home' | 'scripture' | 'calendar' | 'tasks' | 'shopping' | 'photos' | 'settings';
export type DisplayMode = 'day' | 'ambient' | 'night' | 'nightdash';
export type ToastIcon = 'check' | 'star' | 'heart' | 'cart';

export function isPageView(value: string): value is PageView {
  return ['home', 'scripture', 'calendar', 'tasks', 'shopping', 'photos', 'settings'].includes(value);
}

export type FloatingView =
  | { kind: 'none' }
  | { kind: 'weather-details' }
  | { kind: 'photo-gallery' }
  | { kind: 'photo-upload' }
  | { kind: 'calendar-event'; eventId: string }
  | { kind: 'calendar-overlap'; eventIds: string[] }
  | { kind: 'full-event-title'; title: string }
  | { kind: 'manage-stores' }
  | { kind: 'manage-usuals' }

export interface ShellState {
  pageView: PageView;
  floatingView: FloatingView;
  displayMode: DisplayMode;
  idleSeconds: number;
  manualAmbientUntil: number | null;
  toast: { message: string; tone: string; icon?: ToastIcon; undo?: () => void } | null;
}

export type ShellAction =
  | { type: 'select-page'; page: PageView; resetIdle: boolean }
  | { type: 'open-floating'; view: FloatingView }
  | { type: 'close-floating' }
  | { type: 'set-display'; mode: DisplayMode }
  | { type: 'start-manual-ambient'; until: number }
  | { type: 'wake-ambient' }
  | { type: 'wake-night' }
  | { type: 'idle-tick'; scheduledMode: 'ambient' | 'night'; now?: number; homeAfter: number; saverAfter: number; photoUploadActive?: boolean }
  | { type: 'activity' }
  | { type: 'toast'; toast: ShellState['toast'] };

export const initialShellState: ShellState = {
  pageView: 'home',
  floatingView: { kind: 'none' },
  displayMode: 'day',
  idleSeconds: 0,
  manualAmbientUntil: null,
  toast: null,
};

export function transitionShell(state: ShellState, action: ShellAction): ShellState {
  switch (action.type) {
    case 'select-page':
      return { ...state, pageView: action.page, floatingView: { kind: 'none' }, idleSeconds: action.resetIdle ? 0 : state.idleSeconds };
    case 'open-floating':
      return { ...state, floatingView: action.view };
    case 'close-floating':
      return { ...state, floatingView: { kind: 'none' } };
    case 'set-display':
      return {
        ...state,
        displayMode: action.mode,
        manualAmbientUntil: null,
        ...(action.mode === 'ambient' || action.mode === 'night'
          ? { pageView: 'home' as const, floatingView: { kind: 'none' } as const }
          : {}),
      };
    case 'start-manual-ambient':
      return { ...state, pageView: 'home', displayMode: 'ambient', floatingView: { kind: 'none' },
        idleSeconds: 0, manualAmbientUntil: action.until };
    case 'wake-ambient':
      return { ...state, pageView: 'home', displayMode: 'day', floatingView: { kind: 'none' }, idleSeconds: 0, manualAmbientUntil: null };
    case 'wake-night':
      return { ...state, displayMode: 'nightdash', floatingView: { kind: 'none' }, idleSeconds: 0 };
    case 'idle-tick': {
      if (state.manualAmbientUntil !== null) {
        if (action.now !== undefined && action.now < state.manualAmbientUntil) return state;
        state = { ...state, manualAmbientUntil: null };
      }
      if (action.photoUploadActive && state.floatingView.kind === 'photo-upload' && state.displayMode === 'day') {
        return state.idleSeconds ? { ...state, idleSeconds: 0 } : state;
      }
      const idleSeconds = state.idleSeconds + 1;
      const dayTimedOut = state.displayMode === 'day' && idleSeconds >= action.saverAfter;
      const nightDashboardTimedOut = state.displayMode === 'nightdash' && idleSeconds >= 20;
      const screensaverActive = state.displayMode === 'ambient' || state.displayMode === 'night';
      if (dayTimedOut || nightDashboardTimedOut || (screensaverActive && state.displayMode !== action.scheduledMode)) {
        return { ...state, idleSeconds, pageView: 'home', displayMode: action.scheduledMode, floatingView: { kind: 'none' } };
      }
      if (state.displayMode === 'day' && idleSeconds >= action.homeAfter && state.pageView !== 'home') {
        return { ...state, idleSeconds, pageView: 'home', floatingView: { kind: 'none' } };
      }
      return { ...state, idleSeconds };
    }
    case 'activity':
      return state.idleSeconds === 0 ? state : { ...state, idleSeconds: 0 };
    case 'toast':
      return { ...state, toast: action.toast };
  }
}
