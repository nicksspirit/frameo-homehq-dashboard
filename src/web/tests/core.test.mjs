import assert from 'node:assert/strict';
import test from 'node:test';
import { advanceIdle } from '../js/core/idle.ts';
import { initialShellState, transitionShell } from '../js/core/shell-state.ts';
import { frameApi } from '../js/frame-api.ts';
import { photoActionError, weatherPlaceSearchError } from '../js/core/response-errors.ts';
import { installNativeNavigation } from '../js/native-navigation.ts';
import { nextAmbientStartFor, scheduledDisplayMode } from '../js/core/display-schedule.ts';
import { PageTimers } from '../js/core/page-timers.ts';

const policy = {
  homeAfterSeconds: 60,
  screensaverAfterSeconds: 120,
  nightDashboardAfterSeconds: 20,
  isNight: now => now.getHours() >= 20,
};

test('page timers pause once while hidden and resume with only the remaining delay', () => {
  let now = 0;
  let nextHandle = 0;
  const scheduled = new Map();
  const timers = new PageTimers({
    now: () => now,
    setTimeout(callback, delay) {
      const handle = ++nextHandle;
      scheduled.set(handle, { callback, due: now + delay });
      return handle;
    },
    clearTimeout(handle) { scheduled.delete(handle); },
  });
  let fired = 0;
  const advance = milliseconds => {
    now += milliseconds;
    for (const [handle, timer] of [...scheduled]) {
      if (timer.due > now) continue;
      scheduled.delete(handle);
      timer.callback();
    }
  };

  timers.schedule(() => { fired++; }, 100);
  advance(40);
  timers.pause();
  timers.pause();
  assert.equal(scheduled.size, 0);

  advance(1000);
  timers.resume();
  timers.resume();
  assert.equal(scheduled.size, 1);
  advance(59);
  assert.equal(fired, 0);

  timers.pause();
  timers.resume();
  advance(1);
  assert.equal(fired, 1);
  assert.equal(scheduled.size, 0);
});

test('page navigation replaces one FloatingView and keeps display state', () => {
  const open = transitionShell(initialShellState, { type: 'open-floating', view: { kind: 'weather-details' } });
  const selected = transitionShell(open, { type: 'select-page', page: 'calendar' });
  assert.equal(selected.pageView, 'calendar');
  assert.deepEqual(selected.floatingView, { kind: 'none' });
  assert.equal(selected.displayMode, 'day');
});

test('Screensaver entry returns to Today and dismisses the FloatingView', () => {
  const state = { ...initialShellState, pageView: 'settings', floatingView: { kind: 'weather-details' } };
  const entered = transitionShell(state, { type: 'set-display', mode: 'ambient' });
  assert.equal(entered.pageView, 'home');
  assert.equal(entered.displayMode, 'ambient');
  assert.deepEqual(entered.floatingView, { kind: 'none' });
});

test('Night dashboard returns to Night after 20 seconds', () => {
  const state = { ...initialShellState, displayMode: 'nightdash', idleSeconds: 19 };
  const next = transitionShell(state, { type: 'idle-tick', scheduledMode: 'night', homeAfter: 60, saverAfter: 120 });
  assert.equal(next.displayMode, 'night');
  assert.deepEqual(next.floatingView, { kind: 'none' });
});

test('idle resets on activity and uses the scheduled mode at the saver boundary', () => {
  const state = { ...initialShellState, pageView: 'calendar', idleSeconds: 119 };
  const entered = transitionShell(state, { type: 'idle-tick', scheduledMode: 'night', homeAfter: 60, saverAfter: 120 });
  assert.equal(entered.displayMode, 'night');
  assert.equal(entered.pageView, 'home');
  assert.equal(transitionShell(entered, { type: 'activity' }).idleSeconds, 0);
});

test('scheduled display changes at the configured start and end minute', () => {
  const schedule = { delay: 2, unit: 'minutes', ambient: '06:30', night: '21:15' };
  assert.equal(scheduledDisplayMode(schedule, new Date(2026, 0, 1, 6, 29)), 'night');
  assert.equal(scheduledDisplayMode(schedule, new Date(2026, 0, 1, 6, 30)), 'ambient');
  assert.equal(scheduledDisplayMode(schedule, new Date(2026, 0, 1, 21, 14)), 'ambient');
  assert.equal(scheduledDisplayMode(schedule, new Date(2026, 0, 1, 21, 15)), 'night');
});

