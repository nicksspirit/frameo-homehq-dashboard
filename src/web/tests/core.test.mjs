import assert from 'node:assert/strict';
import test from 'node:test';
import { advanceIdle } from '../js/core/idle.ts';
import { initialShellState, isPageView, transitionShell } from '../js/core/shell-state.ts';
import { frameApi } from '../js/frame-api.ts';
import { photoActionError, weatherPlaceSearchError } from '../js/core/response-errors.ts';
import { installNativeNavigation } from '../js/native-navigation.ts';
import { nextAmbientStartFor, scheduledDisplayMode } from '../js/core/display-schedule.ts';
import { initialClockGestureState, transitionClockGesture } from '../js/core/clock-gesture.ts';
import { PageTimers } from '../js/core/page-timers.ts';
import { convertSnapshotTemperature, normalizeWeatherFailure } from '../js/core/weather.ts';
import { LatestWinsQueue } from '../js/core/latest-wins-queue.ts';
import { screensaverDelaySeconds, validDisplaySchedule } from '../js/core/display-schedule.ts';
import { filterShoppingItems, isLocalDate, localDate, overdueDays, planQuantityChange, validateShoppingEntry, validateTodoTitle } from '../js/core/lists.ts';
import { queryPath } from '../js/core/query-path.ts';
import { parseWeatherSnapshot } from '../js/weather-api.ts';
import { initialWeatherSnapshot } from '../js/weather-types.ts';
import { calendarDateRange, calendarOverlapGroups, eventsForCalendarDay, shiftCalendarFocus } from '../js/core/calendar.ts';
import {
  advanceDeck,
  changeDeckLayout,
  createSlideshowDeck,
  isOnThisDay,
  previousDeck,
  syncDeckLibrary,
  toggleDeckCaptions,
} from '../js/core/slideshow-deck.ts';

const deckPhotos = [
  { id: 'today', fav: false, date: '2020-01-01', width: 800, height: 1200, url: '/today', thumbnailUrl: '/today-thumb' },
  { id: 'favourite', fav: true, date: '2024-05-02', width: 1200, height: 800, url: '/favourite', thumbnailUrl: '/favourite-thumb' },
  { id: 'other', fav: false, date: '2024-04-02', width: 1200, height: 800, url: '/other', thumbnailUrl: '/other-thumb' },
];

test('To-do dates use local calendar fields and compute overdue days across month boundaries', () => {
  assert.equal(localDate(new Date(2026, 1, 3, 23, 45)), '2026-02-03');
  assert.equal(isLocalDate('2026-02-28'), true);
  assert.equal(isLocalDate('2026-02-30'), false);
  assert.deepEqual(overdueDays('2026-01-30', '2026-02-02'), { ok: true, value: 3 });
  assert.deepEqual(overdueDays('2026-02-04', '2026-02-02'), { ok: true, value: 0 });
  assert.deepEqual(overdueDays('2026-2-2', '2026-02-02'), { ok: false, error: 'invalid-date' });
  assert.deepEqual(validateTodoTitle('  Call the school  '), { ok: true, value: 'Call the school' });
  assert.deepEqual(validateTodoTitle('   '), { ok: false, error: 'invalid-title' });
});

test('Shopping entry validation and quantity plans return immutable typed results', () => {
  const stores = [{ id: 'whole-foods', name: 'Whole Foods' }];
  const item = { id: 'croissants', name: 'Croissants', category: 'Bakery', quantity: 2, storeId: 'whole-foods' };
  assert.deepEqual(validateShoppingEntry(' Croissants ', 'Bakery', 1, 'whole-foods', stores), {
    ok: true, value: { name: 'Croissants', category: 'Bakery', quantity: 1, storeId: 'whole-foods' },
  });
  assert.deepEqual(validateShoppingEntry('Bread', 'Bakery', 1, 'missing', stores), { ok: false, error: 'invalid-store' });
  assert.deepEqual(planQuantityChange(item, 3), { ok: true, value: { ...item, quantity: 3 } });
  assert.deepEqual(planQuantityChange(item, 1000), { ok: false, error: 'invalid-quantity' });
  assert.equal(item.quantity, 2);
  assert.deepEqual(filterShoppingItems([item, { ...item, id: 'unassigned', storeId: null }], 'whole-foods'), [item]);
});

