import type { Dashboard } from './calendar-types';
import { isPageView } from './core/shell-state.ts';

export type NativePage = 'home' | 'calendar' | 'tasks' | 'shopping' | 'photos' | 'settings';

export type NativeNavigationResult =
  | { readonly ok: true }
  | { readonly ok: false; readonly error: 'page-not-ready' };

export interface HomeHQNavigation {
  navigate(page: string): NativeNavigationResult;
}

declare global {
  interface Window {
    homeHQNavigation?: HomeHQNavigation;
  }
}

export function installNativeNavigation(app: Dashboard): () => void {
  const navigation: HomeHQNavigation = {
    navigate(page) {
      if (!isPageView(page)) return { ok: false, error: 'page-not-ready' };
      app.go(page);
      return { ok: true };
    },
  };

  window.homeHQNavigation = navigation;
  return () => {
    if (window.homeHQNavigation === navigation) delete window.homeHQNavigation;
  };
}
