import { render } from 'preact';
import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks';
import { displaySchedule, saveSchedule } from '../display-settings';
import { setTemperatureUnit, weatherState } from '../weather-client';
import { WeatherSettingsSection } from '../weather-ui';
import type { TemperatureUnit } from '../weather-types';
import type { Dashboard } from '../calendar-types';
import { frameApi } from '../frame-api';
import { err, ok, type Result } from '../result';
import { onHostSessionReady } from '../host-session';
import '../../css/views/settings.css';

const actions = [
  ['calendar', 'Change calendar', 'Connect or replace the public iCloud calendar.'],
  ['wifi', 'Change Wi-Fi', 'Choose or troubleshoot a network.'],
  ['android', 'Open Android settings', 'Change the frame’s system options.'],
  ['reload', 'Reload HomeHQ', 'Refresh the dashboard.'],
  ['launcher', 'Open frame launcher', 'Return to the frame’s home screen.'],
] as const;

interface SettingsClientError { message: string; }

async function deviceSettings<T>(path: string, method = 'GET'): Promise<Result<T, SettingsClientError>> {
  if (!path.trim()) return err({ message: 'A settings path is required.' });
  const response = await frameApi<T>('/api/settings/' + path, { method: method as 'GET' | 'POST' });
  if (!response.ok) return err({ message: 'Unable to reach the frame. Check Wi-Fi and try again.' });
  if (response.value === null) return err({ message: 'The frame returned an empty settings response.' });
  return ok(response.value);
}

async function deviceAction(action: string, level?: number): Promise<Result<void, SettingsClientError>> {
  if (!action.trim()) return err({ message: 'Choose a settings action.' });
  if (level !== undefined && (!Number.isFinite(level) || level < 0 || level > 100)) {
    return err({ message: 'Brightness must be between 0 and 100.' });
  }
  const query = new URLSearchParams({ action });
  if (level !== undefined) query.set('level', String(level));
  const response = await deviceSettings<{ error?: string }>('action?' + query, 'POST');
  if (!response.ok) return response;
  if (response.value.error) return err({ message: response.value.error });
  return ok(undefined);
}

function TemperatureUnitField() {
  const state = weatherState.value;
  const [saving, setSaving] = useState<TemperatureUnit | null>(null);
  const [status, setStatus] = useState('');
  const [failed, setFailed] = useState(false);

  async function select(unit: TemperatureUnit) {
    if (unit === state.temperatureUnit || saving) return;
    setSaving(unit);
    setStatus('');
    setFailed(false);
    const result = await setTemperatureUnit(unit);
    if (result.ok) {
      setStatus(unit === 'fahrenheit' ? 'Fahrenheit selected.' : 'Celsius selected.');
    } else {
      setStatus(result.error.message || 'Unable to save the Temperature Unit. Try again.');
      setFailed(true);
    }
    setSaving(null);
  }

  return <section class="setting-field temperature-field">
    <span class="setting-field-label">Temperature Unit</span>
    <p>Use Fahrenheit or Celsius across all weather displays.</p>
    <div class="settings-choice" role="group" aria-label="Temperature Unit">
      {(['fahrenheit', 'celsius'] as const).map(unit => <button type="button" key={unit}
        aria-pressed={state.temperatureUnit === unit} disabled={saving !== null}
        onClick={() => void select(unit)}>{unit === 'fahrenheit' ? 'Fahrenheit (°F)' : 'Celsius (°C)'}</button>)}
    </div>
    {status && <span class="setting-feedback" role={failed ? 'alert' : 'status'}>{status}</span>}
  </section>;
}

function ClockStatusSection({ app, checkTime }: { app: Dashboard; checkTime: () => Promise<void> }) {
  const clock = weatherState.value.clock;
  const checked = clock.lastChecked ? new Date(clock.lastChecked) : null;
  return <section class={`clock-status${clock.warning ? ' is-warning' : ''}`} aria-labelledby="clock-status-title">
    <header class="clock-status-heading">
      <div class="clock-status-icon" aria-hidden="true" dangerouslySetInnerHTML={{ __html: app.icon('clock', 26) }} />
      <div><h2 id="clock-status-title">Clock Status</h2>
        <p>{clock.warning ? 'Needs attention' : 'Using the frame’s Android time'}</p></div>
    </header>
    <div class="clock-status-copy">
      <p>{clock.warning
        ? clock.detail || 'Android time or time zone needs attention.'
        : 'HomeHQ uses the Frameo’s Android time and time zone. It does not apply its own clock offset.'}</p>
      {checked && <p class="clock-status-checked">Last checked {app.fmt.rel(checked)} at {app.fmt.time(checked)}</p>}
    </div>
    <button type="button" class="p-button clock-settings-button" onClick={() => void checkTime()}>
      Check time settings
    </button>
  </section>;
}

