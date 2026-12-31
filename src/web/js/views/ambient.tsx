import { signal } from '@preact/signals';
import { useEffect, useRef } from 'preact/hooks';
import { calendarSnapshot, nextTimedEvent } from '../calendar-client';
import { nextAmbientStart, scheduledMode } from '../display-settings';
import type { Dashboard } from '../calendar-types';
import { SlideshowStage } from '../components/slideshow-stage';
import { ambientDeck } from '../slideshow-store';
import { AmbientWeather, ClockWarning, NightWeather } from '../weather-ui';
import styles from './ambient.module.css';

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
  const panel = usePixelShift();
  const now = clock.value ?? app.now();
  const next = nextTimedEvent(calendarSnapshot.value.events, now, app.sameDay);
  const color = next?.color && CSS.supports('color', next.color) ? next.color : '#527364';

  return <>
    <div class={styles.ambientStage}><SlideshowStage deck={ambientDeck} active intervalMs={14000} now={now} /></div>
    <div class={styles.ambientScrim} />
      <div class={styles.ambientInfo} data-testid="ambient-pixel-shift" ref={panel}>
      <div class={styles.ambientClock}>
        <div class={`${styles.ambientTime} num`}>{app.fmt.time(now, false)}</div>
        <div class={styles.ambientDate}>{app.fmt.day(now)}, {app.fmt.month(now)} {now.getDate()}</div>
      </div>
      <div class={styles.ambientRight}>
        <AmbientWeather />
        <ClockWarning />
        {next && <div class={styles.ambientNext} style={{ '--c': color }}>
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
  return <div class={styles.nightInner} ref={panel}>
    <div class={`${styles.nightTime} num`}>{app.fmt.time(now)}</div>
    <NightWeather />
    <ClockWarning />
    {next && <div class={styles.nightLine} data-testid="night-next">{app.fmt.time(next.start)} {next.title}</div>}
  </div>;
}

export function Screensaver({ app, screen }: { app: Dashboard; screen: 'ambient' | 'night' }) {
  return screen === 'ambient' ? <AmbientScreen app={app} /> : <NightScreen app={app} />;
}

export function installScreensavers(app: Dashboard) {
  let lastScheduled = scheduledMode(app.now());
  app.on('minute', date => {
    clock.value = date;
    const scheduled = scheduledMode(date);
    if (scheduled !== lastScheduled && (app.mode === 'ambient' || app.mode === 'night')) app.setMode(scheduled);
    lastScheduled = scheduled;
  });
}