test('overnight schedule keeps Ambient through midnight and finds the next start', () => {
  const schedule = { delay: 2, unit: 'minutes', ambient: '20:00', night: '06:00' };
  assert.equal(scheduledDisplayMode(schedule, new Date(2026, 0, 2, 2, 0)), 'ambient');
  assert.equal(scheduledDisplayMode(schedule, new Date(2026, 0, 2, 6, 0)), 'night');
  const next = nextAmbientStartFor(schedule, new Date(2026, 0, 2, 7, 0));
  assert.equal(next.getDate(), 2);
  assert.equal(next.getHours(), 20);
});

test('Ambient wake returns to Today in Day mode', () => {
  const nightState = { ...initialShellState, pageView: 'settings', floatingView: { kind: 'weather-details' }, displayMode: 'ambient' };
  const awake = transitionShell(nightState, { type: 'wake-ambient' });
  assert.equal(awake.pageView, 'home');
  assert.equal(awake.displayMode, 'day');
  assert.deepEqual(awake.floatingView, { kind: 'none' });
  assert.equal(awake.idleSeconds, 0);
});

test('returns to Today at 60 seconds and dismisses its floating view', () => {
  const state = { elapsedSeconds: 59, page: 'calendar', displayMode: 'day', floatingViewOpen: true };
  const result = advanceIdle(state, new Date(2026, 0, 1, 12), policy);
  assert.equal(result.state.page, 'home');
  assert.equal(result.effect.dismissFloatingView, true);
});

test('enters the scheduled night screensaver at the configured delay', () => {
  const state = { elapsedSeconds: 119, page: 'settings', displayMode: 'day', floatingViewOpen: true };
  const result = advanceIdle(state, new Date(2026, 0, 1, 21), policy);
  assert.equal(result.state.displayMode, 'night');
  assert.equal(result.state.page, 'home');
  assert.equal(result.state.floatingViewOpen, false);
});

test('returns from night dashboard after its own idle delay', () => {
  const state = { elapsedSeconds: 19, page: 'calendar', displayMode: 'nightdash', floatingViewOpen: false };
  const result = advanceIdle(state, new Date(2026, 0, 1, 21), policy);
  assert.equal(result.state.displayMode, 'night');
});

test('frameApi sends the canonical session header with no-store caching', async () => {
  let request;
  const sessionWindow = {
    location: { origin: 'http://127.0.0.1:8765' },
    homeHQCalendarSession: 'test-session',
  };
  const result = await frameApi('/api/weather', {}, async (path, options) => {
    request = { path, options };
    return new Response(JSON.stringify({ status: 'available' }), { status: 200 });
  }, sessionWindow);

  assert.equal(result.ok, true);
  assert.equal(result.value.status, 'available');
  assert.equal(request.path, '/api/weather');
  assert.equal(request.options.cache, 'no-store');
  assert.equal(request.options.headers['X-Home-HQ-Session'], 'test-session');
});

test('frameApi returns a typed origin error without making a request', async () => {
  let requested = false;
  const result = await frameApi('/api/weather', {}, async () => {
    requested = true;
    return new Response('{}');
  }, { location: { origin: 'https://example.com' }, homeHQCalendarSession: 'test-session' });

  assert.deepEqual(result, { ok: false, error: { kind: 'wrong-origin' } });
  assert.equal(requested, false);
});

test('frameApi returns a typed HTTP error', async () => {
  const result = await frameApi('/api/weather', {}, async () => new Response('', { status: 503 }), {
    location: { origin: 'http://127.0.0.1:8765' },
    homeHQCalendarSession: 'test-session',
  });

  assert.deepEqual(result, { ok: false, error: { kind: 'http', status: 503 } });
});

test('photo action errors take priority over missing photo lists', () => {
  assert.equal(photoActionError({ actionError: 'Photo not found.' }), 'Photo not found.');
});

test('weather place search preserves backend errors when places is empty', () => {
  assert.equal(weatherPlaceSearchError({ places: [], error: 'Place search timed out.' }), 'Place search timed out.');
});

test('native navigation exposes typed destinations and reports unavailable pages', () => {
  let selected = null;
  const app = { views: { home: {}, settings: {} }, go(page) { selected = page; } };
  const previousWindow = globalThis.window;
  globalThis.window = {};
  try {
    const dispose = installNativeNavigation(app);
    assert.deepEqual(window.homeHQNavigation.navigate('settings'), { ok: true });
    assert.equal(selected, 'settings');
    assert.deepEqual(window.homeHQNavigation.navigate('calendar'), { ok: false, error: 'page-not-ready' });
    dispose();
    assert.equal(window.homeHQNavigation, undefined);
  } finally {
    globalThis.window = previousWindow;
  }
});
