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
  manualAmbientMinutes: number;
}

const key = 'homehq-display-schedule';
const defaults: DisplaySchedule = { delay: 2, unit: 'minutes', ambient: '06:00', night: '22:00', manualAmbientMinutes: 30 };

export function validSchedule(value: DisplaySchedule) {
  return validDisplaySchedule(value) && Number.isInteger(value.manualAmbientMinutes)
    && value.manualAmbientMinutes >= 1 && value.manualAmbientMinutes <= 120;
}

function restoreSchedule() {
  try {
    const value = JSON.parse(localStorage.getItem(key) || 'null');
    const migrated = value && { ...defaults, ...value };
    if (migrated && validSchedule(migrated)) return migrated as DisplaySchedule;
  } catch {
    return defaults;
  }
  return defaults;
}

export const displaySchedule = signal(restoreSchedule());

export function saveSchedule(value: DisplaySchedule): Result<void, { message: string }> {
  if (!validSchedule(value)) return err({ message: 'Set a valid delay, two different start times, and a Night photo duration of 1–120 minutes.' });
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