function BrightnessField({ active }: { active: boolean }) {
  const [brightness, setBrightness] = useState(0);
  const [ready, setReady] = useState(false);
  const [applying, setApplying] = useState(false);
  const [error, setError] = useState('');
  const applied = useRef(0);
  const pending = useRef(Promise.resolve());
  const saveTimer = useRef<number | null>(null);
  const deferredLevel = useRef<number | null>(null);

  useEffect(() => () => {
    if (saveTimer.current !== null) window.clearTimeout(saveTimer.current);
  }, []);

  useLayoutEffect(() => {
    if (!active) {
      if (saveTimer.current !== null) window.clearTimeout(saveTimer.current);
      saveTimer.current = null;
      return;
    }
    if (deferredLevel.current !== null) scheduleSave(deferredLevel.current);
  }, [active]);

  useEffect(() => {
    let active = true;
    let requested = false;
    async function readBrightness() {
      if (requested) return;
      requested = true;
      const result = await deviceSettings<{ brightness: number }>('brightness');
      if (!result.ok || !Number.isFinite(result.value?.brightness)
        || result.value.brightness < 0 || result.value.brightness > 100) {
        requested = false;
        if (active) setError(result.ok
          ? 'The frame returned an invalid brightness value.'
          : result.error.message || 'Unable to read brightness. Reopen Settings to try again.');
        return;
      }
      if (active) {
        applied.current = result.value.brightness;
        setBrightness(result.value.brightness);
        setReady(true);
      }
    }
    const disconnect = onHostSessionReady(() => { void readBrightness(); });
    return () => {
      active = false;
      disconnect();
    };
  }, []);

  function apply(level: number) {
    if (saveTimer.current !== null) window.clearTimeout(saveTimer.current);
    saveTimer.current = null;
    deferredLevel.current = null;
    setBrightness(level);
    setApplying(true);
    setError('');
    const update = pending.current.then(async () => {
      const result = await deviceAction('brightness', level);
      if (!result.ok) {
        if (pending.current === update) {
          setBrightness(applied.current);
          setError(result.error.message || 'Unable to change brightness. Try again.');
        }
      } else {
        applied.current = level;
      }
      if (pending.current === update) setApplying(false);
    });
    pending.current = update;
  }

  function updateFromInput(level: number) {
    setBrightness(level);
    setApplying(true);
    setError('');
    deferredLevel.current = level;
    if (active) scheduleSave(level);
  }

  function scheduleSave(level: number) {
    if (saveTimer.current !== null) window.clearTimeout(saveTimer.current);
    saveTimer.current = window.setTimeout(() => {
      saveTimer.current = null;
      apply(level);
    }, 120);
  }

  return <section class="setting-field brightness-field" aria-busy={applying}>
    <label for="homehq-brightness">HomeHQ brightness</label>
    <p>Brightness changes and saves automatically.</p>
    <div class="brightness-control">
      <div class="brightness-slider">
        <input id="homehq-brightness" type="range" min="5" max="100" value={brightness || 65}
          disabled={!ready}
          onInput={event => updateFromInput(Number(event.currentTarget.value))}
          onChange={event => apply(Number(event.currentTarget.value))} />
        <output for="homehq-brightness">{brightness ? brightness + '%' : 'System'}</output>
      </div>
      <button type="button" class="p-button" disabled={!ready}
        onClick={() => apply(0)}>Use system brightness</button>
    </div>
    {error && <span class="setting-feedback" role="alert">{error}</span>}
  </section>;
}

