import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks';
import { displaySchedule, saveSchedule } from '../display-settings';
import { greetingPeriods, greetingSettings, saveGreeting } from '../greeting-settings';
import { onHostSessionReady } from '../host-session';
import { setTemperatureUnit, weatherState } from '../weather-client';
import { WeatherSettingsSection } from '../weather-ui';
import type { TemperatureUnit } from '../weather-types';
import type { Dashboard } from '../calendar-types';
import { Icon } from '../components/primitives';
import {
  brightnessState,
  deviceActionState,
  loadBrightness,
  previewBrightness,
  runDeviceAction,
  setBrightness,
  type DeviceAction,
} from '../device-settings-store';
import styles from './settings.module.css';

const actions: Array<[DeviceAction, string, string]> = [
  ['calendar', 'Change calendar', 'Connect or replace the public iCloud calendar.'],
  ['wifi', 'Change Wi-Fi', 'Choose or troubleshoot a network.'],
  ['android', 'Open Android settings', 'Change the frame’s system options.'],
  ['reload', 'Reload HomeHQ', 'Refresh the dashboard.'],
  ['launcher', 'Open frame launcher', 'Return to the frame’s home screen.'],
];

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
    setStatus(result.ok
      ? unit === 'fahrenheit' ? 'Fahrenheit selected.' : 'Celsius selected.'
      : result.error.message);
    setFailed(!result.ok);
    setSaving(null);
  }

  return <section class={`${styles.settingField} ${styles.temperatureField}`}>
    <span class={styles.settingFieldLabel}>Temperature Unit</span>
    <p>Use Fahrenheit or Celsius across all weather displays.</p>
    <div class={styles.settingsChoice} role="group" aria-label="Temperature Unit">
      {(['fahrenheit', 'celsius'] as const).map(unit => <button type="button" key={unit}
        aria-pressed={state.temperatureUnit === unit} disabled={saving !== null}
        onClick={() => void select(unit)}>{unit === 'fahrenheit' ? 'Fahrenheit (°F)' : 'Celsius (°C)'}</button>)}
    </div>
    {status && <span class={styles.settingFeedback} role={failed ? 'alert' : 'status'}>{status}</span>}
  </section>;
}

function ClockStatusSection({ app }: { app: Dashboard }) {
  const clock = weatherState.value.clock;
  const checked = clock.lastChecked ? new Date(clock.lastChecked) : null;
  const [checking, setChecking] = useState(false);
  const [error, setError] = useState('');

  async function checkTime() {
    setChecking(true);
    setError('');
    const result = await runDeviceAction('time');
    if (!result.ok) setError(result.error.message);
    setChecking(false);
  }

  return <section class={`${styles.clockStatus}${clock.warning ? ` ${styles.clockStatusWarning}` : ''}`} aria-labelledby="clock-status-title">
    <header class={styles.clockStatusHeading}>
      <span class={styles.clockStatusIcon}><Icon name="clock" size={34} /></span>
      <div><h2 id="clock-status-title">Clock Status</h2><p>{clock.warning ? 'Needs attention' : 'Using the frame’s Android time'}</p></div>
    </header>
    <div class={styles.clockStatusCopy}>
      <p>{clock.warning ? clock.detail || 'Android time or time zone needs attention.'
        : 'HomeHQ uses the Frameo’s Android time and time zone. It does not apply its own clock offset.'}</p>
      {checked && <p class={styles.clockStatusChecked}>Last checked {app.fmt.rel(checked)} at {app.fmt.time(checked)}</p>}
    </div>
    <button type="button" class={`${styles.pButton} p-button ${styles.clockSettingsButton}`} disabled={checking} onClick={() => void checkTime()}>
      {checking ? 'Checking time…' : 'Check time settings'}
    </button>
    {error && <p class={styles.settingsError} role="alert">{error}</p>}
  </section>;
}

