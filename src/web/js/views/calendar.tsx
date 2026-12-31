import { render } from 'preact';
import type { JSX } from 'preact';
import { computed, signal } from '@preact/signals';
import { useLayoutEffect, useMemo, useRef, useState } from 'preact/hooks';
import { calendarSnapshot, calendarStatus, dateKey, requestCalendarRange, refreshCalendar } from '../calendar-client';
import type { CalendarEvent, Dashboard } from '../calendar-types';
import {
  calendarDateRange,
  calendarOverlapGroups,
  calendarPeriodKey,
  eventsForCalendarDay,
  shiftCalendarFocus,
  type CalendarViewMode,
} from '../core/calendar';
import { calendarViewState, focusCalendarDate, resetCalendarScroll, saveCalendarScroll, selectCalendarMode } from '../calendar-store';
import styles from '../../css/views/calendar.module.css';

const views = [['day', 'Today', 1], ['3day', '3 Day', 3], ['week', 'Week', 7], ['month', 'Month', 1]] as const;
type ViewMode = CalendarViewMode;
type SelectEvent = (id: string) => void;
type Schedule = { days: Date[]; events: CalendarEvent[] };

let app: Dashboard;
const hourHeight = 80;
const minimumCard = 36;
const minimumLane = 110;
const colors = new Set(['transparent', 'inherit', 'initial', 'unset', 'currentcolor']);
const now = signal<Date | null>(null);
const connected = computed(() => calendarStatus.value.hasSnapshot ?? calendarStatus.value.configured);

const add = (date: Date, days: number) => app.addDays(date, days);
const sameDay = (left: Date, right: Date) => app.sameDay(left, right);
const hourPoint = (time: Date) => (time.getHours() + time.getMinutes() / 60) * hourHeight;
const dayLabel = (date: Date) => app.fmt.month(date) + ' ' + date.getDate();

function eventColor(event: CalendarEvent) {
  return event.color && !colors.has(event.color.toLowerCase()) && CSS.supports('color', event.color)
    ? event.color : '#527364';
}

function datesFor(view: ViewMode, focus: Date) {
  return calendarDateRange(view, focus).days;
}

function dateHeading(view: ViewMode, focus: Date, days: Date[]) {
  if (view === 'month') return app.fmt.month(focus) + ' ' + focus.getFullYear();
  const first = days[0], last = days[days.length - 1];
  if (view === 'day') return app.fmt.day(first) + ', ' + dayLabel(first) + ', ' + first.getFullYear();
  return dayLabel(first) + ' – ' + (first.getMonth() === last.getMonth() ? last.getDate() : dayLabel(last))
    + ', ' + last.getFullYear();
}

function eventsOn(events: CalendarEvent[], day: Date, allDay: boolean) {
  return eventsForCalendarDay(events, day, allDay);
}

function eventTime(event: CalendarEvent, date = event.start) {
  if (event.allDay) return 'All day';
  if (+event.start === +event.end) return app.fmt.time(event.start);
  return sameDay(event.start, event.end)
    ? app.fmt.range(event.start, event.end)
    : (sameDay(event.start, date) ? '' : dayLabel(event.start) + ', ') + app.fmt.time(event.start)
      + ' – ' + dayLabel(event.end) + ', ' + app.fmt.time(event.end);
}

function placeEvents(events: CalendarEvent[], day: Date) {
  return calendarOverlapGroups(events, day, hourHeight, minimumCard);
}

function EventButton({ event, style, select }: { event: CalendarEvent; style?: JSX.CSSProperties; select: SelectEvent }) {
  return <button type="button" class={styles['p-cal-event']} style={{ ...style, '--event-color': eventColor(event) }}
    aria-label={event.title + ', ' + eventTime(event)} onClick={() => select(event.id)}>
    <span>{event.title}</span>{!event.allDay && <small>{eventTime(event)}</small>}
  </button>;
}

