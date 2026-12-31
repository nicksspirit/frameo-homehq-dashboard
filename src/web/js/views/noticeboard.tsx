import { render } from 'preact';
import { signal } from '@preact/signals';
import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks';
import { ClockWarning, NoticeboardWeather } from '../weather-ui';
import { calendarSnapshot, nextTimedEvent } from '../calendar-client';
import type { CalendarEvent, Dashboard } from '../calendar-types';
import '../../css/views/noticeboard.css';

interface NoticeboardLists {
  chores: { id: string; title: string; done?: boolean; overdue?: boolean }[];
  groceries: { id: string; name: string; qty: number; store: string | null; done?: boolean }[];
  stores: { id: string; name: string }[];
}

const clock = signal<Date | null>(null);

const ordinals = ['th', 'st', 'nd', 'rd', 'th', 'th', 'th', 'th', 'th', 'th'];
const listRevision = signal(0);

function ordinate(day: number) {
  const teen = day % 100 >= 11 && day % 100 <= 13;
  return <span class="p-nb-date-ordinal">{teen ? 'th' : ordinals[day % 10]}</span>;
}

function EventTitle({ title, app, active }: { title: string; app: Dashboard; active: boolean }) {
  const viewport = useRef<HTMLDivElement>(null);
  const scroll = useRef<HTMLParagraphElement>(null);
  const [canReveal, setCanReveal] = useState(false);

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
      titleViewport?.classList.remove('is-revealing');
    }

    function reveal(distance: number) {
      if (document.hidden || app.current !== 'home' || app.mode === 'ambient' || app.mode === 'night') {
        timeout = window.setTimeout(() => reveal(distance), 10000);
        return;
      }
      titleViewport?.classList.add('is-revealing');
      animation = titleScroll?.animate([
        { transform: 'translateY(0)', offset: 0 },
        { transform: 'translateY(0)', offset: .1 },
        { transform: 'translateY(-' + distance + 'px)', offset: .85 },
        { transform: 'translateY(-' + distance + 'px)', offset: 1 },
      ], Math.max(6000, distance * 65));
      if (animation) {
        animation.onfinish = () => {
          titleViewport?.classList.remove('is-revealing');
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
    <div class="p-nb-event-heading">
      <p class="p-kicker">Next event</p>
      {canReveal && <button type="button" class="p-heading-link"
        onClick={() => app.openFloatingView?.({ kind: 'full-event-title', title })}>Full title</button>}
    </div>
    <div class="p-nb-title-window" ref={viewport}>
      <p class="p-nb-event-title">{title}</p>
      <p class="p-nb-title-scroll" ref={scroll} aria-hidden="true">{title}</p>
    </div>
  </>;
}

function NextEvent({ app, event, today, active }: { app: Dashboard; event?: CalendarEvent; today: Date; active: boolean }) {
  if (!event) return <div class="p-nb-date-feature">
    <span class="p-nb-date-day">{today.getDate()}{ordinate(today.getDate())}</span>
    <span class="p-nb-date-month">{app.fmt.month(today)}</span>
  </div>;
  return <div class="p-nb-event">
    <EventTitle title={event.title} app={app} active={active} />
    <p class="p-nb-event-time">{app.fmt.range(event.start, event.end)}</p>
    {event.loc && <p class="p-nb-event-location">{event.loc}</p>}
  </div>;
}

function ListPreviews({ app, lists, revision }: { app: Dashboard; lists: NoticeboardLists; revision: number }) {
  void revision;
  const tasks = lists.chores.filter(task => !task.done);
  const groceries = lists.groceries.filter(item => !item.done);
  return <section class="p-nb-register">
    <section class="p-nb-group p-nb-todo">
      <header class="p-nb-group-heading"><h2>To-do</h2>
        <button type="button" class="p-heading-link" aria-label="Open To-do list" onClick={() => app.go('tasks')}>Open list</button>
      </header>
      <ul class="p-nb-task-list">{tasks.length ? tasks.slice(0, 4).map(task =>
        <li key={task.id} class={'p-nb-task' + (task.overdue ? ' is-overdue' : '')}>
          <span class="p-nb-check" aria-hidden="true" />
          <span class="p-task-title">{task.title}</span>
          {task.overdue && <small class="p-task-age">Overdue</small>}
        </li>) : <li class="p-meta p-empty-row">No active tasks</li>}</ul>
    </section>
    <section class="p-nb-group p-nb-shopping">
      <header class="p-nb-group-heading"><h2>Shopping <span class="p-nb-count">{groceries.length}</span></h2>
        <button type="button" class="p-heading-link" aria-label="Open Shopping list" onClick={() => app.go('shopping')}>Open list</button>
      </header>
      <ul class="p-nb-shopping-list">{groceries.length ? groceries.slice(0, 8).map(item =>
        <li class="p-nb-shop-row" key={item.id}>
          <span class="p-nb-shop-name">{item.name}</span>
          <span class="p-nb-shop-qty">{item.qty}</span>
          <span class="p-nb-shop-store">{lists.stores.find(store => store.id === item.store)?.name}</span>
        </li>) : <li class="p-meta p-empty-row">No items to buy</li>}</ul>
    </section>
  </section>;
}

function Noticeboard({ app, lists, active }: { app: Dashboard; lists: NoticeboardLists; active: boolean }) {
  const now = clock.value ?? app.now();
  const next = nextTimedEvent(calendarSnapshot.value.events, now, app.sameDay);

  return <>
    <h1 class="p-visually-hidden">Today</h1>
    <div class="p-noticeboard">
      <section class="p-nb-feature" aria-label="Today at a glance">
        <header class="p-nb-clock">
          <button type="button" class="p-nb-clock-time" title="Double-tap to start Ambient"
            onDblClick={() => app.setMode('ambient')}
            onClick={event => { if (event.detail === 0) app.setMode('ambient'); }}>
            {app.fmt.time(now, false)}<span>{app.fmt.ampm(now)}</span>
          </button>
        </header>
        <div class="p-nb-feature-main"><NextEvent app={app} event={next} today={now} active={active} /></div>
        <ClockWarning onOpen={() => app.openWeatherDetails?.()} />
        <NoticeboardWeather onOpen={() => app.openWeatherDetails?.()} />
      </section>
      <ListPreviews revision={listRevision.value} app={app} lists={lists} />
    </div>
  </>;
}

export function installNoticeboard(app: Dashboard) {
  const lists: NoticeboardLists = window.DATA;
  function show(root: HTMLElement) {
    if (app.current === 'home') {
      clock.value = app.now();
      render(<Noticeboard app={app} lists={lists} active />, root);
    }
  }

  app.register('home', {
    show,
    resume: show,
    hide() { render(<Noticeboard app={app} lists={lists} active={false} />, app.$('#view-home [data-page-content]')); },
  });
  app.on('minute', date => { if (app.current === 'home') clock.value = date; });
  app.on('data', () => { if (app.current === 'home') listRevision.value++; });
}