function BrightnessField({ active }: { active: boolean }) {
  const state = brightnessState.value;
  const saveTimer = useRef<number | null>(null);
  const deferredLevel = useRef<number | null>(null);
  const loadStarted = useRef(false);

  useEffect(() => {
    return onHostSessionReady(() => {
      if (loadStarted.current) return;
      loadStarted.current = true;
      void loadBrightness();
    });
  }, []);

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

  function scheduleSave(level: number) {
    if (saveTimer.current !== null) window.clearTimeout(saveTimer.current);
    saveTimer.current = window.setTimeout(() => {
      saveTimer.current = null;
      deferredLevel.current = null;
      void setBrightness(level);
    }, 120);
  }

  function updateFromInput(level: number) {
    previewBrightness(level);
    deferredLevel.current = level;
    if (active) scheduleSave(level);
  }

  function useSystemBrightness() {
    if (saveTimer.current !== null) window.clearTimeout(saveTimer.current);
    saveTimer.current = null;
    deferredLevel.current = null;
    void setBrightness(0);
  }

  const ready = state.kind === 'ready';
  const display = ready ? state.display : 0;
  const error = state.kind === 'load-failed' ? state.error : state.kind === 'ready' ? state.error : undefined;
  return <section class={`${styles.settingField} ${styles.brightnessField}`} data-testid="brightness-field" aria-busy={ready && state.applying}>
    <label for="homehq-brightness">HomeHQ brightness</label>
    <p>Brightness changes and saves automatically.</p>
    <div class={styles.brightnessControl}>
      <div class={styles.brightnessSlider}>
        <input id="homehq-brightness" data-testid="brightness-slider" type="range" min="5" max="100"
          value={display || 65} disabled={!ready} onInput={event => updateFromInput(Number(event.currentTarget.value))}
          onChange={event => updateFromInput(Number(event.currentTarget.value))} />
        <output for="homehq-brightness" data-testid="brightness-output">{display ? `${display}%` : 'System'}</output>
      </div>
      <button type="button" class={`${styles.pButton} p-button`} disabled={!ready} onClick={useSystemBrightness}>Use system brightness</button>
    </div>
    {error && <span class={styles.settingFeedback} role="alert">{error}</span>}
    {ready && state.applying && <span class={styles.settingFeedback} role="status">Saving brightness…</span>}
  </section>;
}

function GreetingSettings() {
  const [draft, setDraft] = useState(greetingSettings.peek());
  const [feedback, setFeedback] = useState<{ message: string; failed: boolean } | null>(null);

  function update(value: typeof draft) {
    setDraft(value);
    setFeedback(null);
  }

  function save() {
    const result = saveGreeting(draft);
    if (result.ok) setDraft(greetingSettings.peek());
    setFeedback({ message: result.ok ? 'Greeting saved.' : result.error.message, failed: !result.ok });
  }

  return <form class={styles.quickSettings} aria-labelledby="noticeboard-greeting-title"
    onSubmit={event => { event.preventDefault(); save(); }}>
    <div class={styles.settingsSectionHeading}>
      <h2 id="noticeboard-greeting-title">Notice board greeting</h2>
    </div>
    <label class={styles.greetingSwitch}>
      <span>Show greeting</span>
      <input type="checkbox" role="switch" checked={draft.enabled}
        onChange={event => update({ ...draft, enabled: event.currentTarget.checked })} />
    </label>
    <div class={styles.greetingFields}>
      <div class={styles.greetingNames}>
        <label>First name <input type="text" value={draft.firstName} placeholder="Optional"
          onInput={event => update({ ...draft, firstName: event.currentTarget.value })} /></label>
        <label>Second name <input type="text" value={draft.secondName} placeholder="Optional"
          onInput={event => update({ ...draft, secondName: event.currentTarget.value })} /></label>
      </div>
      <div class={styles.greetingTimes}>
        {greetingPeriods.map(period => <label key={period}>
          {period[0].toUpperCase() + period.slice(1)} starts
          <input type="time" required value={draft.starts[period]}
            onInput={event => update({ ...draft, starts: { ...draft.starts, [period]: event.currentTarget.value } })} />
        </label>)}
      </div>
    </div>
    <footer class={styles.quickSettingsSave}>
      <p><strong>Local time</strong> The evening greeting stays on until morning.</p>
      <div><button type="submit" class={`${styles.pButton} p-button ${styles.settingsPrimary}`}>Save greeting</button></div>
    </footer>
    {feedback && <p class={feedback.failed ? styles.settingsError : styles.greetingFeedback}
      role={feedback.failed ? 'alert' : 'status'}>{feedback.message}</p>}
  </form>;
}

