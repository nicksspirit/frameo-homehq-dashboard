export const FRAME_ORIGIN = 'http://127.0.0.1:8765';
export const CALENDAR_READY_EVENT = 'homehq-calendar-ready';
export const CALENDAR_SOURCE_CHANGED_EVENT = 'homehq-calendar-source-changed';
export const SESSION_HEADER = 'X-Home-HQ-Session';

export interface HostSession {
  readonly origin: string;
  readonly token: string | null;
}

declare global {
  interface Window { homeHQCalendarSession?: string; }
}

export function readHostSession(windowRef: Window = window): HostSession {
  const origin = windowRef.location.origin;
  const token = origin === FRAME_ORIGIN ? windowRef.homeHQCalendarSession ?? null : null;
  return { origin, token };
}

export function onHostSessionReady(listener: (session: HostSession) => void, windowRef: Window = window): () => void {
  const connect = () => {
    const session = readHostSession(windowRef);
    if (session.token) listener(session);
  };
  windowRef.addEventListener(CALENDAR_READY_EVENT, connect);
  connect();
  return () => windowRef.removeEventListener(CALENDAR_READY_EVENT, connect);
}