function QuickSettings({ app, active }: { app: Dashboard; active: boolean }) {
  const [draft, setDraft] = useState(displaySchedule.peek());
  const [status, setStatus] = useState('');
  const [failed, setFailed] = useState(false);

  function save() {
    const result = saveSchedule(draft);
    if (result.ok) {
      setStatus('Display settings saved.');
      setFailed(false);
    } else {
      setStatus(result.error.message);
      setFailed(true);
    }
  }

  return <div class="settings-stack">
    <form class="quick-settings" onSubmit={event => { event.preventDefault(); save(); }}>
      <div class="settings-section-heading">
        <div><h2>Display</h2><p>Choose brightness and when the display changes.</p></div>
      </div>
      <div class="display-fields">
        <BrightnessField active={active} />
        <section class="setting-field">
          <label for="screensaver-delay">Screensaver delay</label>
          <p>Wait time before the photo display starts.</p>
          <div class="compact-input">
            <input id="screensaver-delay" type="number" min="1" max={draft.unit === 'minutes' ? 120 : 7200}
              value={draft.delay || ''} required onInput={event => setDraft({ ...draft, delay: Number(event.currentTarget.value) })} />
            <select aria-label="Delay unit" value={draft.unit}
              onChange={event => setDraft({ ...draft, unit: event.currentTarget.value as 'seconds' | 'minutes' })}>
              <option value="seconds">Seconds</option><option value="minutes">Minutes</option>
            </select>
          </div>
        </section>
        <section class="setting-field">
          <label for="ambient-start">Daytime photos</label>
          <p>Time to start the daytime photo display.</p>
          <input id="ambient-start" type="time" required value={draft.ambient}
            onInput={event => setDraft({ ...draft, ambient: event.currentTarget.value })} />
        </section>
        <section class="setting-field">
          <label for="night-start">Night display</label>
          <p>Time to switch to the dim clock display.</p>
          <input id="night-start" type="time" required value={draft.night}
            onInput={event => setDraft({ ...draft, night: event.currentTarget.value })} />
        </section>
      </div>
      <footer class="quick-settings-save">
        <p><strong>Local time</strong> Times follow the Frameo’s time zone.</p>
        <div><button type="submit" class="p-button settings-primary">Save display</button>
          {status && <span role={failed ? 'alert' : 'status'}>{status}</span>}</div>
      </footer>
    </form>
    <section class="weather-settings-card" aria-labelledby="weather-settings-title">
      <div class="settings-section-heading">
        <div><h2 id="weather-settings-title">Weather</h2><p>Choose the Frame Location and temperature display.</p></div>
      </div>
      <div class="weather-settings-body">
        <TemperatureUnitField />
        <WeatherSettingsSection app={app} />
      </div>
      <footer class="weather-settings-footer">
        <p>Weather Details shows the current location, update status, and recovery controls.</p>
        <button type="button" class="p-button" onClick={() => app.openWeatherDetails?.()}>Weather Details</button>
      </footer>
    </section>
  </div>;
}

function SettingsView({ app, active }: { app: Dashboard; active: boolean }) {
  const [pending, setPending] = useState('');
  const [error, setError] = useState('');

  async function run(action: string) {
    setPending(action);
    setError('');
    const result = await deviceAction(action);
    if (!result.ok) setError(result.error.message || 'Unable to open that setting. Try again.');
    setPending('');
  }

  return <section class="p-detail settings-page">
    <header class="settings-header">
      <div><h1>Settings</h1><p>Adjust the display, weather, or Frameo system.</p></div>
      <button type="button" class="p-button" onClick={() => app.go('home')}>Back to Today</button>
    </header>
    <div class="settings-layout">
      <QuickSettings app={app} active={active} />
      <aside class="settings-aside">
        <ClockStatusSection app={app} checkTime={() => run('time')} />
        <section class="device-panel">
          <div class="settings-section-heading"><div><h2>Manage Frameo</h2><p>Calendar, connections, and system options.</p></div></div>
          <div class="settings-actions">
            {actions.map(([id, title, description]) => <button key={id} type="button"
              disabled={Boolean(pending)} onClick={() => run(id)}>
              <span><strong>{title}</strong><small>{description}</small></span><b aria-hidden="true">›</b>
            </button>)}
          </div>
          <p class="device-note">To return from Android Settings, tap <strong>Back to HomeHQ</strong>.</p>
          {error && <p role="alert" class="settings-error">{error}</p>}
        </section>
      </aside>
    </div>
  </section>;
}

export function installSettingsView(app: Dashboard) {
  const show = (root: HTMLElement) => {
    if (app.current === 'settings') render(<SettingsView app={app} active />, root);
  };
  app.register('settings', {
    show, resume: show,
    hide() {
      render(<SettingsView app={app} active={false} />, app.$('#view-settings [data-page-content]'));
    },
  });
}
