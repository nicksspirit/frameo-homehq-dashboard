import { retryScripture, scriptureState } from '../scripture';
import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks';
import { memo } from 'preact/compat';
import { ClockWarning, NoticeboardWeather } from '../weather-ui';
import { calendarSnapshot, nextTimedEvent } from '../calendar-client';
import type { CalendarEvent, Dashboard } from '../calendar-types';
import { localDate, tasksStore } from '../tasks-store';
import { shoppingStore } from '../shopping-store';
import { onHostSessionReady } from '../host-session';
import { shellState } from '../shell';
import { dashboardClock } from '../dashboard-clock';
import { greetingAt, greetingSettings } from '../greeting-settings';
import { initialClockGestureState, transitionClockGesture } from '../core/clock-gesture';
import styles from './noticeboard.module.css';


const ordinals = ['th', 'st', 'nd', 'rd', 'th', 'th', 'th', 'th', 'th', 'th'];
function ordinate(day: number) {
  const teen = day % 100 >= 11 && day % 100 <= 13;
  return <span class={styles.dateOrdinal}>{teen ? 'th' : ordinals[day % 10]}</span>;
}

function EventTitle({ title, app, active }: { title: string; app: Dashboard; active: boolean }) {
  const viewport = useRef<HTMLDivElement>(null);
  const scroll = useRef<HTMLParagraphElement>(null);
  const [canReveal, setCanReveal] = useState(false);
  const [isRevealing, setIsRevealing] = useState(false);

  useLayoutEffect(() => {
    const titleViewport = viewport.current;
    const titleScroll = scroll.current;
    if (!active || !titleViewport || !titleScroll) return;

    const reducedMotion = matchMedia('(prefers-reduced-motion: reduce)');
    let timeout: number | undefined;
    let animation: Animation | undefined;

    function stop() {
      window.clearTimeout(timeout);
      animation?.cancel();
      setIsRevealing(false);
    }

    function reveal(distance: number) {
      if (document.hidden || shellState.value.pageView !== 'home' || app.mode === 'ambient' || app.mode === 'night') {
        timeout = window.setTimeout(() => reveal(distance), 10000);
        return;
      }
      setIsRevealing(true);
      animation = titleScroll?.animate([
        { transform: 'translateY(0)', offset: 0 },
        { transform: 'translateY(0)', offset: .1 },
        { transform: 'translateY(-' + distance + 'px)', offset: .85 },
        { transform: 'translateY(-' + distance + 'px)', offset: 1 },
      ], Math.max(6000, distance * 65));
      if (animation) {
        animation.onfinish = () => {
          setIsRevealing(false);
          timeout = window.setTimeout(() => reveal(distance), 22000);
        };
      }
    }

    function measure() {
      stop();
      const distance = (titleScroll?.offsetHeight ?? 0) - (titleViewport?.clientHeight ?? 0);
      setCanReveal(distance > 1);
      if (distance > 1 && !reducedMotion.matches) timeout = window.setTimeout(() => reveal(distance), 10000);
    }

    const observer = new ResizeObserver(measure);
    observer.observe(titleViewport);
    observer.observe(titleScroll);
    reducedMotion.addEventListener('change', measure);
    measure();
    return () => {
      stop();
      observer.disconnect();
      reducedMotion.removeEventListener('change', measure);
    };
  }, [title, app, active]);

  return <>
    <div class={styles.eventHeading}>
      <p class={styles.kicker}>Next event</p>
      {canReveal && <button type="button" class={styles.headingLink}
        onClick={() => app.openFloatingView?.({ kind: 'full-event-title', title })}>Full title</button>}
    </div>
    <div class={`${styles.titleWindow}${isRevealing ? ` ${styles.isRevealing}` : ''}`} ref={viewport}>
      <p class={styles.eventTitle}>{title}</p>
      <p class={styles.titleScroll} ref={scroll} aria-hidden="true">{title}</p>
    </div>
  </>;
}

function NextEvent({ app, event, today, active }: { app: Dashboard; event?: CalendarEvent; today: Date; active: boolean }) {
  if (!event) return <div class={styles.dateFeature}>
    <span class={styles.dateDay}>{today.getDate()}{ordinate(today.getDate())}</span>
    <span class={styles.dateMonth}>{app.fmt.month(today)}</span>
  </div>;
  return <div class={styles.event}>
    <EventTitle title={event.title} app={app} active={active} />
    <p class={styles.eventTime}>{app.fmt.range(event.start, event.end)}</p>
    {event.loc && <p class={styles.eventLocation}>{event.loc}</p>}
  </div>;
}