function TimedGrid({ days, events, clock, select, showOverlap, period, scrollToClock, active }: Schedule & {
  clock: Date; select: SelectEvent; showOverlap: (ids: string[]) => void; period: string; scrollToClock: number;
  active: boolean;
}) {
  const firstTrack = useRef<HTMLDivElement>(null);
  const scroll = useRef<HTMLDivElement>(null);
  const [columnWidth, setColumnWidth] = useState(150);
  const schedules = useMemo(() => days.map(day => ({
    allDay: eventsOn(events, day, true),
    timed: placeEvents(eventsOn(events, day, false), day),
  })), [days, events]);

  useLayoutEffect(() => {
    if (!active) return;
    const column = firstTrack.current;
    const measure = () => {
      if (column?.offsetWidth) setColumnWidth(column.offsetWidth);
    };
    measure();
    const watcher = new ResizeObserver(measure);
    if (column) watcher.observe(column);
    return () => watcher.disconnect();
  }, [period, active]);

  useLayoutEffect(() => {
    if (!active) return;
    const includesToday = days.some(day => sameDay(day, clock));
    if (!scroll.current) return;
    const saved = calendarViewState.value.scrollPositions[period];
    scroll.current.scrollTop = saved !== undefined ? saved
      : includesToday ? Math.max(0, hourPoint(clock) - hourHeight) : 0;
  }, [period, scrollToClock, active]);

  return <div class={styles['p-cal-timeline']} style={{ '--days': days.length, '--hour': hourHeight + 'px' }}>
    <div class={styles['p-cal-days']}><span />{days.map(day => <div key={dateKey(day)}
      class={sameDay(day, clock) ? styles['p-cal-today'] : ''} data-calendar-today={sameDay(day, clock) ? 'true' : undefined}>
      {app.fmt.dayShort(day)} <strong>{day.getDate()}</strong></div>)}</div>
    <div class={styles['p-cal-all']} data-testid="calendar-all-day"><span>All day</span>{days.map((day, index) =>
      <div key={dateKey(day)}>{schedules[index].allDay.map(event =>
        <EventButton key={event.id} event={event} select={select} />)}</div>)}</div>
    <div class={styles['p-cal-scroll']} ref={scroll} aria-label="Timed events" tabIndex={0}
      onScroll={event => { saveCalendarScroll(period, event.currentTarget.scrollTop); }}>
      <div class={styles['p-cal-grid']}>
        <div class={styles['p-cal-hours']}>{Array.from({ length: 24 }, (_, hour) =>
          <div key={hour}>{hour % 12 || 12} {hour < 12 ? 'AM' : 'PM'}</div>)}</div>
        {days.map((day, index) => <div class={styles['p-cal-track']} key={dateKey(day)}
          ref={index === 0 ? firstTrack : undefined}
          data-testid={index === 0 ? 'calendar-track' : undefined}
          data-column-width={index === 0 ? columnWidth : undefined}>
          {schedules[index].timed.map(group =>
            group.lanes.length > 1 && columnWidth / group.lanes.length < minimumLane
              ? <button type="button" key={group.slots[0].event.id} class={`${styles['p-cal-event']} ${styles['p-cal-overflow']}`}
                aria-label={'Show ' + group.slots.length + ' overlapping events'}
                style={{ top: group.top, '--event-color': eventColor(group.slots[0].event) }}
                onClick={() => showOverlap(group.slots.map(slot => slot.event.id))}>+{group.slots.length} more</button>
              : group.slots.map(({ event, top, bottom, lane }) =>
                <EventButton key={event.id} event={event} select={select} style={{
                  top, height: bottom - top - 2,
                  left: 'calc(' + lane / group.lanes.length * 100 + '% + 3px)',
                  width: 'calc(' + 100 / group.lanes.length + '% - 6px)',
                }} />)
          )}
          {sameDay(day, clock) && <div class={styles['p-cal-now']} style={{ top: hourPoint(clock) }}>
            <span>{app.fmt.time(clock)}</span></div>}
        </div>)}
      </div>
    </div>
  </div>;
}

