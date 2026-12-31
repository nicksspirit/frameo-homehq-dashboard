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
  const state = shellState.value;
  const time = app.now();

  useLayoutEffect(() => {
    const node = dialog.current;
    if (!node) return;
    if (state.floatingView.kind !== 'none' && !node.open) node.showModal();
    if (state.floatingView.kind === 'none' && node.open) node.close();
  }, [state.floatingView]);

  return <div class={styles.stage} data-mode={state.displayMode} id="stage">
    <a class={styles.skipLink} href="#view-home">Skip to content</a>
    <nav class={styles.rail} id="rail" aria-label="Sections">
      {pages.filter(page => page.id !== 'settings').map(page => <button
        type="button" class={`${styles.railItem}${state.pageView === page.id ? ` ${styles.railItemActive}` : ''}`}
        data-go={page.id} aria-current={state.pageView === page.id ? 'page' : undefined}
        onPointerDown={event => { if (event.button === 0) app.go(page.id); }}
        onClick={event => { if (event.detail === 0) app.go(page.id); }}>
        <Icon name={page.icon} size={26} /><span>{page.label}</span>
      </button>)}
      <button type="button" class={styles.clock} id="railClock"
        aria-label="Clock. Long press to toggle Night dashboard mode">
        <b>{app.fmt.time(time, false)}</b><span>{app.fmt.ampm(time)}</span>
      </button>
      <button type="button" class={`${styles.railItem}${state.pageView === 'settings' ? ` ${styles.railItemActive}` : ''}`}
        data-go="settings" aria-current={state.pageView === 'settings' ? 'page' : undefined}
        onPointerDown={event => { if (event.button === 0) app.go('settings'); }}
        onClick={event => { if (event.detail === 0) app.go('settings'); }}>
        <Icon name="sliders" size={26} /><span>Settings</span>
      </button>
    </nav>

    <main class={styles.views} id="page-host">
      {(['home', 'settings', 'calendar', 'tasks', 'shopping', 'photos'] as const).map(page =>
        <section class={`${styles.page}${page === 'photos' ? ` ${styles.pageBleed}` : ''}${state.pageView === page ? ` ${styles.pageActive}` : ''}`}
          id={`view-${page}`} data-view={page} aria-label={pages.find(item => item.id === page)?.label}
          hidden={state.pageView !== page} aria-hidden={state.pageView !== page}>
          <div data-page-content />
        </section>)}
    </main>

    <div class={styles.toasts} id="toasts" aria-live="polite">
      {state.toast && <div class={`${styles.toast}${state.toast.tone === 'error' ? ` ${styles.toastError}` : ''}`} role="status">
        <span class={styles.toastMessage} dangerouslySetInnerHTML={{ __html: state.toast.message }} />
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
        {state.floatingView.kind === 'full-event-title' && <section class="sheet-pad">
          <h2 class="serif sheet-h">Full title</h2><p class="sheet-p">{state.floatingView.title}</p>
          <button type="button" class={styles.legacyClose} onClick={() => app.closeSheet()} aria-label="Close">×</button>
        </section>}
        {state.floatingView.kind === 'legacy' && <>
          <button class={styles.legacyClose} type="button" aria-label="Close" onClick={() => app.closeSheet()}>×</button>
          <div data-legacy-floating class={`${styles.legacyPanel} ${state.floatingView.className}`}
            dangerouslySetInnerHTML={{ __html: state.floatingView.content }} />
        </>}
      </div>
    </dialog>
    {state.displayMode === 'ambient' && <div id="ambient" class={styles.ambientLayer} role="button" tabIndex={0} aria-label="Wake HomeHQ"
      onClick={() => { app.setMode('day'); app.go('home'); }}
      onKeyDown={event => { if (event.key === 'Enter' || event.key === ' ') { event.preventDefault(); app.setMode('day'); app.go('home'); } }}>
      <Screensaver app={app} screen="ambient" />
    </div>}
    {state.displayMode === 'night' && <button id="night" type="button" class={styles.nightLayer} aria-label="Open Night dashboard"
      onClick={() => app.setMode('nightdash')}><Screensaver app={app} screen="night" /></button>}
  </div>;
}

function floatingTitle(state: ShellState) {
  switch (state.floatingView.kind) {
    case 'weather-details': return 'Weather Details';
    case 'photo-gallery': return 'Photo Gallery';
    case 'calendar-event': return 'Calendar event';
    case 'calendar-overlap': return 'Overlapping calendar events';
    case 'full-event-title': return 'Full event title';
    case 'legacy': return 'HomeHQ dialog';
    default: return 'HomeHQ dialog';
  }
}

export function mountDashboardShell(app: Dashboard, root: Element) {
  render(<DashboardShell app={app} />, root);
}

export function dispatchShell(action: Parameters<typeof transitionShell>[1]) {
  shellState.value = transitionShell(shellState.value, action);
}
