import { render } from 'preact';
import { signal } from '@preact/signals';
import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks';
import { ClockWarning, NoticeboardWeather, WeatherDetails } from '../weather-ui';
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

function EventTitle({ title, app }: { title: string; app: Dashboard }) {
  const viewport = useRef<HTMLDivElement>(null);
  const scroll = useRef<HTMLParagraphElement>(null);
  const dialog = useRef<HTMLDialogElement>(null);
  const [canReveal, setCanReveal] = useState(false);

  useLayoutEffect(() => {
    const titleViewport = viewport.current;
    const titleScroll = scroll.current;
    if (!titleViewport || !titleScroll) return;

    const reducedMotion = matchMedia('(prefers-reduced-motion: reduce)');
    let timeout: number | undefined;
    let animation: Animation | undefined;

    function stop() {
      window.clearTimeout(timeout);
      animation?.cancel();
      titleViewport?.classList.remove('is-revealing');
    }

    function reveal(distance: number) {
      if (document.hidden || app.current !== 'home' || app.mode === 'ambient' || app.mode === 'night' || dialog.current?.open) {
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
  }, [title, app]);

  return <>
    <div class="p-nb-event-heading">
      <p class="p-kicker">Next event</p>
      {canReveal && <button type="button" class="p-heading-link" onClick={() => dialog.current?.showModal()}>Full title</button>}
    </div>
    <div class="p-nb-title-window" ref={viewport}>
      <p class="p-nb-event-title">{title}</p>
      <p class="p-nb-title-scroll" ref={scroll} aria-hidden="true">{title}</p>
    </div>
    <dialog class="calendar-dialog p-title-dialog" aria-labelledby="noticeboard-event-title" ref={dialog}>
      <section>
        <form method="dialog"><button class="p-button cal-dialog-close">Close</button></form>
        <h2 id="noticeboard-event-title">Event title</h2>
        <p>{title}</p>
      </section>
    </dialog>
  </>;
}

function NextEvent({ app, event, today }: { app: Dashboard; event?: CalendarEvent; today: Date }) {
  if (!event) return <div class="p-nb-date-feature">
    <span class="p-nb-date-day">{today.getDate()}{ordinate(today.getDate())}</span>
    <span class="p-nb-date-month">{app.fmt.month(today)}</span>
  </div>;
  return <div class="p-nb-event">
    <EventTitle title={event.title} app={app} />
    <p class="p-nb-event-time">{app.fmt.range(event.start, event.end)}</p>
    {event.loc && <p class="p-nb-event-location">{event.loc}</p>}
  </div>;
}

function ListPreviews({ app, lists }: { app: Dashboard; lists: NoticeboardLists }) {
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

function Noticeboard({ app, lists }: { app: Dashboard; lists: NoticeboardLists }) {
  const [weatherDetailsOpen, setWeatherDetailsOpen] = useState(false);
  const now = clock.value ?? app.now();
  const next = nextTimedEvent(calendarSnapshot.value.events, now, app.sameDay);

  useEffect(() => {
    function openDetails() { setWeatherDetailsOpen(true); }
    window.addEventListener('homehq-open-weather-details', openDetails);
    return () => window.removeEventListener('homehq-open-weather-details', openDetails);
  }, []);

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
        <div class="p-nb-feature-main"><NextEvent app={app} event={next} today={now} /></div>
        <ClockWarning onOpen={() => setWeatherDetailsOpen(true)} />
        <NoticeboardWeather onOpen={() => setWeatherDetailsOpen(true)} />
      </section>
      <ListPreviews key={listRevision.value} app={app} lists={lists} />
    </div>
    <WeatherDetails open={weatherDetailsOpen} onClose={() => setWeatherDetailsOpen(false)} />
  </>;
}

export function installNoticeboard(app: Dashboard) {
  const lists: NoticeboardLists = window.DATA;
  function show(root: HTMLElement) {
    if (app.current === 'home') render(<Noticeboard app={app} lists={lists} />, root);
  }

  app.register('home', {
    show,
    resume: show,
    hide() {
      const root = app.$('#view-home');
      if (root) render(null, root);
    },
  });
  app.on('minute', date => { clock.value = date; });
  app.on('data', () => { listRevision.value++; });
  app.on('weather', () => {
    if (app.current !== 'home') return;
    const root = app.$('#view-home');
    if (root) render(<Noticeboard app={app} lists={lists} />, root);
  });
}