test('Shopping query paths encode spaces and preserve literal plus characters', () => {
  assert.equal(queryPath('/api/shopping/stores', { name: 'Whole Foods' }),
    '/api/shopping/stores?name=Whole%20Foods');
  assert.equal(queryPath('/api/shopping/stores', { name: 'A+B Market' }),
    '/api/shopping/stores?name=A%2BB%20Market');
});

test('slideshow deck prioritizes On-this-day photos and weights favourites', () => {
  const now = new Date(2026, 0, 1);
  assert.equal(isOnThisDay(deckPhotos[0], now), true);
  const deck = advanceDeck(createSlideshowDeck('cover'), deckPhotos, now, () => 0.5);
  assert.equal(deck.current.photoIds[0], 'today');
  assert.equal(deck.queue.filter(id => id === 'favourite').length, 2);
});

test('slideshow deck keeps independent history and restores previous slides', () => {
  const now = new Date(2026, 0, 1);
  const initial = advanceDeck(createSlideshowDeck('cover'), deckPhotos, now, () => 0.5);
  const next = advanceDeck(initial, deckPhotos, now, () => 0.5);
  const previous = previousDeck(next, deckPhotos);
  assert.deepEqual(previous.current, initial.current);
  assert.deepEqual(previous.history, []);
  assert.deepEqual(initial.history, []);
});

test('manual layout changes and captions stay in deck state', () => {
  const now = new Date(2026, 0, 1);
  const initial = advanceDeck(createSlideshowDeck('cover'), deckPhotos, now, () => 0.5);
  const collage = changeDeckLayout(initial, 'collage', deckPhotos, now, () => 0.5);
  assert.equal(collage.current.layout, 'collage');
  assert.equal(toggleDeckCaptions(collage).showCaptions, false);
});

test('Pair and Collage select every photo from the weighted queue', () => {
  const now = new Date(2026, 0, 1);
  const photos = [
    { id: 'anchor', fav: false, width: 1200, height: 800, url: '/anchor', thumbnailUrl: '/anchor-thumb' },
    { id: 'regular', fav: false, width: 1200, height: 800, url: '/regular', thumbnailUrl: '/regular-thumb' },
    { id: 'favourite', fav: true, width: 1200, height: 800, url: '/favourite', thumbnailUrl: '/favourite-thumb' },
    { id: 'on-this-day', fav: false, date: '2024-01-01', width: 1200, height: 800,
      url: '/on-this-day', thumbnailUrl: '/on-this-day-thumb' },
  ];
  const pairDeck = { ...createSlideshowDeck('pair'), queue: ['anchor', 'favourite', 'favourite', 'regular'] };
  const pair = advanceDeck(pairDeck, photos, now, () => 0.5);
  assert.deepEqual(pair.current.photoIds, ['anchor', 'favourite']);

  const collageDeck = { ...createSlideshowDeck('collage'),
    queue: ['anchor', 'on-this-day', 'on-this-day', 'favourite', 'favourite', 'regular'] };
  const collage = advanceDeck(collageDeck, photos, now, () => 0.5);
  assert.deepEqual(collage.current.photoIds, ['anchor', 'on-this-day', 'favourite']);
});

test('Auto chooses a layout for each photo and falls back when the library is small', () => {
  const now = new Date(2026, 0, 1);
  const randomValues = [0, 0, 0.3, 0.8];
  const random = () => randomValues.shift() ?? 0;
  const twoPhotos = deckPhotos.slice(1);
  const first = advanceDeck(createSlideshowDeck('auto', false), twoPhotos, now, random);
  const second = advanceDeck(first, twoPhotos, now, random);
  assert.notEqual(first.current.layout, second.current.layout);
  assert.ok(['cover', 'pair', 'polaroid'].includes(first.current.layout));
  assert.ok(['cover', 'pair', 'polaroid'].includes(second.current.layout));
  const onePhoto = advanceDeck(createSlideshowDeck('collage'), deckPhotos.slice(0, 1), now, () => 0.5);
  assert.equal(onePhoto.current.layout, 'cover');
});

