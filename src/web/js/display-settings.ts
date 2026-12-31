import { signal } from '@preact/signals';
import { err, ok, type Result } from './result';

export interface DisplaySchedule {
  delay: number;
  unit: 'seconds' | 'minutes';
  ambient: string;
  night: string;
}

const key = 'homehq-display-schedule';
const defaults: DisplaySchedule = { delay: 2, unit: 'minutes', ambient: '06:00', night: '22:00' };

export function validSchedule(value: DisplaySchedule) {
  return (value.unit === 'seconds' || value.unit === 'minutes')
    && Number.isInteger(value.delay) && value.delay >= 1
    && value.delay <= (value.unit === 'seconds' ? 7200 : 120)
    && /^([01]\d|2[0-3]):[0-5]\d$/.test(value.ambient)
    && /^([01]\d|2[0-3]):[0-5]\d$/.test(value.night) && value.ambient !== value.night;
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

function minutes(value: string) {
  const [hour, minute] = value.split(':').map(Number);
  return hour * 60 + minute;
}

export function screensaverDelay() {
  const { delay, unit } = displaySchedule.value;
  return delay * (unit === 'minutes' ? 60 : 1);
}

export function scheduledMode(now: Date) {
  const { ambient, night } = displaySchedule.value;
  const begin = minutes(ambient), end = minutes(night);
  const current = now.getHours() * 60 + now.getMinutes();
  const inAmbient = begin < end ? current >= begin && current < end : current >= begin || current < end;
  return inAmbient ? 'ambient' : 'night';
}

export function nextAmbientStart(now: Date) {
  const start = new Date(now);
  const [hour, minute] = displaySchedule.value.ambient.split(':').map(Number);
  start.setHours(hour, minute, 0, 0);
  if (start <= now) start.setDate(start.getDate() + 1);
  return start;
}
