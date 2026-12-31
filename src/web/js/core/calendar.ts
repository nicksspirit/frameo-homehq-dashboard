import type { CalendarEvent } from '../calendar-types';

export type CalendarViewMode = 'day' | '3day' | 'week' | 'month';
export interface CalendarDateRange { start: Date; end: Date; days: Date[]; }
export interface CalendarTimedSlot { event: CalendarEvent; top: number; bottom: number; lane: number; }
export interface CalendarOverlapGroup { slots: CalendarTimedSlot[]; lanes: number[]; top: number; bottom: number; }

const viewDays: Record<CalendarViewMode, number> = { day: 1, '3day': 3, week: 7, month: 1 };

export function addCalendarDays(date: Date, count: number): Date {
  const result = new Date(date.getTime());
  result.setDate(result.getDate() + count);
  return result;
}

export function calendarDateRange(view: CalendarViewMode, focus: Date): CalendarDateRange {
  let start: Date;
  let count: number;
  if (view === 'month') {
    const first = new Date(focus.getFullYear(), focus.getMonth(), 1);
    const last = new Date(focus.getFullYear(), focus.getMonth() + 1, 0);
    const mondayOffset = (first.getDay() + 6) % 7;
    start = addCalendarDays(first, -mondayOffset);
    count = Math.ceil((mondayOffset + last.getDate()) / 7) * 7;
  } else {
    start = new Date(focus.getFullYear(), focus.getMonth(), focus.getDate());
    if (view === 'week') start = addCalendarDays(start, -((start.getDay() + 6) % 7));
    count = viewDays[view];
  }
  const days = Array.from({ length: count }, (_, index) => addCalendarDays(start, index));
  return { start, end: addCalendarDays(days[days.length - 1], 1), days };
}

export function eventsForCalendarDay(events: CalendarEvent[], day: Date, allDay: boolean): CalendarEvent[] {
  const end = addCalendarDays(day, 1);
  return events.filter(event => event.allDay === allDay && event.start < end
    && (event.end > day || (event.start >= day && event.start.getTime() === event.end.getTime())))
    .sort((left, right) => left.start.getTime() - right.start.getTime()
      || right.end.getTime() - left.end.getTime());
}

export function calendarOverlapGroups(
  events: CalendarEvent[],
  day: Date,
  hourHeight = 80,
  minimumCard = 36,
): CalendarOverlapGroup[] {
  const nextDay = addCalendarDays(day, 1);
  const hourPoint = (time: Date) => (time.getHours() + time.getMinutes() / 60) * hourHeight;
  const slots = eventsForCalendarDay(events, day, false).map(event => {
    const top = event.start <= day ? 0 : hourPoint(event.start);
    const stop = event.end >= nextDay ? 24 * hourHeight : hourPoint(event.end);
    return { event, top, bottom: Math.max(stop, top + minimumCard), lane: 0 };
  }).sort((left, right) => left.top - right.top || right.bottom - left.bottom);
  const groups: CalendarOverlapGroup[] = [];
  for (const slot of slots) {
    let group = groups[groups.length - 1];
    if (!group || group.bottom <= slot.top) {
      group = { slots: [], lanes: [], top: slot.top, bottom: slot.bottom };
      groups.push(group);
    }
    let lane = group.lanes.findIndex(end => end <= slot.top);
    if (lane < 0) lane = group.lanes.length;
    group.lanes[lane] = slot.bottom;
    group.bottom = Math.max(group.bottom, slot.bottom);
    group.slots.push({ ...slot, lane });
  }
  return groups;
}

export function calendarPeriodKey(view: CalendarViewMode, firstDay: Date): string {
  const pad = (value: number) => String(value).padStart(2, '0');
  return `${view}/${firstDay.getFullYear()}-${pad(firstDay.getMonth() + 1)}-${pad(firstDay.getDate())}`;
}

export function shiftCalendarFocus(view: CalendarViewMode, focus: Date, direction: -1 | 1): Date {
  if (view === 'month') return new Date(focus.getFullYear(), focus.getMonth() + direction, 1);
  return addCalendarDays(focus, viewDays[view] * direction);
}
