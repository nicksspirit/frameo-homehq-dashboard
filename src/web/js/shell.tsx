import { render } from 'preact';
import { useLayoutEffect, useRef } from 'preact/hooks';
import { signal } from '@preact/signals';
import { dashboardClock } from './dashboard-clock';
import { displaySchedule } from './display-settings';
import type { Dashboard } from './calendar-types';
import { transitionShell, initialShellState, type PageView, type ShellState } from './core/shell-state';
import { initialClockGestureState, transitionClockGesture } from './core/clock-gesture';
import { Icon } from './components/primitives';
import { Screensaver } from './views/ambient';
import { WeatherDetailsPanel } from './weather-ui';
import { CalendarFloatingView } from './views/calendar';
import { PhotoGalleryFloatingView } from './views/photos';
import { PhotoUploadFloatingView } from './views/photo-upload';
import { ScriptureView } from './views/scripture';
import { TasksView } from './views/tasks';
import { ShoppingView } from './views/shopping';
import { ManageStores, ManageUsuals } from './views/shopping-management';
import { Noticeboard } from './views/noticeboard';
import { CalendarView } from './views/calendar';
import { PhotosView } from './views/photos';
import { SettingsView } from './views/settings';
import styles from './shell.module.css';

export const shellState = signal<ShellState>(initialShellState);
export const idleSeconds = signal(0);

