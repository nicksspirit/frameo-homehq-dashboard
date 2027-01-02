import { displaySchedule, scheduledMode, screensaverDelay } from './display-settings';
import { startIdleClock, type IdleScheduler } from './core/idle';
import { mountDashboardShell, dispatchShell, currentShellState } from './shell';
import { dashboardClock } from './dashboard-clock';
import type { Dashboard } from './calendar-types';
import { isPageView, type DisplayMode, type PageView } from './core/shell-state';
import { frameUploadIsActive } from './views/photo-upload';

const days = ['Sunday', 'Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday'];
const months = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];
const shortMonths = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'June', 'July', 'Aug', 'Sept', 'Oct', 'Nov', 'Dec'];
const runtimeSetters = new WeakMap<Dashboard, (now: Date) => void>();

export function createDashboard(): Dashboard {
  let runtimeNow = () => new Date();
  let elapsedNow = () => performance.now();
  let toastTimer: ReturnType<typeof setTimeout> | null = null;

  const app: Dashboard = {
    mode: 'day',
    now: () => runtimeNow(),
    elapsedNow: () => elapsedNow(),
    dayStart(date) { const result = new Date(date); result.setHours(0, 0, 0, 0); return result; },
    addDays(date, count) { const result = new Date(date); result.setDate(result.getDate() + count); return result; },
    sameDay(left, right) {
      return left.getFullYear() === right.getFullYear() && left.getMonth() === right.getMonth() && left.getDate() === right.getDate();
    },
    isNight() { return scheduledMode(app.now()) === 'night'; },
    go(page, options) {
      dispatchShell({ type: 'select-page', page, resetIdle: !options?.preserveIdle });
      if (location.hash !== '#' + page) history.replaceState(null, '', '#' + page);
    },
    toast(message, options = {}) {
      if (toastTimer !== null) clearTimeout(toastTimer);
      dispatchShell({ type: 'toast', toast: message ? { message, tone: options.tone || '', icon: options.icon, undo: options.undo } : null });
      toastTimer = setTimeout(() => dispatchShell({ type: 'toast', toast: null }), options.ms || 5000);
    },
    closeSheet() { if (currentShellState().floatingView.kind !== 'none') dispatchShell({ type: 'close-floating' }); },
    resetIdle() { dispatchShell({ type: 'activity' }); },
    setMode(mode) {
      if ((mode === 'ambient' || mode === 'night') && currentShellState().floatingView.kind !== 'none') app.closeSheet();
      dispatchShell({ type: 'set-display', mode });
      const state = currentShellState();
      app.mode = state.displayMode;
      if ((mode === 'ambient' || mode === 'night') && state.pageView !== 'home') app.go('home');
    },
    openScreensaver() {
      app.resetIdle();
      app.setMode(scheduledMode(app.now()));
    },
    showPhotosForNight() {
      const until = app.elapsedNow() + displaySchedule.value.manualAmbientMinutes * 60000;
      dispatchShell({ type: 'start-manual-ambient', until });
      app.mode = currentShellState().displayMode;
    },
    wakeAmbient() { dispatchShell({ type: 'wake-ambient' }); app.mode = currentShellState().displayMode; },
    wakeNight() { dispatchShell({ type: 'wake-night' }); app.mode = currentShellState().displayMode; },
    openFloatingView(view) { dispatchShell({ type: 'open-floating', view }); },
    fmt: {
      time(date, showPeriod = true) {
        const hour = date.getHours(), minute = date.getMinutes();
        const value = (hour % 12 || 12) + ':' + String(minute).padStart(2, '0');
        return showPeriod ? value + ' ' + (hour >= 12 ? 'PM' : 'AM') : value;
      },
      hour(date) { const hour = date.getHours(), minute = date.getMinutes(); return (hour % 12 || 12) + (minute ? ':' + String(minute).padStart(2, '0') : '') + ' ' + (hour >= 12 ? 'PM' : 'AM'); },
      ampm(date) { return date.getHours() >= 12 ? 'PM' : 'AM'; },
      range(from, until) { return (app.fmt.ampm(from) === app.fmt.ampm(until) ? app.fmt.time(from, false) : app.fmt.time(from)) + ' – ' + app.fmt.time(until); },
      day(date) { return days[date.getDay()]; },
      dayShort(date) { return days[date.getDay()].slice(0, 3); },
      month(date) { return months[date.getMonth()]; },
      monthShort(date) { return shortMonths[date.getMonth()]; },
      mins(value) { const minutes = Math.max(0, Math.round(value)); if (minutes < 60) return minutes + ' min'; const hours = Math.floor(minutes / 60), rest = minutes % 60; return hours + ' hr' + (rest ? ' ' + rest + ' min' : ''); },
      rel(date) { const difference = Math.round((app.dayStart(date).getTime() - app.dayStart(app.now()).getTime()) / 864e5); return difference === 0 ? 'Today' : difference === 1 ? 'Tomorrow' : difference === -1 ? 'Yesterday' : days[date.getDay()]; },
    },
  };
  runtimeSetters.set(app, now => {
    runtimeNow = () => new Date(now);
    elapsedNow = () => now.getTime();
  });

  return app;
}

export function startDashboard(app: Dashboard, idleScheduler?: IdleScheduler) {
  const root = document.querySelector('#app-root');
  if (!root) throw new Error('Required dashboard element is missing: #app-root');
  mountDashboardShell(app, root);
  const initialPage = location.hash.slice(1);
  app.go(isPageView(initialPage) ? initialPage : 'home');
  let lastMinute = -1;
  function tick(now: Date) {
    const minute = Math.floor(now.getTime() / 60000);
    if (minute !== lastMinute) {
      lastMinute = minute;
      dashboardClock.value = now;
    }
    const previousPage = currentShellState().pageView;
    dispatchShell({ type: 'idle-tick', scheduledMode: scheduledMode(now), now: app.elapsedNow(), homeAfter: 60,
      saverAfter: screensaverDelay(), photoUploadActive: frameUploadIsActive() });
    const state = currentShellState();
    app.mode = state.displayMode;
    if (state.pageView !== previousPage) app.go(state.pageView, { preserveIdle: true });
  }
  if (import.meta.env.MODE === 'web-test') {
    window.addEventListener('homehq-test-clock', event => {
      const now = (event as CustomEvent<Date>).detail;
      runtimeSetters.get(app)?.(now);
      tick(now);
    });
    window.addEventListener('homehq-test-toast', event => app.toast((event as CustomEvent<string>).detail));
  }
  const fit = () => {
    const stage = document.querySelector<HTMLElement>('#stage');
    if (!stage) return;
    const height = 800, width = Math.max(1280, Math.round(height * window.innerWidth / window.innerHeight));
    stage.style.setProperty('--stage-w', width + 'px');
    const scale = Math.min(window.innerWidth / width, window.innerHeight / height);
    stage.style.transform = Math.abs(scale - 1) < .01 ? '' : 'scale(' + scale + ')';
  };
  fit();
  window.addEventListener('resize', fit);
  window.addEventListener('hashchange', () => {
    const requested = location.hash.slice(1);
    if (requested === 'page-host') return;
    app.go(isPageView(requested) ? requested : 'home');
  });
  document.addEventListener('pointerdown', app.resetIdle, true);
  tick(app.now());
  startIdleClock(tick, app.now, idleScheduler);
}