function MonthGrid({ days, events, focus, clock, openDay }: Schedule & {
  focus: Date; clock: Date; openDay: (day: Date) => void;
}) {
  const schedules = useMemo(() => days.map(day => [
    ...eventsOn(events, day, true), ...eventsOn(events, day, false),
  ]), [days, events]);
  return <div class={styles['p-cal-month']}>
    {['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'].map(name => <span key={name} class="p-meta">{name}</span>)}
    {days.map((day, index) => {
      const items = schedules[index];
      return <button type="button" key={dateKey(day)} class={sameDay(day, clock) ? styles['p-cal-today'] : ''}
        data-calendar-today={sameDay(day, clock) ? 'true' : undefined}
        aria-label={dayLabel(day) + ', ' + items.length + ' events'} onClick={() => openDay(day)}>
        <strong class={day.getMonth() === focus.getMonth() ? '' : 'p-meta'}>{day.getDate()}</strong>
        {items.slice(0, 3).map(event => <span key={event.id} style={{ '--event-color': eventColor(event) }}>{event.title}</span>)}
        {items.length > 3 && <small class="p-meta">+{items.length - 3} more</small>}
      </button>;
    })}
  </div>;
}

function EventDialog({ event, overlapping, select, close }: {
  event?: CalendarEvent; overlapping: CalendarEvent[]; select: SelectEvent; close: () => void;
}) {
  return <section class={styles['p-event-detail']} style={{ '--event-color': event ? eventColor(event) : '#527364' }}>
      <button class={`p-button ${styles['cal-dialog-close']}`} type="button" onClick={close}>Close</button>
      <h2 id="cal-dialog-title">{event ? event.title : 'Overlapping events'}</h2>
      {event ? <>
        <p>{app.fmt.day(event.start)}, {dayLabel(event.start)} · {eventTime(event)}</p>
        {event.allDay && +event.end > +add(event.start, 1) && <p>Through {dayLabel(add(event.end, -1))}</p>}
        {event.loc && <p>{event.loc}</p>}
        {event.notes && <p class={styles['calendar-notes']}>{event.notes}</p>}
      </> : <ul class={`p-list ${styles['calendar-overlap-list']}`}>{overlapping.map(item =>
        <li key={item.id}><EventButton event={item} select={select} /></li>)}</ul>}
  </section>;
}

export function CalendarFloatingView({ view, close }: {
  view: import('../core/shell-state').FloatingView;
  close: () => void;
}) {
  const events = calendarSnapshot.value.events;
  const eventId = view.kind === 'calendar-event' ? view.eventId : null;
  const overlapIds = view.kind === 'calendar-overlap' ? view.eventIds : [];
  const event = events.find(item => item.id === eventId);
  const overlapping = overlapIds.map(id => events.find(item => item.id === id))
    .filter((item): item is CalendarEvent => item !== undefined);
  const select = (id: string) => app.openFloatingView?.({ kind: 'calendar-event', eventId: id });
  if (!event && overlapping.length === 0) return null;
  return <EventDialog event={event} overlapping={overlapping} select={select} close={close} />;
}

function CalendarSync({ days, events, scheduleAvailable }: Schedule & { scheduleAvailable: boolean }) {
  const status = calendarStatus.value;
  const empty = useMemo(() => days.every(day =>
    !eventsOn(events, day, false).length && !eventsOn(events, day, true).length), [days, events]);
  let message;
  if (status.loading && !status.lastChecked) message = 'Loading calendar…';
  else if (!status.configured) message = status.error || (status.browser
    ? 'Set the calendar source on the Frameo.' : 'Connect a public iCloud calendar to see your schedule.');
  else if (status.error) message = status.error + (status.lastChecked ? ' Showing the last loaded schedule.' : '');
  else if (status.rangeError) message = status.rangeError;
  else if (!scheduleAvailable) message = 'Loading dates…';
  else if (empty) message = 'No events scheduled.';

  return <div class={styles['calendar-sync']}>
    <div role="status">{message && <span>{message}</span>}
      {Boolean(status.lastChecked) && <span>Last checked {app.fmt.rel(new Date(status.lastChecked || 0))} at {app.fmt.time(new Date(status.lastChecked || 0))}</span>}
      {status.checking && <span>Checking for changes…</span>}
    </div>
    <div class={styles['calendar-sync-actions']}>
      {!status.browser && <a class="p-button" href="homehq://calendar-source">Calendar source</a>}
      {(status.configured || status.error) && <button type="button" class="p-button" disabled={status.checking}
        onClick={() => void refreshCalendar()}>Refresh</button>}
    </div>
  </div>;
}