function QuickSettings({ app, active }: { app: Dashboard; active: boolean }) {
  const [draft, setDraft] = useState(displaySchedule.peek());
  const [status, setStatus] = useState('');
  const [failed, setFailed] = useState(false);

  function save() {
    const result = saveSchedule(draft);
    setStatus(result.ok ? 'Display settings saved.' : result.error.message);
    setFailed(!result.ok);
  }

  return <div class={styles.settingsStack}>
    <form class={styles.quickSettings} onSubmit={event => { event.preventDefault(); save(); }}>
      <div class={styles.settingsSectionHeading}><div><h2>Display</h2><p>Choose brightness and when the display changes.</p></div></div>
      <div class={styles.displayFields}>
        <BrightnessField active={active} />
        <section class={styles.settingField}><label for="screensaver-delay">Screensaver delay</label>
          <p>Wait time before the photo display starts.</p><div class={styles.compactInput}>
            <input id="screensaver-delay" type="number" min="1" max={draft.unit === 'minutes' ? 120 : 7200} value={draft.delay || ''} required
              onInput={event => setDraft({ ...draft, delay: Number(event.currentTarget.value) })} />
            <select aria-label="Delay unit" value={draft.unit} onChange={event => setDraft({ ...draft, unit: event.currentTarget.value as 'seconds' | 'minutes' })}>
              <option value="seconds">Seconds</option><option value="minutes">Minutes</option></select>
          </div>
        </section>
        <section class={styles.settingField}><label for="ambient-start">Daytime photos</label><p>Time to start the daytime photo display.</p>
          <input id="ambient-start" type="time" required value={draft.ambient} onInput={event => setDraft({ ...draft, ambient: event.currentTarget.value })} />
        </section>
        <section class={styles.settingField}><label for="night-start">Night display</label><p>Time to switch to the dim clock display.</p>
          <input id="night-start" type="time" required value={draft.night} onInput={event => setDraft({ ...draft, night: event.currentTarget.value })} />
        </section>
        <section class={styles.settingField}><label for="manual-ambient-minutes">Night photo duration</label>
          <p>Minutes to show photos after you select Show photos at night.</p>
          <input id="manual-ambient-minutes" type="number" min="1" max="120" required value={draft.manualAmbientMinutes || ''}
            onInput={event => setDraft({ ...draft, manualAmbientMinutes: Number(event.currentTarget.value) })} />
        </section>
      </div>
      <footer class={styles.quickSettingsSave}><p><strong>Local time</strong> Times follow the Frameo’s time zone.</p>
        <div><button type="submit" class={`${styles.pButton} p-button ${styles.settingsPrimary}`}>Save display</button>
          {status && <span role={failed ? 'alert' : 'status'}>{status}</span>}</div>
      </footer>
    </form>
    <GreetingSettings />
    <section class={styles.weatherSettingsCard} aria-labelledby="weather-settings-title">
      <div class={styles.settingsSectionHeading}><div><h2 id="weather-settings-title">Weather</h2><p>Choose the Frame Location and temperature display.</p></div></div>
      <div class={styles.weatherSettingsBody}><TemperatureUnitField /><WeatherSettingsSection app={app} /></div>
      <footer class={styles.weatherSettingsFooter}><p>Weather Details shows the current location, update status, and recovery controls.</p>
        <button type="button" class={`${styles.pButton} p-button`} onClick={() => app.openFloatingView({ kind: 'weather-details' })}>Weather Details</button></footer>
    </section>
  </div>;
}

export function SettingsView({ app, active }: { app: Dashboard; active: boolean }) {
  const action = deviceActionState.value;
  const [error, setError] = useState('');

  async function run(selected: DeviceAction) {
    setError('');
    const result = await runDeviceAction(selected);
    if (!result.ok) setError(result.error.message);
  }

  return <section class={`p-detail settings-page ${styles.settingsPage}`}>
    <header class={styles.settingsHeader}><div><h1>Settings</h1><p>Adjust the display, greeting, weather, or Frameo system.</p></div>
      <button type="button" class={`${styles.pButton} p-button`} onClick={() => app.go('home')}>Back to Today</button></header>
    <div class={styles.settingsLayout}><QuickSettings app={app} active={active} />
      <aside class={styles.settingsAside}><ClockStatusSection app={app} />
        <section class={styles.devicePanel}><div class={styles.settingsSectionHeading}><div><h2>Manage Frameo</h2><p>Calendar, connections, and system options.</p></div></div>
          <div class={styles.settingsActions}>{actions.map(([id, title, description]) => <button key={id} type="button"
            disabled={action.kind === 'running'} aria-busy={action.kind === 'running' && action.action === id}
            onClick={() => void run(id)}><span><strong>{title}</strong><small>{description}</small></span><b aria-hidden="true">›</b></button>)}</div>
          <p class={styles.deviceNote}>To return from Android Settings, tap <strong>Back to HomeHQ</strong>.</p>
          {error && <p role="alert" class={styles.settingsError}>{error}</p>}
        </section>
      </aside>
    </div>
  </section>;
}
