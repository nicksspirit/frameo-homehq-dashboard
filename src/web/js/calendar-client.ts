import { batch, signal } from '@preact/signals';

import type { CalendarEvent, CalendarEventRecord, CalendarSnapshot, CalendarStatus, Dashboard } from './calendar-types';
import { frameApi } from './frame-api';
import { err, ok, type Result } from './result';
import { CALENDAR_SOURCE_CHANGED_EVENT, FRAME_ORIGIN, onHostSessionReady, readHostSession } from './host-session';

type CalendarResponse = CalendarStatus & { revision: number; events?: CalendarEventRecord[] };

let app: Dashboard;
export const calendarSnapshot = signal<CalendarSnapshot>({ events: [], revision: null, range: '' });
export const calendarStatus = signal<CalendarStatus>({ loading: true, configured: false });

let requested: { from: Date; until: Date } | undefined;
let polling: Promise<void> | null = null;
let queued = false;
let started = false;
let sourceEpoch = 0;
let failedRange: { key: string; revision: number; error: string } | null = null;

export function dateKey(date: Date) {
  const part = (number: number) => String(number).padStart(2, '0');
  return [String(date.getFullYear()).padStart(4, '0'), part(date.getMonth() + 1), part(date.getDate())].join('-');
}

export function localDate(value: number | string) {
  if (typeof value === 'number') return new Date(value);
  const [year, month, day] = value.split('-').map(Number);
  const date = new Date(0);
  date.setFullYear(year, month - 1, day);
  return app.dayStart(date);
}

export function requestCalendarRange(from: Date, until: Date): Result<void, CalendarClientError> {
  if (!Number.isFinite(from.getTime()) || !Number.isFinite(until.getTime()) || from >= until) {
    return err({ kind: 'invalid-range' });
  }
  requested = { from, until };
  if (started) poll();
  return ok(undefined);
}

export function nextTimedEvent(
  events: CalendarEvent[], time: Date, sameDay: Dashboard['sameDay'], includeStart = false,
) {
  let next: CalendarEvent | undefined;
  for (const event of events) {
    if (event.allDay || !sameDay(event.start, time)) continue;
    if (includeStart ? event.start < time : event.start <= time) continue;
    if (!next || event.start < next.start) next = event;
  }
  return next;
}

function queryRange() {
  const today = app.dayStart(app.now());
  const dates = requested || { from: today, until: app.addDays(today, 1) };
  return new URLSearchParams({
    from: dateKey(dates.from),
    until: dateKey(dates.until),
    preview: dateKey(today),
    previewEnd: dateKey(app.addDays(today, 2)),
  });
}

type CalendarClientError = { kind: 'request' } | { kind: 'empty-response' } | { kind: 'invalid-range' } | { kind: 'invalid-response' };

async function api(path: string, method = 'GET'): Promise<Result<CalendarResponse, CalendarClientError>> {
  const response = await frameApi<CalendarResponse>('/api/calendar' + path, { method: method as 'GET' | 'POST' });
  if (!response.ok) return err({ kind: 'request' });
  if (!response.value) return err({ kind: 'empty-response' });
  if (!Number.isFinite(response.value.revision) || typeof response.value.configured !== 'boolean'
    || typeof response.value.loading !== 'boolean'
    || (response.value.events !== undefined && !Array.isArray(response.value.events))) {
    return err({ kind: 'invalid-response' });
  }
  return ok(response.value);
}

function update(eventList: CalendarEventRecord[], revision: number, range: string) {
  const events = eventList.map(event => ({
    ...event,
    start: localDate(event.start),
    end: localDate(event.end),
    loc: event.location || '',
    people: [],
  }));
  calendarSnapshot.value = { events, revision, range };
}

function updateStatus(status: CalendarStatus) {
  const old = calendarStatus.peek();
  const keys = Object.keys(status) as (keyof CalendarStatus)[];
  if (keys.length !== Object.keys(old).length || keys.some(key => status[key] !== old[key])) {
    calendarStatus.value = status;
  }
}

async function read(): Promise<Result<void, CalendarClientError>> {
  const query = queryRange();
  const key = query.toString();
  const epoch = sourceEpoch;
  const current = calendarSnapshot.peek();
  if (key === current.range && current.revision != null) query.set('revision', String(current.revision));
  if (failedRange?.key === key) query.set('revision', String(failedRange.revision));
  const result = await api('?' + query);
  if (!result.ok) return result;
  const { events, ...status } = result.value;
  if (epoch !== sourceEpoch || key !== queryRange().toString()) return ok(undefined);
  if (status.rangeError) failedRange = { key, revision: status.revision, error: status.rangeError };
  if (failedRange?.key === key && failedRange.revision === status.revision) {
    status.rangeError = failedRange.error;
  }
  const clear = !status.configured && (current.events.length || current.revision !== status.revision);
  batch(() => {
    if (events || clear) update(events || [], status.revision, key);
    updateStatus(status);
  });
  if (events || clear) app.emit('calendar');
  return ok(undefined);
}

function poll() {
  if (!started || document.hidden) return;
  if (polling) {
    queued = true;
    return polling;
  }
  polling = read().then(result => {
    if (result.ok) return;
    const previous = calendarStatus.peek();
    updateStatus({ ...previous, loading: false, error: 'Calendar is unavailable. Try Refresh.' });
  }).finally(() => {
    polling = null;
    if (queued) {
      queued = false;
      poll();
    }
  });
  return polling;
}

export async function refreshCalendar(): Promise<Result<void, CalendarClientError>> {
  if (!started) return ok(undefined);
  failedRange = null;
  const response = await api('/refresh?manual=1', 'POST');
  await poll();
  return response.ok ? ok(undefined) : response;
}

export function startCalendarClient(dashboard: Dashboard) {
  app = dashboard;
  app.calendarEvents = () => calendarSnapshot.peek().events;
  if (readHostSession().origin !== FRAME_ORIGIN) {
    calendarStatus.value = { loading: false, configured: false, browser: true };
    return;
  }
  function connect() {
    if (started) return;
    started = true;
    poll();
    setInterval(poll, 30000);
    window.addEventListener(CALENDAR_SOURCE_CHANGED_EVENT, () => {
      sourceEpoch++;
      failedRange = null;
      poll();
    });
    document.addEventListener('visibilitychange', poll);
  }
  onHostSessionReady(connect);
}