function CalendarView({ active }: { active: boolean }) {
  const clock = now.value || app.now();
  const viewState = calendarViewState.value;
  const focus = viewState.focusDate || app.dayStart(clock);
  const view = viewState.mode;
  const days = useMemo(() => datesFor(view, focus), [view, +focus]);
  const period = calendarPeriodKey(view, days[0]);
  const snapshot = calendarSnapshot.value;
  const selectedRange = 'from=' + dateKey(days[0]) + '&until=' + dateKey(add(days[days.length - 1], 1)) + '&';
  const scheduleAvailable = snapshot.range.startsWith(selectedRange);
  const events = snapshot.events;
  const [scrollToClock, scrollTo] = useState(0);

  useLayoutEffect(() => {
    if (!active) return;
    requestCalendarRange(days[0], add(days[days.length - 1], 1));
  }, [period, active]);
  const select = (id: string) => app.openFloatingView?.({ kind: 'calendar-event', eventId: id });
  const showOverlap = (eventIds: string[]) => app.openFloatingView?.({ kind: 'calendar-overlap', eventIds });

  function shift(direction: number) {
    const date = shiftCalendarFocus(view, focus, direction as -1 | 1);
    if (date.getFullYear() >= 1901 && date.getFullYear() < 9999) focusCalendarDate(date);
  }

  return <div class={`p-detail ${styles['p-calendar']}`} data-testid="calendar-page">
    <header class="p-detail-head"><div><h1>Calendar</h1><p>{dateHeading(view, focus, days)}</p></div>
      <div class={styles['p-cal-controls']}>
        <div class={styles['p-cal-modes']} aria-label="Calendar view">{views.map(([key, name]) =>
          <button type="button" key={key} aria-pressed={key === view} onClick={() => selectCalendarMode(key)}>{name}</button>)}</div>
        <div class={styles['p-cal-nav']}>
          <button type="button" class="p-button" aria-label="Previous period" onClick={() => shift(-1)}>‹</button>
          <button type="button" class="p-button" onClick={() => {
            resetCalendarScroll();
            focusCalendarDate(null);
            scrollTo(value => value + 1);
          }}>Go to today</button>
          <button type="button" class="p-button" aria-label="Next period" onClick={() => shift(1)}>›</button>
        </div>
      </div>
    </header>
    <CalendarSync days={days} events={events} scheduleAvailable={scheduleAvailable} />
    {connected.value && (view === 'month'
      ? <MonthGrid days={days} events={events} focus={focus} clock={clock}
        openDay={day => { focusCalendarDate(day); selectCalendarMode('day'); }} />
      : <TimedGrid days={days} events={events} clock={clock} select={select} showOverlap={showOverlap}
        period={period} scrollToClock={scrollToClock} active={active} />)}
  </div>;
}

export function installCalendarView(dashboard: Dashboard) {
  app = dashboard;
  function show(root: HTMLElement) {
    if (app.current === 'calendar') {
      now.value = app.now();
      render(<CalendarView active />, root);
    }
  }
  function hide() { render(<CalendarView active={false} />, app.$('#view-calendar [data-page-content]')); }
  app.register('calendar', {
    show,
    resume: show,
    hide,
  });
  app.on('minute', date => { if (app.current === 'calendar') now.value = date; });
}
