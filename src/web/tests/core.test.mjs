import assert from 'node:assert/strict';
import test from 'node:test';
import { advanceIdle } from '../js/core/idle.ts';

const policy = {
  homeAfterSeconds: 60,
  screensaverAfterSeconds: 120,
  nightDashboardAfterSeconds: 20,
  isNight: now => now.getHours() >= 20,
};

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
