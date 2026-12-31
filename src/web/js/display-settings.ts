import { signal } from '@preact/signals';
import { err, ok, type Result } from './result';
import {
  nextAmbientStartFor as calculateNextAmbientStart,
  scheduledDisplayMode as calculateScheduledMode,
  screensaverDelaySeconds,
  validDisplaySchedule,
} from './core/display-schedule';

export interface DisplaySchedule {
  delay: number;
  unit: 'seconds' | 'minutes';
  ambient: string;
  night: string;
}

const key = 'homehq-display-schedule';
const defaults: DisplaySchedule = { delay: 2, unit: 'minutes', ambient: '06:00', night: '22:00' };

export function validSchedule(value: DisplaySchedule) {
  return validDisplaySchedule(value);
}

function restoreSchedule() {
  try {
    const value = JSON.parse(localStorage.getItem(key) || 'null');
    if (value && validSchedule(value)) return value as DisplaySchedule;
  } catch {
    return defaults;
  }
  return defaults;
}

export const displaySchedule = signal(restoreSchedule());

export function saveSchedule(value: DisplaySchedule): Result<void, { message: string }> {
  if (!validSchedule(value)) return err({ message: 'Set a delay of 1–120 minutes and two different start times.' });
  try {
    localStorage.setItem(key, JSON.stringify(value));
  } catch {
    return err({ message: 'Unable to save display settings. Try again.' });
  }
  displaySchedule.value = value;
  return ok(undefined);
}

export function screensaverDelay() {
  return screensaverDelaySeconds(displaySchedule.value);
}

export function scheduledMode(now: Date) {
  return scheduledDisplayMode(displaySchedule.value, now);
}

export function scheduledDisplayMode(schedule: DisplaySchedule, now: Date) {
  return calculateScheduledMode(schedule, now);
}

export function nextAmbientStart(now: Date) {
  return nextAmbientStartFor(displaySchedule.value, now);
}

export function nextAmbientStartFor(schedule: DisplaySchedule, now: Date) {
  return calculateNextAmbientStart(schedule, now);
}
