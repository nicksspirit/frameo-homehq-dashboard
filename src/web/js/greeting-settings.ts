import { signal } from '@preact/signals';
import { err, ok, type Result } from './result';

export const greetingPeriods = ['morning', 'afternoon', 'evening'] as const;
type GreetingPeriod = typeof greetingPeriods[number];

interface GreetingSettings {
  enabled: boolean;
  firstName: string;
  secondName: string;
  starts: Record<GreetingPeriod, string>;
}

const key = 'homehq-noticeboard-greeting';
const defaults: GreetingSettings = {
  enabled: true,
  firstName: 'Papa',
  secondName: 'Georgette',
  starts: { morning: '06:00', afternoon: '12:00', evening: '18:00' },
};

function validStarts(starts: GreetingSettings['starts']) {
  return greetingPeriods.every(period => typeof starts[period] === 'string' && /^([01]\d|2[0-3]):[0-5]\d$/.test(starts[period]))
    && starts.morning < starts.afternoon && starts.afternoon < starts.evening;
}

function restoreGreeting(): GreetingSettings {
  try {
    const value = JSON.parse(localStorage.getItem(key) || 'null');
    if (typeof value?.enabled === 'boolean' && typeof value.firstName === 'string'
      && typeof value.secondName === 'string' && value.starts && validStarts(value.starts)) return value;
  } catch {
    return defaults;
  }
  return defaults;
}

export const greetingSettings = signal(restoreGreeting());

export function saveGreeting(settings: GreetingSettings): Result<void, { message: string }> {
  if (!validStarts(settings.starts)) {
    return err({ message: 'Set the start times in order: morning, afternoon, then evening.' });
  }
  const value = { ...settings, firstName: settings.firstName.trim(), secondName: settings.secondName.trim() };
  try {
    localStorage.setItem(key, JSON.stringify(value));
  } catch {
    return err({ message: 'Unable to save the greeting. Try again.' });
  }
  greetingSettings.value = value;
  return ok(undefined);
}

export function greetingAt(settings: GreetingSettings, now: Date) {
  if (!settings.enabled) return null;
  const time = `${String(now.getHours()).padStart(2, '0')}:${String(now.getMinutes()).padStart(2, '0')}`;
  const { morning, afternoon, evening } = settings.starts;
  const period = time < morning || time >= evening ? 'evening' : time < afternoon ? 'morning' : 'afternoon';
  const names = [settings.firstName, settings.secondName].filter(Boolean).join(' and ');
  return { salutation: `Good ${period}`, names };
}
