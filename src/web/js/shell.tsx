import { render } from 'preact';
import { useLayoutEffect, useRef } from 'preact/hooks';
import { signal } from '@preact/signals';
import type { Dashboard } from './calendar-types';
import { transitionShell, initialShellState, type PageView, type ShellState } from './core/shell-state';
import { Icon } from './components/primitives';
import { Screensaver } from './views/ambient';
import { WeatherDetailsPanel } from './weather-ui';
import { CalendarFloatingView } from './views/calendar';
import { PhotoGalleryFloatingView } from './views/photos';
import styles from './shell.module.css';

export const shellState = signal<ShellState>(initialShellState);
const shellClock = signal(new Date());
export const idleSeconds = signal(0);

const pages: Array<{ id: PageView; label: string; icon: 'home' | 'calendar' | 'check' | 'photo' | 'cart' | 'sliders' }> = [
  { id: 'home', label: 'Today', icon: 'home' },
  { id: 'calendar', label: 'Calendar', icon: 'calendar' },
  { id: 'tasks', label: 'To-do', icon: 'check' },
  { id: 'shopping', label: 'Shopping', icon: 'cart' },
  { id: 'photos', label: 'Photos', icon: 'photo' },
  { id: 'settings', label: 'Settings', icon: 'check' },
];

function DashboardShell({ app }: { app: Dashboard }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const dialogReturnFocus = useRef<HTMLElement | null>(null);
  const ambientLayer = useRef<HTMLButtonElement>(null);
  const nightLayer = useRef<HTMLButtonElement>(null);
  const focusBeforeScreensaver = useRef<HTMLElement | null>(null);
  const clockHold = useRef<ReturnType<typeof setTimeout> | null>(null);
  const state = shellState.value;
  const screensaverActive = state.displayMode === 'ambient' || state.displayMode === 'night';

  function cancelClockHold() {
    if (clockHold.current !== null) clearTimeout(clockHold.current);
    clockHold.current = null;
  }

  function toggleNightDashboard() {
    app.resetIdle();
    app.setMode(app.mode === 'nightdash' ? 'day' : 'nightdash');
  }

  useLayoutEffect(() => {
    const node = dialog.current;
    if (!node) return;
    if (state.floatingView.kind !== 'none' && !node.open) {
      dialogReturnFocus.current = document.activeElement as HTMLElement | null;
      node.showModal();
    }
    if (state.floatingView.kind === 'none' && node.open) {
      node.close();
      const previous = dialogReturnFocus.current;
      dialogReturnFocus.current = null;
      const visible = previous && previous !== document.body && previous !== document.documentElement
        && previous.isConnected && !previous.closest('[hidden], [inert]');
      (visible ? previous : document.querySelector<HTMLElement>('#rail [aria-current="page"], #railClock'))?.focus();
    }
  }, [state.floatingView]);

  useLayoutEffect(() => {
    if (screensaverActive) {
      if (!focusBeforeScreensaver.current) focusBeforeScreensaver.current = document.activeElement as HTMLElement | null;
      (state.displayMode === 'ambient' ? ambientLayer.current : nightLayer.current)?.focus();
      return;
    }
    if (focusBeforeScreensaver.current) {
      const previous = focusBeforeScreensaver.current;
      focusBeforeScreensaver.current = null;
      const visible = previous !== document.body && previous !== document.documentElement
        && previous.isConnected && !previous.closest('[hidden], [inert]');
      (visible ? previous : document.querySelector<HTMLElement>('#rail [aria-current="page"], #railClock'))?.focus();
    }
  }, [state.displayMode]);

  return <div class={styles.stage} data-mode={state.displayMode} data-calendar-v1 id="stage">
    <a class={styles.skipLink} href="#view-home" inert={screensaverActive} aria-hidden={screensaverActive}>Skip to content</a>
    <nav class={styles.rail} id="rail" aria-label="Sections" inert={screensaverActive} aria-hidden={screensaverActive}>
      {pages.filter(page => page.id !== 'settings').map(page => <button
        type="button" class={`${styles.railItem}${state.pageView === page.id ? ` ${styles.railItemActive}` : ''}`}
        data-go={page.id} aria-current={state.pageView === page.id ? 'page' : undefined}
        onPointerDown={event => { if (event.button === 0) app.go(page.id); }}
        onClick={event => { if (event.detail === 0) app.go(page.id); }}>
        <Icon name={page.icon} size={26} /><span>{page.label}</span>
      </button>)}
      <button type="button" class={styles.clock} id="railClock"
        aria-label="Clock. Long press to toggle Night dashboard mode"
        onPointerDown={event => {
          if (event.button !== 0) return;
          cancelClockHold();
          clockHold.current = setTimeout(() => {
            clockHold.current = null;
            toggleNightDashboard();
          }, 800);
        }}
        onPointerUp={cancelClockHold}
        onPointerLeave={cancelClockHold}
        onPointerCancel={cancelClockHold}
        onKeyDown={event => {
          if ((event.key !== 'Enter' && event.key !== ' ') || event.repeat) return;
          event.preventDefault();
          toggleNightDashboard();
        }}>
        <ClockReadout app={app} />
      </button>
      <button type="button" class={`${styles.railItem}${state.pageView === 'settings' ? ` ${styles.railItemActive}` : ''}`}
        data-go="settings" aria-current={state.pageView === 'settings' ? 'page' : undefined}
        onPointerDown={event => { if (event.button === 0) app.go('settings'); }}
        onClick={event => { if (event.detail === 0) app.go('settings'); }}>
        <Icon name="sliders" size={26} /><span>Settings</span>
      </button>
    </nav>

    <main class={styles.views} id="page-host" inert={screensaverActive} aria-hidden={screensaverActive}>
      {(['home', 'settings', 'calendar', 'tasks', 'shopping', 'photos'] as const).map(page =>
        <section class={`${styles.page}${page === 'photos' ? ` ${styles.pageBleed}` : ''}${state.pageView === page ? ` ${styles.pageActive}` : ''}`}
          id={`view-${page}`} data-view={page} aria-label={pages.find(item => item.id === page)?.label}
          hidden={state.pageView !== page} aria-hidden={state.pageView !== page}>
          <div class={styles.pageContent} data-page-content />
        </section>)}
    </main>

    <div class={styles.toasts} id="toasts" aria-live="polite" inert={screensaverActive} aria-hidden={screensaverActive}>
      {state.toast && <div class={`${styles.toast}${state.toast.tone === 'error' ? ` ${styles.toastError}` : ''}`} role="status">
        <span class={styles.toastMessage}>{state.toast.message}</span>
        {state.toast.undo && <button class={styles.toastUndo} type="button" onClick={() => { state.toast?.undo?.(); app.toast(''); }}>Undo</button>}
      </div>}
    </div>

    <dialog ref={dialog} id="floating-dialog" class={styles.dialog} aria-label={floatingTitle(state)}
      onCancel={event => { event.preventDefault(); app.closeSheet(); }}
      onClick={event => { if (event.target === dialog.current) app.closeSheet(); }}>
      <div id="floating-view-content">
        {state.floatingView.kind === 'weather-details' && <WeatherDetailsPanel onClose={() => app.closeSheet()} />}
        {(state.floatingView.kind === 'calendar-event' || state.floatingView.kind === 'calendar-overlap') &&
          <CalendarFloatingView view={state.floatingView} close={() => app.closeSheet()} />}
        {state.floatingView.kind === 'photo-gallery' && <PhotoGalleryFloatingView close={() => app.closeSheet()} />}
        {state.floatingView.kind === 'task-attribution' && <TaskAttributionView app={app} choreId={state.floatingView.choreId} />}
        {state.floatingView.kind === 'full-event-title' && <section class="sheet-pad">
          <h2 class="serif sheet-h">Full title</h2><p class="sheet-p">{state.floatingView.title}</p>
          <button type="button" class={styles.dialogClose} onClick={() => app.closeSheet()} aria-label="Close">×</button>
        </section>}
      </div>
    </dialog>
    {state.displayMode === 'ambient' && <button ref={ambientLayer} id="ambient" class={styles.ambientLayer} type="button" aria-label="Wake HomeHQ"
      onClick={() => { app.setMode('day'); app.go('home'); }}
      >
      <Screensaver app={app} screen="ambient" />
    </button>}
    {state.displayMode === 'night' && <button ref={nightLayer} id="night" type="button" class={styles.nightLayer} aria-label="Open Night dashboard"
      onClick={() => app.wakeNight()}
      onKeyDown={event => {
        if ((event.key !== 'Enter' && event.key !== ' ') || event.repeat) return;
        event.preventDefault();
        app.wakeNight();
      }}><Screensaver app={app} screen="night" /></button>}
  </div>;
}

