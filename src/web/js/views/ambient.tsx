import { render } from 'preact';
import { signal } from '@preact/signals';
import { useEffect, useRef } from 'preact/hooks';
import { calendarSnapshot, nextTimedEvent } from '../calendar-client';
import { nextAmbientStart, scheduledMode } from '../display-settings';
import type { Dashboard } from '../calendar-types';
import { AmbientWeather, ClockWarning, NightWeather } from '../weather-ui';

const activeMode = signal<Dashboard['mode']>('day');
const clock = signal<Date | null>(null);

function usePixelShift() {
  const panel = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const timer = window.setInterval(() => {
      if (!panel.current) return;
      const x = Math.round(Math.random() * 8 - 4);
      const y = Math.round(Math.random() * 8 - 4);
      panel.current.style.transform = 'translate(' + x + 'px,' + y + 'px)';
    }, 60000);
    return () => window.clearInterval(timer);
  }, []);
  return panel;
}

function AmbientScreen({ app }: { app: Dashboard }) {
  const stage = useRef<HTMLDivElement>(null);
  const panel = usePixelShift();
  const now = clock.value ?? app.now();
  const next = nextTimedEvent(calendarSnapshot.value.events, now, app.sameDay);
  const color = next?.color && CSS.supports('color', next.color) ? next.color : '#527364';

  useEffect(() => {
    if (!stage.current) return;
    const slideshow = new app.Slideshow(stage.current, { layout: 'cover', captions: false, interval: 14000 });
    slideshow.start();
    return () => slideshow.stop();
  }, [app]);

  return <>
    <div class="amb-stage" ref={stage} />
    <div class="amb-scrim" />
    <div class="amb-info" ref={panel}>
      <div class="amb-clock">
        <div class="amb-time num">{app.fmt.time(now, false)}</div>
        <div class="amb-date">{app.fmt.day(now)}, {app.fmt.month(now)} {now.getDate()}</div>
      </div>
      <div class="amb-right">
        <AmbientWeather />
        <ClockWarning />
        {next && <div class="amb-next" style={{ '--c': color }}>
          <i />{next.title} · {app.fmt.time(next.start)}
        </div>}
      </div>
    </div>
  </>;
}

function NightScreen({ app }: { app: Dashboard }) {
  const panel = usePixelShift();
  const now = clock.value ?? app.now();
  const start = nextAmbientStart(now);
  const next = nextTimedEvent(calendarSnapshot.value.events, start, app.sameDay, true);
  return <div class="nt-inner" ref={panel}>
    <div class="nt-time num">{app.fmt.time(now)}</div>
    <NightWeather />
    <ClockWarning />
    {next && <div class="nt-next">{app.fmt.time(next.start)} {next.title}</div>}
  </div>;
}

function Screensaver({ app, screen }: { app: Dashboard; screen: 'ambient' | 'night' }) {
  if (activeMode.value !== screen) return null;
  return screen === 'ambient' ? <AmbientScreen app={app} /> : <NightScreen app={app} />;
}

export function installScreensavers(app: Dashboard) {
  app.on('ready', () => {
    const ambient = app.$('#ambient');
    const night = app.$('#night');
    if (ambient) {
      render(<Screensaver app={app} screen="ambient" />, ambient);
      ambient.addEventListener('click', () => { app.setMode('day'); app.go('home'); });
    }
    if (night) {
      render(<Screensaver app={app} screen="night" />, night);
      night.addEventListener('click', () => app.setMode('nightdash'));
    }
  });
  let lastScheduled = scheduledMode(app.now());
  app.on('minute', date => {
    clock.value = date;
    const scheduled = scheduledMode(date);
    if (scheduled !== lastScheduled && (app.mode === 'ambient' || app.mode === 'night')) app.setMode(scheduled);
    lastScheduled = scheduled;
  });
  app.on('mode', mode => { activeMode.value = mode; });
}