test('library synchronization removes deleted photos and recalculates historical layouts', () => {
  const now = new Date(2026, 0, 1);
  const initial = advanceDeck(createSlideshowDeck('collage'), deckPhotos, now, () => 0.5);
  const next = advanceDeck(initial, deckPhotos, now, () => 0.5);
  const remaining = deckPhotos.filter(photo => photo.id !== initial.current.photoIds[1]);
  const synced = syncDeckLibrary(next, remaining);
  assert.ok(synced.history.every(slide => slide.layout !== 'pair' || slide.photoIds.length === 2));
  const restored = previousDeck(synced, remaining);
  assert.ok(restored.current.photoIds.every(id => remaining.some(photo => photo.id === id)));
});

test('calendar ranges preserve local dates across month, week, and day navigation', () => {
  const focus = new Date(2026, 7, 19, 12);
  const week = calendarDateRange('week', focus);
  assert.equal(week.start.getDay(), 1);
  assert.equal(week.days.length, 7);
  assert.deepEqual(calendarDateRange('day', focus).days.map(day => day.getDate()), [19]);
  assert.equal(calendarDateRange('month', focus).days.length % 7, 0);
  assert.equal(shiftCalendarFocus('month', focus, 1).getMonth(), 8);
});

test('calendar day selection includes spanning events and groups overlaps into lanes', () => {
  const day = new Date(2026, 3, 12);
  const event = (id, startHour, endHour) => ({
    id,
    title: id,
    start: new Date(2026, 3, 12, startHour),
    end: new Date(2026, 3, 12, endHour),
    allDay: false,
    loc: '',
    people: [],
  });
  const events = [event('first', 9, 11), event('second', 10, 12), event('third', 12, 13)];
  const groups = calendarOverlapGroups(events, day);
  assert.equal(groups.length, 2);
  assert.deepEqual(groups[0].slots.map(slot => slot.lane), [0, 1]);
  assert.deepEqual(eventsForCalendarDay(events, day, false).map(item => item.id), ['first', 'second', 'third']);
});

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

