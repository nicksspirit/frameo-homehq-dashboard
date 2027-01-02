import { signal, effect } from '@preact/signals';
import { dashboardClock } from './dashboard-clock';
import { frameApi } from './frame-api';
import { onHostSessionReady } from './host-session';
import { initialScriptureState, localScriptureDateKey, parseWeeklyScripture, transitionScripture, type ScriptureEvent, type ScriptureState } from './core/scripture';

export const scriptureState = signal<ScriptureState>(initialScriptureState);
let retryCurrent: (() => void) | null = null;

function dispatch(event: ScriptureEvent): void {
  scriptureState.value = transitionScripture(scriptureState.peek(), event);
}

export function startScriptureClient(): () => void {
  let disposed = false;
  let session: string | null = null;
  let dateKey = localScriptureDateKey(dashboardClock.peek());
  let revision = 0;
  let request: AbortController | null = null;
  let retryTimer: number | undefined;

  function cancel() {
    revision++;
    request?.abort();
    request = null;
    window.clearTimeout(retryTimer);
    retryTimer = undefined;
  }

  async function load(attempt = 0) {
    if (disposed || !session || request) return;
    const current = revision;
    const controller = new AbortController();
    request = controller;
    dispatch({ type: 'load' });
    const response = await frameApi<unknown>('/api/scripture/weekly', { signal: controller.signal });
    if (disposed || current !== revision) return;
    request = null;
    if (response.ok && response.value === null) {
      dispatch({ type: 'empty' });
      return;
    }
    const selection = response.ok ? parseWeeklyScripture(response.value) : null;
    if (selection) {
      dispatch({ type: 'loaded', selection });
      return;
    }
    dispatch({ type: 'failed' });
    const transient = !response.ok && (response.error.kind === 'network'
      || (response.error.kind === 'http' && response.error.status >= 500));
    if (transient && attempt < 2) {
      retryTimer = window.setTimeout(() => { retryTimer = undefined; void load(attempt + 1); }, 2000 * (attempt + 1));
    }
  }

  function refresh() {
    cancel();
    void load();
  }

  function observeDate(date: Date) {
    const next = localScriptureDateKey(date);
    if (next === dateKey) return;
    dateKey = next;
    refresh();
  }

  const stopSession = onHostSessionReady(ready => {
    if (ready.token === session) return;
    cancel();
    session = ready.token;
    dispatch({ type: 'reset' });
    void load();
  });
  const stopClock = effect(() => observeDate(dashboardClock.value));
  const onResume = () => {
    if (document.hidden) return;
    observeDate(new Date());
    if (session && scriptureState.peek().status === 'error' && retryTimer === undefined && !request) refresh();
  };
  document.addEventListener('visibilitychange', onResume);
  window.addEventListener('pageshow', onResume);
  window.addEventListener('focus', onResume);
  const clockCheck = window.setInterval(() => {
    if (!document.hidden) observeDate(new Date());
  }, 30000);
  const retry = () => { if (session && !request) refresh(); };
  retryCurrent = retry;

  return () => {
    disposed = true;
    cancel();
    stopSession();
    stopClock();
    window.clearInterval(clockCheck);
    document.removeEventListener('visibilitychange', onResume);
    window.removeEventListener('pageshow', onResume);
    window.removeEventListener('focus', onResume);
    if (retryCurrent === retry) retryCurrent = null;
  };
}

export function retryScripture(): void {
  retryCurrent?.();
}