function ListPreviews({ app }: { app: Dashboard }) {
  const checklist = tasksStore.value.checklist;
  const tasks = checklist?.active ?? [];
  const shopping = shoppingStore.value;
  const { status, selection, stale } = scriptureState.value;
  const verse = selection?.passage;
  const groceries = shopping.items.filter(item => !("done" in item && item.done));
  return <section class={styles.register}>
    <section class={styles.group}>
      <header class={styles.groupHeading}><h2>Weekly Scripture</h2>
        <button type="button" onClick={() => app.go('scripture')}>Open verse</button>
      </header>
      {verse && <><p class={styles.verse}>{verse.text}</p><p class={styles.verseReference}>{verse.reference} · {verse.translation}</p></>}
      {stale && <p role="status">Last known verse. The current verse is unavailable.</p>}
      {!verse && status === 'loading' && <p role="status">Loading weekly Scripture…</p>}
      {status === 'empty' && <p role="status">No weekly Scripture is available.</p>}
      {status === 'error' && <p role="status">Weekly Scripture could not be loaded. <button type="button" onClick={retryScripture}>Retry</button></p>}
    </section>
    <div class={styles.divider} aria-hidden="true"><span /></div>
    <section class={styles.group}>
      <header class={styles.groupHeading}><h2>To-do</h2>
        <button type="button" class={styles.headingLink} aria-label="Open To-do list" onClick={() => app.go('tasks')}>Open list</button>
      </header>
      <ul class={styles.taskList}>{tasks.length ? tasks.slice(0, 4).map(task =>
        <li key={task.id} class={`${styles.task}${task.overdue ? ` ${styles.taskOverdue}` : ''}`}>
          <span class={styles.taskCheck} aria-hidden="true" />
          <span class={styles.taskTitle}>{task.title}</span>
          {task.overdue && <small class={styles.taskAge}>{task.overdueDays}d late</small>}
        </li>) : <li class={styles.emptyRow}>No active tasks</li>}</ul>
    </section>
    <div class={styles.divider} aria-hidden="true"><span /></div>
    <section class={`${styles.group} ${styles.shopping}`}>
      <header class={styles.groupHeading}><h2>Shopping <span class={styles.count}>{groceries.length}</span></h2>
        <button type="button" class={styles.headingLink} aria-label="Open Shopping list" onClick={() => app.go('shopping')}>Open list</button>
      </header>
      <ul class={styles.shoppingList}>{groceries.length ? groceries.slice(0, 8).map(item =>
        <li class={styles.shoppingRow} key={item.id}>
          <span class={styles.shopName}>{item.name}</span>
          <span class={styles.shopQuantity}>{item.quantity}</span>
          <span class={styles.shopStore}>{shopping.stores.find(store => store.id === item.storeId)?.name ?? 'No store'}</span>
        </li>) : <li class={styles.emptyRow}>No items to buy</li>}</ul>
    </section>
  </section>;
}

export const Noticeboard = memo(function Noticeboard({ app, active }: { app: Dashboard; active: boolean }) {
  const clockGesture = useRef(initialClockGestureState);
  const clockPointer = useRef<number | null>(null);
  const clockPressedAt = useRef(0);
  const clockReady = useRef(false);
  const lastActiveClock = useRef(app.now());
  const now = active ? dashboardClock.value : lastActiveClock.current;
  if (active) lastActiveClock.current = now;
  const today = localDate(now);
  const greeting = greetingAt(greetingSettings.value, now);
  const next = nextTimedEvent(calendarSnapshot.value.events, now, app.sameDay);

  useEffect(() => {
    if (!active) return;
    return onHostSessionReady(() => {
      void tasksStore.load(today, today);
      void shoppingStore.load();
    });
  }, [active, today]);

  return <>
    <h1 class={styles.visuallyHidden}>Today</h1>
    <div class={`${styles.noticeboard}${greeting ? ` ${styles.withGreeting}` : ''}`}>
      <section class={styles.feature} aria-label="Today at a glance">
        <header class={styles.clock}>
          <button type="button" class={styles.clockTime} data-testid="today-clock" title="Double-tap to start the screensaver"
            onPointerDown={event => {
              if (event.button === 0 && event.isPrimary) {
                clockReady.current = false;
                clockPointer.current = event.pointerId;
                clockPressedAt.current = performance.now();
              }
            }}
            onPointerUp={event => {
              if (clockPointer.current !== event.pointerId) return;
              clockPointer.current = null;
              const now = performance.now();
              if (now - clockPressedAt.current >= 800) {
                clockGesture.current = initialClockGestureState;
                return;
              }
              const transition = transitionClockGesture(clockGesture.current, { type: 'tap', now });
              clockGesture.current = transition.state;
              clockReady.current = transition.effect === 'open-screensaver';
            }}
            onPointerCancel={() => {
              clockPointer.current = null;
              clockGesture.current = initialClockGestureState;
              clockReady.current = false;
            }}
            onPointerLeave={() => {
              if (clockPointer.current !== null) {
                clockPointer.current = null;
                clockGesture.current = initialClockGestureState;
              }
            }}
            onKeyDown={event => {
              if ((event.key !== 'Enter' && event.key !== ' ') || event.repeat) return;
              event.preventDefault();
              app.openScreensaver();
            }}
            onClick={event => {
              if (event.detail === 0 || clockReady.current) {
                clockReady.current = false;
                app.openScreensaver();
              }
            }}>
            {app.fmt.time(now, false)}<span>{app.fmt.ampm(now)}</span>
          </button>
          {greeting && <p class={styles.greeting} data-testid="noticeboard-greeting">
            {greeting.salutation}{greeting.names && <>{', '}<span>{greeting.names}</span></>}
          </p>}
        </header>
        <div class={styles.featureMain}><NextEvent app={app} event={next} today={now} active={active} /></div>
        <ClockWarning onOpen={() => app.openFloatingView({ kind: 'weather-details' })} />
        <NoticeboardWeather onOpen={() => app.openFloatingView({ kind: 'weather-details' })} />
      </section>
      <ListPreviews app={app} />
    </div>
  </>;
});