test('Night dashboard enters Ambient at 4:11 PM under the default schedule', () => {
  const schedule = { delay: 2, unit: 'minutes', ambient: '06:00', night: '22:00' };
  const state = { ...initialShellState, pageView: 'settings', displayMode: 'nightdash', idleSeconds: 19 };
  const next = transitionShell(state, {
    type: 'idle-tick', scheduledMode: scheduledDisplayMode(schedule, new Date(2026, 0, 1, 16, 11)),
    homeAfter: 60, saverAfter: 120,
  });
  assert.equal(next.displayMode, 'ambient');
  assert.equal(next.pageView, 'home');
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

test('sidebar clock gesture state separates tap, double tap, hold, and cancel', () => {
  const first = transitionClockGesture(initialClockGestureState, { type: 'tap', now: 1000 });
  assert.deepEqual(first, {
    state: { phase: 'awaiting-second-tap', lastTapAt: 1000 }, effect: 'wait-for-second-tap',
  });
  assert.deepEqual(transitionClockGesture(first.state, { type: 'tap', now: 1300 }), {
    state: initialClockGestureState, effect: 'open-screensaver',
  });
  assert.deepEqual(transitionClockGesture(first.state, { type: 'tap', now: 1450 }), {
    state: { phase: 'awaiting-second-tap', lastTapAt: 1450 }, effect: 'wait-for-second-tap',
  });
  assert.deepEqual(transitionClockGesture(first.state, { type: 'hold' }), {
    state: initialClockGestureState, effect: 'toggle-night-dashboard',
  });
  assert.deepEqual(transitionClockGesture(first.state, { type: 'cancel' }), {
    state: initialClockGestureState, effect: 'none',
  });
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

test('Ambient wake starts a full new idle period and uses the current schedule at its deadline', () => {
  const asleep = { ...initialShellState, pageView: 'home', displayMode: 'ambient', idleSeconds: 120 };
  let state = transitionShell(asleep, { type: 'wake-ambient' });

  for (let second = 0; second < 119; second++) {
    state = transitionShell(state, { type: 'idle-tick', scheduledMode: 'night', homeAfter: 60, saverAfter: 120 });
  }

  assert.equal(state.displayMode, 'day');
  assert.equal(state.pageView, 'home');
  assert.equal(state.idleSeconds, 119);

  state = transitionShell(state, { type: 'idle-tick', scheduledMode: 'night', homeAfter: 60, saverAfter: 120 });
  assert.equal(state.displayMode, 'night');
  assert.equal(state.idleSeconds, 120);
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

test('native navigation exposes every mounted page through the typed interface', () => {
  let selected = null;
  const app = { go(page) { selected = page; } };
  const previousWindow = globalThis.window;
  globalThis.window = {};
  try {
    const dispose = installNativeNavigation(app);
    assert.deepEqual(window.homeHQNavigation.navigate('settings'), { ok: true });
    assert.equal(selected, 'settings');
    assert.deepEqual(window.homeHQNavigation.navigate('calendar'), { ok: true });
    assert.equal(selected, 'calendar');
    assert.deepEqual(window.homeHQNavigation.navigate('unexpected'), { ok: false, error: 'page-not-ready' });
    assert.equal(isPageView('home'), true);
    assert.equal(isPageView('unexpected'), false);
    dispose();
    assert.equal(window.homeHQNavigation, undefined);
  } finally {
    globalThis.window = previousWindow;
  }
});

test('Weather API normalizes backend failure categories once', () => {
  assert.equal(normalizeWeatherFailure('location_permission'), 'location-permission');
  assert.equal(normalizeWeatherFailure('location_not_found'), 'location-not-found');
  assert.equal(normalizeWeatherFailure('no_internet'), 'network');
  assert.equal(normalizeWeatherFailure('unrecognized'), 'weather-service');

  const parsed = parseWeatherSnapshot({
    status: 'unavailable', failureCategory: 'no_internet', diagnostics: 'provider timed out',
    location: null, lastSuccess: null, temperatureUnit: 'fahrenheit',
  }, initialWeatherSnapshot.clock);
  assert.equal(parsed.ok, true);
  assert.deepEqual(parsed.value.status, {
    kind: 'unavailable', reason: 'network', diagnostics: 'provider timed out',
  });
});

test('Weather unit conversion changes current and hourly temperatures without mutating the snapshot', () => {
  const snapshot = {
    ...initialWeatherSnapshot,
    temperatureUnit: 'fahrenheit',
    status: { kind: 'available', current: { temperature: 68, conditionCode: 0, isDay: true, windSpeed: 1, precipitation: 0 },
      hourly: [{ time: 1, temperature: 32, conditionCode: 1, precipitationProbability: 0 }] },
  };
  const converted = convertSnapshotTemperature(snapshot, 'celsius');
  assert.equal(converted.status.kind, 'available');
  assert.equal(converted.status.current.temperature, 20);
  assert.equal(converted.status.hourly[0].temperature, 0);
  assert.equal(snapshot.status.current.temperature, 68);
  assert.equal(convertSnapshotTemperature(converted, 'fahrenheit').status.current.temperature, 68);
});

test('Display Schedule validates local times and converts delay to seconds', () => {
  const schedule = { delay: 2, unit: 'minutes', ambient: '06:30', night: '21:15' };
  assert.equal(validDisplaySchedule(schedule), true);
  assert.equal(screensaverDelaySeconds(schedule), 120);
  assert.equal(validDisplaySchedule({ ...schedule, night: '06:30' }), false);
  assert.equal(validDisplaySchedule({ ...schedule, ambient: '24:00' }), false);
  assert.equal(validDisplaySchedule({ ...schedule, delay: 121 }), false);
});

test('serialized latest-wins queue coalesces pending brightness writes', async () => {
  let finishFirst;
  const calls = [];
  const queue = new LatestWinsQueue(async value => {
    calls.push(value);
    if (value === 20) await new Promise(resolve => { finishFirst = resolve; });
    return value;
  });
  const first = queue.enqueue(20);
  await Promise.resolve();
  const second = queue.enqueue(30);
  const third = queue.enqueue(45);
  finishFirst();
  assert.deepEqual(await Promise.all([first, second, third]), [20, 45, 45]);
  assert.deepEqual(calls, [20, 45]);
});