const pages: Array<{ id: PageView; label: string; icon: 'home' | 'book' | 'calendar' | 'check' | 'photo' | 'cart' | 'sliders' }> = [
  { id: 'home', label: 'Today', icon: 'home' },
  { id: 'calendar', label: 'Calendar', icon: 'calendar' },
  { id: 'scripture', label: 'Scripture', icon: 'book' },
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
  const clockGesture = useRef(initialClockGestureState);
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

  function handleClockTap() {
    const transition = transitionClockGesture(clockGesture.current, { type: 'tap', now: performance.now() });
    clockGesture.current = transition.state;
    if (transition.effect === 'open-screensaver') app.openScreensaver();
  }

  function cancelClockGesture() {
    cancelClockHold();
    clockGesture.current = transitionClockGesture(clockGesture.current, { type: 'cancel' }).state;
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

  return <div class={styles.stage} data-mode={state.displayMode} data-page-view={state.pageView} data-calendar-v1 id="stage">
    <a class={styles.skipLink} href="#page-host" inert={screensaverActive} aria-hidden={screensaverActive}>Skip to content</a>
    <nav class={styles.rail} id="rail" aria-label="Sections" inert={screensaverActive} aria-hidden={screensaverActive}>
      {pages.filter(page => page.id !== 'settings').map(page => <button
        type="button" class={`${styles.railItem}${state.pageView === page.id ? ` ${styles.railItemActive}` : ''}`}
        data-go={page.id} aria-current={state.pageView === page.id ? 'page' : undefined}
        onPointerDown={event => { if (event.button === 0) app.go(page.id); }}
        onClick={event => { if (event.detail === 0) app.go(page.id); }}>
        <Icon name={page.icon} size={26} /><span>{page.label}</span>
      </button>)}
      <button type="button" class={styles.clock} id="railClock"
        aria-label="Clock. Double tap for the screensaver. Long press to toggle Night dashboard mode"
        onClick={event => event.preventDefault()}
        onPointerDown={event => {
          if (event.button !== 0) return;
          cancelClockHold();
          clockHold.current = setTimeout(() => {
            clockHold.current = null;
            const transition = transitionClockGesture(clockGesture.current, { type: 'hold' });
            clockGesture.current = transition.state;
            if (transition.effect === 'toggle-night-dashboard') toggleNightDashboard();
          }, 800);
        }}
        onPointerUp={() => {
          if (clockHold.current === null) return;
          cancelClockHold();
          handleClockTap();
        }}
        onPointerLeave={cancelClockGesture}
        onPointerCancel={cancelClockGesture}
        onKeyDown={event => {
          if ((event.key !== 'Enter' && event.key !== ' ') || event.repeat) return;
          event.preventDefault();
          handleClockTap();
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

    <main class={styles.views} id="page-host" tabIndex={-1} inert={screensaverActive} aria-hidden={screensaverActive}>
      {(['home', 'settings', 'calendar', 'scripture', 'tasks', 'shopping', 'photos'] as const).map(page =>
        <section class={`${styles.page}${page === 'photos' ? ` ${styles.pageBleed}` : ''}${state.pageView === page ? ` ${styles.pageActive}` : ''}`}
          id={`view-${page}`} data-view={page} aria-label={pages.find(item => item.id === page)?.label}
          role={page === 'settings' ? 'region' : undefined}
          tabIndex={page === 'settings' && state.pageView === page ? 0 : undefined}
          hidden={state.pageView !== page} aria-hidden={state.pageView !== page}>
          <div class={styles.pageContent} data-page-content>
            {page === 'scripture' && <ScriptureView />}
            {page === 'tasks' && <TasksView app={app} active={state.pageView === page} />}
            {page === 'shopping' && <ShoppingView app={app} active={state.pageView === page} />}
            {page === 'home' && <Noticeboard app={app} active={state.pageView === page} />}
            {page === 'calendar' && <CalendarView app={app} active={state.pageView === page} />}
            {page === 'photos' && <PhotosView app={app} active={state.pageView === page} />}
            {page === 'settings' && <SettingsView app={app} active={state.pageView === page} />}
          </div>
        </section>)}
    </main>

    <div class={styles.toasts} id="toasts" aria-live="polite" inert={screensaverActive} aria-hidden={screensaverActive}>
      {state.toast && <div class={`${styles.toast}${state.toast.tone === 'error' ? ` ${styles.toastError}` : ''}`} role="status">
        {state.toast.icon && <Icon name={state.toast.icon} size={20} />}
        <span class={styles.toastMessage}>{state.toast.message}</span>
        {state.toast.undo && <button class={styles.toastUndo} type="button" onClick={() => { state.toast?.undo?.(); app.toast(''); }}>Undo</button>}
      </div>}
    </div>

    <dialog ref={dialog} id="floating-dialog" data-floating-view={state.floatingView.kind}
      class={`${styles.dialog}${state.floatingView.kind === 'photo-gallery' ? ` ${styles.galleryDialog}` : ''}`} aria-label={floatingTitle(state)}
      onCancel={event => { event.preventDefault(); app.closeSheet(); }}
      onClick={event => { if (event.target === dialog.current) app.closeSheet(); }}>
      <div id="floating-view-content">
        {state.floatingView.kind === 'weather-details' && <WeatherDetailsPanel onClose={() => app.closeSheet()} />}
        {(state.floatingView.kind === 'calendar-event' || state.floatingView.kind === 'calendar-overlap') &&
          <CalendarFloatingView view={state.floatingView} close={() => app.closeSheet()} />}
        {state.floatingView.kind === 'photo-gallery' && <PhotoGalleryFloatingView app={app} close={() => app.closeSheet()} />}
        {state.floatingView.kind === 'photo-upload' && <PhotoUploadFloatingView close={() => app.closeSheet()} />}
        {state.floatingView.kind === 'manage-stores' && <ManageStores app={app} />}
        {state.floatingView.kind === 'manage-usuals' && <ManageUsuals app={app} />}
        {state.floatingView.kind === 'full-event-title' && <section class="sheet-pad">
          <h2 class="serif sheet-h">Full title</h2><p class="sheet-p">{state.floatingView.title}</p>
          <button type="button" class={styles.dialogClose} onClick={() => app.closeSheet()} aria-label="Close">×</button>
        </section>}
      </div>
    </dialog>
    {state.displayMode === 'ambient' && <button ref={ambientLayer} id="ambient" class={styles.ambientLayer} type="button" aria-label="Wake HomeHQ"
      onClick={() => app.wakeAmbient()}
      >
      <Screensaver app={app} screen="ambient" />
    </button>}
    {state.displayMode === 'night' && <><button ref={nightLayer} id="night" type="button" class={styles.nightLayer} aria-label="Open Night dashboard"
      onClick={() => app.wakeNight()}
      onKeyDown={event => {
        if ((event.key !== 'Enter' && event.key !== ' ') || event.repeat) return;
        event.preventDefault();
        app.wakeNight();
      }}><Screensaver app={app} screen="night" /></button>
      <button type="button" class={styles.showNightPhotos} onClick={() => app.showPhotosForNight()}>
        Show photos · {displaySchedule.value.manualAmbientMinutes} min
      </button></>}
  </div>;
}

function ClockReadout({ app }: { app: Dashboard }) {
  const time = dashboardClock.value;
  return <><b>{app.fmt.time(time, false)}</b><span>{app.fmt.ampm(time)}</span></>;
}

function floatingTitle(state: ShellState) {
  switch (state.floatingView.kind) {
    case 'weather-details': return 'Weather Details';
    case 'photo-gallery': return 'Photo Gallery';
    case 'photo-upload': return 'Upload photo';
    case 'calendar-event': return 'Calendar event';
    case 'calendar-overlap': return 'Overlapping calendar events';
    case 'full-event-title': return 'Full event title';
    case 'manage-stores': return 'Manage Stores';
    case 'manage-usuals': return 'Manage Usuals';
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
