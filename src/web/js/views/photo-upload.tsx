import { useEffect, useMemo, useRef, useState } from 'preact/hooks';
import qrcode from 'qrcode-generator';
import { frameApi } from '../frame-api';
import { refreshPhotos } from '../photo-client';
import { FloatingCloseButton, Icon } from '../components/primitives';
import styles from './photo-upload.module.css';

interface UploadSession {
  active: boolean;
  sessionId?: string;
  url?: string;
  remainingSeconds: number;
  revision: number;
  error?: string;
}

let sessionCommands = Promise.resolve();
let activeUploadDeadline = 0;

export function frameUploadIsActive() {
  return performance.now() < activeUploadDeadline;
}

function queueSessionCommand<T>(command: () => Promise<T>): Promise<T> {
  const result = sessionCommands.then(command);
  sessionCommands = result.then(() => undefined, () => undefined);
  return result;
}

function qrPath(url: string) {
  const code = qrcode(0, 'M');
  code.addData(url, 'Byte');
  code.make();
  const size = code.getModuleCount();
  const cells: string[] = [];
  for (let row = 0; row < size; row++) {
    for (let column = 0; column < size; column++) {
      if (code.isDark(row, column)) cells.push(`M${column + 4} ${row + 4}h1v1h-1z`);
    }
  }
  return { size: size + 8, path: cells.join('') };
}

function UploadCode({ url }: { url: string }) {
  const code = useMemo(() => qrPath(url), [url]);
  return <svg class={styles.code} viewBox={`0 0 ${code.size} ${code.size}`} role="img" aria-label="Scan to open photo upload" shape-rendering="crispEdges">
    <rect width={code.size} height={code.size} fill="#ffffff" />
    <path d={code.path} fill="#000000" />
  </svg>;
}

function closeSession(id: string) {
  const query = new URLSearchParams({ sessionId: id });
  return frameApi<UploadSession>('/api/photos/upload-session?' + query, { method: 'DELETE' });
}

function duration(seconds: number) {
  const minutes = Math.floor(seconds / 60);
  return `${minutes}:${String(seconds % 60).padStart(2, '0')}`;
}

export function PhotoUploadFloatingView({ close }: { close: () => void }) {
  const [session, setSession] = useState<UploadSession | null>(null);
  const [remaining, setRemaining] = useState(0);
  const [busy, setBusy] = useState(true);
  const [error, setError] = useState('');
  const [receipt, setReceipt] = useState<number | null>(null);
  const startRef = useRef<(() => Promise<void>) | null>(null);
  const lifetime = useRef({ active: false, generation: 0, sessionId: '', revision: null as number | null, deadline: 0, busy: false, polling: false });

  useEffect(() => {
    if (receipt === null) return;
    const timeout = window.setTimeout(() => setReceipt(null), 8000);
    return () => window.clearTimeout(timeout);
  }, [receipt]);

  useEffect(() => {
    const state = lifetime.current;
    state.active = true;

    function apply(next: UploadSession) {
      if (state.revision !== null && next.revision > state.revision) {
        setReceipt(next.revision);
        void refreshPhotos();
      }
      state.revision = next.revision;
      state.sessionId = next.sessionId || '';
      state.deadline = performance.now() + Math.max(0, next.remainingSeconds) * 1000;
      activeUploadDeadline = next.active ? state.deadline : 0;
      setSession(next);
      setRemaining(Math.max(0, next.remainingSeconds));
      setError(next.error || '');
    }

    async function start() {
      if (state.busy) return;
      state.busy = true;
      const generation = ++state.generation;
      setBusy(true);
      setError('');
      const response = await queueSessionCommand(async () => {
        if (!state.active || generation !== state.generation) return null;
        const result = await frameApi<UploadSession>('/api/photos/upload-session', { method: 'POST' });
        if ((!state.active || generation !== state.generation) && result.ok && result.value?.sessionId) {
          await closeSession(result.value.sessionId);
          return null;
        }
        return result;
      });
      if (!state.active || generation !== state.generation) {
        if (response?.ok && response.value?.sessionId) {
          const sessionId = response.value.sessionId;
          void queueSessionCommand(() => closeSession(sessionId));
        }
        return;
      }
      state.busy = false;
      setBusy(false);
      if (!response || !response.ok || !response.value) {
        setSession(null);
        setError('Could not start photo upload. Check the frame Wi-Fi and storage, then try New code.');
        return;
      }
      apply(response.value);
    }

    async function poll() {
      if (!state.active || state.busy || state.polling || !state.sessionId) return;
      const generation = state.generation;
      state.polling = true;
      const response = await frameApi<UploadSession>('/api/photos/upload-session');
      state.polling = false;
      if (!state.active || generation !== state.generation) return;
      if (response.ok && response.value) apply(response.value);
      else setError('Cannot check the upload session. Check the frame connection.');
    }

    startRef.current = start;
    void start();
    const clock = window.setInterval(() => {
      setRemaining(Math.max(0, Math.ceil((state.deadline - performance.now()) / 1000)));
    }, 1000);
    const status = window.setInterval(() => { void poll(); }, 1000);
    return () => {
      startRef.current = null;
      state.active = false;
      activeUploadDeadline = 0;
      state.generation++;
      window.clearInterval(clock);
      window.clearInterval(status);
      if (state.sessionId) {
        const sessionId = state.sessionId;
        void queueSessionCommand(() => closeSession(sessionId)).then(() => refreshPhotos());
      } else {
        void refreshPhotos();
      }
    };
  }, []);

  const active = Boolean(session?.active && session.url && remaining > 0);
  const address = active && session?.url ? new URL(session.url).host : '';
  return <section class={styles.panel} aria-labelledby="upload-title">
    <header class={styles.header}>
      <h1 id="upload-title">Upload photo</h1>
      <FloatingCloseButton label="Close upload" onClose={close} />
    </header>
    <div class={styles.content}>
      <ol class={styles.steps} role="list">
        <li class={styles.wifiStep}><span>Connect your phone to the same Wi-Fi as the frame</span></li>
        <li>Scan the QR code with your camera</li>
        <li>Choose photos</li>
        <li>Send to frame</li>
      </ol>
      <div class={styles.receiptRegion} role="status">
        {receipt !== null && <div key={receipt} class={styles.receipt}>
          <span class={styles.receiptMark}><Icon name="check" size={23} /></span>
          <div><strong>Upload received</strong><span>Saved to Gallery</span></div>
        </div>}
      </div>
      <div class={styles.session}>
        {active && session?.url ? <>
          <div class={styles.print}><UploadCode url={session.url} /></div>
          <p class={styles.address}>{address}</p>
          <p class={styles.timer} role="timer">{duration(remaining)} remaining</p>
        </> : <p role="status">{busy ? 'Starting upload session…' : 'Upload code is unavailable or expired.'}</p>}
        {error && <p class={styles.error} role="alert">{error}</p>}
        <button type="button" class={styles.newCode} disabled={busy} onClick={() => { void startRef.current?.(); }}>New code</button>
      </div>
    </div>
  </section>;
}