function TaskAttributionView({ app, choreId }: { app: Dashboard; choreId: string }) {
  const chore = app.state.chores.find(item => item.id === choreId);
  if (!chore) return null;
  return <section class="sheet-pad" aria-labelledby="task-attribution-title">
    <div class="label">{chore.emoji} {app.esc(chore.title)}</div>
    <h2 class="serif sheet-h" id="task-attribution-title">Who did it?</h2>
    <div class="add-who add-who--big">
      {app.state.people.map(person => <button type="button" class="who-btn" data-by={person.id}
        style={app.pstyle(person)} onClick={() => {
          app.emit('task-attribution', { choreId, personId: person.id });
          app.closeSheet();
        }}>
        <span class="avatar" style={`${app.pstyle(person)}width:88px;height:88px;font-size:34px`}>{person.name[0]}</span><span>{person.name}</span>
      </button>)}
    </div>
    <button type="button" class={styles.dialogClose} onClick={() => app.closeSheet()} aria-label="Close">×</button>
  </section>;
}

function ClockReadout({ app }: { app: Dashboard }) {
  const time = shellClock.value;
  return <><b>{app.fmt.time(time, false)}</b><span>{app.fmt.ampm(time)}</span></>;
}

function floatingTitle(state: ShellState) {
  switch (state.floatingView.kind) {
    case 'weather-details': return 'Weather Details';
    case 'photo-gallery': return 'Photo Gallery';
    case 'calendar-event': return 'Calendar event';
    case 'calendar-overlap': return 'Overlapping calendar events';
    case 'full-event-title': return 'Full event title';
    case 'task-attribution': return 'Who did it?';
    default: return 'HomeHQ dialog';
  }
}

export function mountDashboardShell(app: Dashboard, root: Element) {
  render(<DashboardShell app={app} />, root);
}

export function dispatchShell(action: Parameters<typeof transitionShell>[1]) {
  const next = transitionShell({ ...shellState.value, idleSeconds: idleSeconds.value }, action);
  idleSeconds.value = next.idleSeconds;
  const changed = next.pageView !== shellState.value.pageView
    || next.displayMode !== shellState.value.displayMode
    || next.floatingView !== shellState.value.floatingView
    || next.toast !== shellState.value.toast;
  if (changed) shellState.value = next;
}

export function currentShellState() {
  return { ...shellState.value, idleSeconds: idleSeconds.value };
}

export function updateShellClock(now: Date) {
  shellClock.value = now;
}
