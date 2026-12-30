import { render } from 'preact';
import { useEffect, useRef, useState } from 'preact/hooks';
import type { ComponentChildren } from 'preact';
import type { Dashboard } from './calendar-types';
import {
  refreshWeather,
  searchWeatherPlaces,
  selectWeatherLocation,
  updateAutomaticLocation,
  weatherState,
} from './weather-client';
import type { TemperatureUnit, WeatherHour, WeatherPlace, WeatherState } from './weather-types';
import '../css/views/weather.css';

const conditionLabels: Record<number, string> = {
  0: 'Clear', 1: 'Mostly clear', 2: 'Partly cloudy', 3: 'Overcast',
  45: 'Fog', 48: 'Icy fog', 51: 'Light drizzle', 53: 'Drizzle', 55: 'Heavy drizzle',
  56: 'Freezing drizzle', 57: 'Heavy freezing drizzle', 61: 'Light rain', 63: 'Rain',
  65: 'Heavy rain', 66: 'Freezing rain', 67: 'Heavy freezing rain', 71: 'Light snow',
  73: 'Snow', 75: 'Heavy snow', 77: 'Snow grains', 80: 'Light showers',
  81: 'Rain showers', 82: 'Heavy showers', 85: 'Snow showers', 86: 'Heavy snow showers',
  95: 'Thunderstorm', 96: 'Storm with hail', 99: 'Heavy storm with hail',
};

function Icon({ name, size = 24 }: { name: string; size?: number }) {
  return <svg class="i" width={size} height={size} viewBox="0 0 24 24" fill="none"
    stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"
    aria-hidden="true" dangerouslySetInnerHTML={{ __html: window.ICONS[name] || '' }} />;
}

function conditionIcon(code: number, isDay: boolean) {
  if ((code === 0 || code === 1) && !isDay) return 'moon';
  if (code === 0 || code === 1) return 'sun';
  if (code === 2) return 'partly';
  if ([51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82].includes(code)) return 'rain';
  if ([95, 96, 99].includes(code)) return 'bolt';
  return 'cloud';
}

export function conditionLabel(code: number) {
  return conditionLabels[code] || 'Current weather';
}

export function WeatherIcon({ code, isDay, size = 30 }: { code: number; isDay: boolean; size?: number }) {
  return <span class="weather-icon"><Icon name={conditionIcon(code, isDay)} size={size} /></span>;
}

export function formatTemperature(value: number, unit: TemperatureUnit) {
  return `${Math.round(value)}°${unit === 'celsius' ? 'C' : 'F'}`;
}

export function formatWeatherTime(value: WeatherHour['time'], timezone?: string) {
  const date = new Date(typeof value === 'number' && value < 100000000000 ? value * 1000 : value);
  if (!Number.isFinite(date.getTime())) return 'Time unavailable';
  try {
    return new Intl.DateTimeFormat('en-US', { hour: 'numeric', timeZone: timezone || undefined }).format(date);
  } catch {
    return new Intl.DateTimeFormat('en-US', { hour: 'numeric' }).format(date);
  }
}

function formatTimestamp(value: number | null) {
  if (!value) return 'No successful update yet';
  const date = new Date(value < 100000000000 ? value * 1000 : value);
  if (!Number.isFinite(date.getTime())) return 'Not available';
  return new Intl.DateTimeFormat('en-US', {
    month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit',
  }).format(date);
}

function failureTitle(category: string | null) {
  if (category === 'location-permission' || category === 'location_permission') return 'Location permission is needed';
  if (category === 'location-not-found' || category === 'location_not_found') return 'Frame Location was not found';
  if (category === 'network' || category === 'no_internet') return 'No internet connection';
  return 'Weather service is unavailable';
}

function failureExplanation(category: string | null) {
  if (category === 'location-permission' || category === 'location_permission') {
    return 'Allow approximate location so HomeHQ can find weather for the frame.';
  }
  if (category === 'location-not-found' || category === 'location_not_found') {
    return 'Try automatic location again or search for a town, city, or postcode.';
  }
  if (category === 'network' || category === 'no_internet') {
    return 'Check the frame Wi-Fi connection, then try again.';
  }
  return 'HomeHQ could not obtain a valid Weather Snapshot. Try again in a few minutes.';
}

const stateCodes: Record<string, string> = {
  Alabama: 'AL', Alaska: 'AK', Arizona: 'AZ', Arkansas: 'AR', California: 'CA', Colorado: 'CO',
  Connecticut: 'CT', Delaware: 'DE', Florida: 'FL', Georgia: 'GA', Hawaii: 'HI', Idaho: 'ID',
  Illinois: 'IL', Indiana: 'IN', Iowa: 'IA', Kansas: 'KS', Kentucky: 'KY', Louisiana: 'LA',
  Maine: 'ME', Maryland: 'MD', Massachusetts: 'MA', Michigan: 'MI', Minnesota: 'MN',
  Mississippi: 'MS', Missouri: 'MO', Montana: 'MT', Nebraska: 'NE', Nevada: 'NV',
  'New Hampshire': 'NH', 'New Jersey': 'NJ', 'New Mexico': 'NM', 'New York': 'NY',
  'North Carolina': 'NC', 'North Dakota': 'ND', Ohio: 'OH', Oklahoma: 'OK', Oregon: 'OR',
  Pennsylvania: 'PA', 'Rhode Island': 'RI', 'South Carolina': 'SC', 'South Dakota': 'SD',
  Tennessee: 'TN', Texas: 'TX', Utah: 'UT', Vermont: 'VT', Virginia: 'VA', Washington: 'WA',
  'West Virginia': 'WV', Wisconsin: 'WI', Wyoming: 'WY', 'District of Columbia': 'DC',
};

export function compactLocationLabel(state: WeatherState) {
  if (!state.location) return 'Not set';
  const parts = state.location.label.split(',').map(part => part.trim());
  if (parts.length < 2) return state.location.label;
  const stateCode = stateCodes[parts[1]] || parts[1];
  return `${parts[0]}, ${stateCode}`;
}

function locationLabel(state: WeatherState) {
  if (!state.location) return 'Not set';
  return state.location.label || 'Approximate location';
}

function Attribution() {
  return <p class="weather-attribution">Weather data by <a href="https://open-meteo.com/"
    target="_blank" rel="noreferrer">Open-Meteo.com</a></p>;
}

export function NoticeboardWeather({ onOpen }: { onOpen: () => void }) {
  const state = weatherState.value;

  if (state.status === 'loading') {
    return <footer class="p-nb-weather weather-panel weather-panel--loading" aria-live="polite">
      <div class="weather-loading">
        <span class="weather-spinner" aria-hidden="true" />
        <strong>Checking weather…</strong>
      </div>
      <Attribution />
    </footer>;
  }

  if (state.status !== 'available' || !state.current) {
    return <footer class="p-nb-weather weather-panel weather-panel--unavailable">
      <div class="weather-unavailable">
        <WeatherIcon code={3} isDay size={32} />
        <div>
          <strong>Weather unavailable</strong>
          <p>{failureTitle(state.failureCategory)}</p>
        </div>
        <button type="button" class="weather-why" onClick={onOpen}>Why unavailable?</button>
      </div>
      <Attribution />
    </footer>;
  }

  return <footer class="p-nb-weather weather-panel">
    <div class="weather-current">
      <WeatherIcon code={state.current.conditionCode} isDay={state.current.isDay} size={38} />
      <div class="weather-current-copy">
        <strong>{formatTemperature(state.current.temperature, state.temperatureUnit)}</strong>
        <span>{conditionLabel(state.current.conditionCode)}</span>
      </div>
      <span class="weather-location" title={locationLabel(state)}>{compactLocationLabel(state)}</span>
    </div>
    <div class="weather-forecast" aria-label="Next four hourly forecasts">
      {state.hourly.slice(0, 4).map(hour => <div class="weather-hour" key={String(hour.time)}>
        <time>{formatWeatherTime(hour.time, state.location?.timezone)}</time>
        <WeatherIcon code={hour.conditionCode} isDay size={19} />
        <span>{Math.round(hour.temperature)}°</span>
        <small aria-label={`${Math.round(hour.precipitationProbability)} percent chance of precipitation`}>
          {Math.round(hour.precipitationProbability)}%
        </small>
      </div>)}
    </div>
    <div class="weather-panel-footer">
      <button type="button" class="weather-more" onClick={onOpen}>Weather details</button>
      <Attribution />
    </div>
  </footer>;
}

export function ClockWarning({ onOpen }: { onOpen?: () => void }) {
  const clock = weatherState.value.clock;
  if (!clock.warning) return null;
  const content = <><Icon name="clock" size={17} /><span>Clock needs attention</span></>;
  return onOpen
    ? <button type="button" class="weather-clock-notice" onClick={onOpen}>{content}</button>
    : <div class="weather-clock-notice" role="status">{content}</div>;
}

export function AmbientWeather() {
  const state = weatherState.value;
  if (state.status !== 'available' || !state.current) return null;
  return <div class="amb-wx weather-screen-weather">
    <WeatherIcon code={state.current.conditionCode} isDay={state.current.isDay} size={44} />
    <span class="num">{formatTemperature(state.current.temperature, state.temperatureUnit)}</span>
    <div class="weather-screen-details"><small>{conditionLabel(state.current.conditionCode)}</small>
      <span class="weather-screen-location">{compactLocationLabel(state)}</span></div>
  </div>;
}

export function NightWeather() {
  const state = weatherState.value;
  if (state.status !== 'available' || !state.current) return null;
  return <div class="nt-line weather-night-weather">
    <WeatherIcon code={state.current.conditionCode} isDay={state.current.isDay} size={24} />
    <span>{formatTemperature(state.current.temperature, state.temperatureUnit)}</span>
    <span class="weather-night-location">{compactLocationLabel(state)}</span>
  </div>;
}

function Modal({ open, onClose, children }: {
  open: boolean;
  onClose: () => void;
  children?: ComponentChildren;
}) {
  const dialog = useRef<HTMLDialogElement>(null);
  const closeButton = useRef<HTMLButtonElement>(null);
  const onCloseRef = useRef(onClose);
  onCloseRef.current = onClose;

  useEffect(() => {
    const element = dialog.current;
    if (!element) return;
    if (open && !element.open) element.showModal();
    if (!open && element.open) element.close();
    if (open) closeButton.current?.focus();
  }, [open]);

  useEffect(() => {
    function close(event: Event) { onCloseRef.current(); }
    window.addEventListener('homehq-close-weather-details', close);
    return () => window.removeEventListener('homehq-close-weather-details', close);
  }, []);

  return <dialog class="weather-dialog" ref={dialog} aria-labelledby="weather-details-title"
    onCancel={event => { event.preventDefault(); onClose(); }}
    onClick={event => { if (event.target === event.currentTarget) onClose(); }}>
    {open && <WeatherDetailsContent onClose={onClose} closeButton={closeButton} />}
  </dialog>;
}

function HourlyDetails({ hours, state }: { hours: WeatherHour[]; state: WeatherState }) {
  return <section class="weather-hourly" aria-labelledby="weather-hourly-title">
    <h3 id="weather-hourly-title">Next 12 hours</h3>
    <div class="weather-details-hours">
      {hours.slice(0, 12).map(hour => <div class="weather-details-hour" key={String(hour.time)}>
        <time>{formatWeatherTime(hour.time, state.location?.timezone)}</time>
        <WeatherIcon code={hour.conditionCode} isDay size={21} />
        <span>{formatTemperature(hour.temperature, state.temperatureUnit)}</span>
        <small>{Math.round(hour.precipitationProbability)}% precipitation</small>
      </div>)}
    </div>
  </section>;
}

function PlaceSearch() {
  const [query, setQuery] = useState('');
  const [places, setPlaces] = useState<WeatherPlace[]>([]);
  const [searched, setSearched] = useState(false);
  const [working, setWorking] = useState('');
  const [error, setError] = useState('');

  async function search(event: Event) {
    event.preventDefault();
    const searchQuery = query.trim();
    if (!searchQuery) return;
    setWorking('search');
    setError('');
    try {
      setPlaces(await searchWeatherPlaces(searchQuery));
      setSearched(true);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'Could not search for that place. Try again.');
    } finally {
      setWorking('');
    }
  }

  async function choose(place: WeatherPlace) {
    setWorking(String(place.id));
    setError('');
    try {
      await selectWeatherLocation(place.id);
      setPlaces([]);
      setSearched(false);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'Could not save that Frame Location. Try again.');
    } finally {
      setWorking('');
    }
  }

  return <section class="weather-place-search" aria-labelledby="weather-place-search-title">
    <h3 id="weather-place-search-title">Find a place</h3>
    <p>Search for a town, city, or postcode. Choose one result to save the Frame Location.</p>
    <form onSubmit={event => void search(event)}>
      <label class="weather-field-label" for="weather-place-query">Town, city, or postcode</label>
      <div class="weather-search-row">
        <input id="weather-place-query" value={query} placeholder="For example, Portland or 97205"
          autocomplete="off" onInput={event => setQuery(event.currentTarget.value)} onChange={event => setQuery(event.currentTarget.value)} />
        <button class="weather-action weather-action--solid" type="submit" disabled={Boolean(working) || !query.trim()}>
          {working === 'search' ? 'Searching…' : 'Search'}
        </button>
      </div>
    </form>
    {error && <p class="weather-error" role="alert">{error}</p>}
    {searched && !places.length && !error && <p class="weather-empty-results">No matching places. Check the spelling or try a nearby town.</p>}
    {places.length > 0 && <ul class="weather-place-list" aria-label="Frame Location results">
      {places.map(place => <li key={String(place.id)}>
        <button type="button" disabled={Boolean(working)} onClick={() => void choose(place)}>
          <span>
            <strong>{place.label}</strong>
            {place.detail && <small>{place.detail}</small>}
          </span>
          <span>{working === String(place.id) ? 'Saving…' : 'Use this place'}</span>
        </button>
      </li>)}
    </ul>}
    <p class="weather-provider-credit">Place data by <a href="https://www.geonames.org/"
      target="_blank" rel="noreferrer">GeoNames</a></p>
  </section>;
}

function WeatherDetailsContent({ onClose, closeButton }: {
  onClose: () => void;
  closeButton: preact.RefObject<HTMLButtonElement>;
}) {
  const state = weatherState.value;
  const [moreDetails, setMoreDetails] = useState(false);
  const [updateLocation, setUpdateLocation] = useState(false);
  const [working, setWorking] = useState('');
  const [actionError, setActionError] = useState('');

  async function run(action: 'retry' | 'automatic') {
    setWorking(action);
    setActionError('');
    try {
      if (action === 'retry') await refreshWeather();
      else await updateAutomaticLocation();
    } catch (failure) {
      setActionError(failure instanceof Error ? failure.message : 'The update failed. Try again.');
    } finally {
      setWorking('');
    }
  }

  return <section class="weather-details">
    <header class="weather-details-head">
      <div>
        <p class="weather-details-kicker">Frame weather</p>
        <h2 id="weather-details-title">Weather Details</h2>
        <p>{locationLabel(state)}</p>
      </div>
      <button ref={closeButton} type="button" class="weather-close" onClick={onClose} aria-label="Close Weather Details">
        <Icon name="x" size={25} />
      </button>
    </header>

    <div class="weather-details-summary" role="status">
      <span class="weather-summary-icon"><Icon name={state.status === 'available' ? 'check' : 'cloud'} size={26} /></span>
      <div>
        <strong>{state.status === 'available' ? 'Weather Snapshot available' : state.status === 'loading' ? 'Checking weather…' : failureTitle(state.failureCategory)}</strong>
        <p>{state.status === 'available' ? 'Current conditions and the next 12 hours are ready.' : failureExplanation(state.failureCategory)}</p>
      </div>
    </div>

    {state.status === 'available' && state.current && <>
      <div class="weather-details-current">
        <WeatherIcon code={state.current.conditionCode} isDay={state.current.isDay} size={52} />
        <strong>{formatTemperature(state.current.temperature, state.temperatureUnit)}</strong>
        <div>
          <span>{conditionLabel(state.current.conditionCode)}</span>
          <small>Wind {Math.round(state.current.windSpeed)} mph · Precipitation {state.current.precipitation} in</small>
        </div>
      </div>
      <HourlyDetails hours={state.hourly} state={state} />
    </>}

    <dl class="weather-facts">
      <div><dt>Frame Location</dt><dd>{locationLabel(state)}</dd></div>
      <div><dt>Last successful update</dt><dd>{formatTimestamp(state.lastSuccess)}</dd></div>
      <div><dt>Temperature Unit</dt><dd>{state.temperatureUnit === 'fahrenheit' ? 'Fahrenheit' : 'Celsius'}</dd></div>
    </dl>

    {state.clock.warning && <div class="weather-clock-warning" role="status">
      <Icon name="clock" size={22} />
      <div>
        <strong>Clock needs attention</strong>
        <p>{state.clock.detail || 'Check Android automatic time and time zone.'}</p>
      </div>
      <a class="weather-action" href="homehq://settings">Check time settings</a>
    </div>}

    <div class="weather-details-actions">
      <button type="button" class="weather-action weather-action--solid" disabled={Boolean(working) || state.status === 'loading'}
        onClick={() => void run('retry')}>
        {working === 'retry' || state.status === 'loading' ? 'Checking weather…' : 'Try again'}
      </button>
      <button type="button" class="weather-action" disabled={Boolean(working)} aria-expanded={updateLocation}
        onClick={() => setUpdateLocation(value => !value)}>Update location</button>
    </div>
    {actionError && <p class="weather-error" role="alert">{actionError}</p>}

    {updateLocation && <div class="weather-location-panel">
      <div class="weather-location-choice">
        <div>
          <strong>Find approximate location online</strong>
          <p>Use the internet connection for an approximate location. This shares the public IP address with ipwho.is. HomeHQ does not use Android location tracking.</p>
        </div>
        <button type="button" class="weather-action" disabled={Boolean(working)} onClick={() => void run('automatic')}>
          {working === 'automatic' ? 'Finding frame…' : 'Find approximate location online'}
        </button>
      </div>
      <PlaceSearch />
    </div>}

    <div class="weather-diagnostics">
      <button type="button" class="weather-diag-toggle" aria-expanded={moreDetails}
        aria-controls="weather-more-details" onClick={() => setMoreDetails(value => !value)}>
        More details <span aria-hidden="true">{moreDetails ? '−' : '+'}</span>
      </button>
      {moreDetails && <div class="weather-diag-body" id="weather-more-details">
        <p><strong>Status:</strong> {state.status}</p>
        <p><strong>Failure category:</strong> {state.failureCategory || 'None'}</p>
        <p><strong>Coordinates:</strong> {state.location ? `${state.location.latitude}, ${state.location.longitude}` : 'Not available'}</p>
        <p><strong>Weather timezone:</strong> {state.location?.timezone || 'Not available'}</p>
        <p><strong>Diagnostics:</strong> {state.diagnostics || 'No technical details available.'}</p>
        <p>HomeHQ sends Frame Location coordinates to Open-Meteo for weather. Internet-based location lookup shares the public IP address with ipwho.is only after an owner action. Open-Meteo states that free-service troubleshooting logs can contain coordinates and are deleted after 90 days.</p>
      </div>}
    </div>
    <p class="weather-provider-credit">Weather data by <a href="https://open-meteo.com/" target="_blank" rel="noreferrer">Open-Meteo.com</a>.
      Place data by <a href="https://www.geonames.org/" target="_blank" rel="noreferrer">GeoNames</a>.</p>
  </section>;
}

export function WeatherDetails({ open, onClose }: { open: boolean; onClose: () => void }) {
  return <Modal open={open} onClose={onClose} />;
}

export function installWeatherDetailsBridge(app: Dashboard) {
  let mounted: HTMLDivElement | null = null;
  app.openWeatherDetailsDialog = () => {
    if (mounted) return () => window.dispatchEvent(new Event('homehq-close-weather-details'));
    mounted = document.createElement('div');
    app.$('#stage')?.appendChild(mounted);
    render(<WeatherDetails open onClose={() => window.dispatchEvent(new Event('homehq-close-weather-details'))} />, mounted);
    return () => {
      if (!mounted) return;
      render(null, mounted);
      mounted.remove();
      mounted = null;
    };
  };
}

export function WeatherDetailsDialog({ onClose }: { app: Dashboard; onClose: () => void }) {
  return <WeatherDetails open onClose={onClose} />;
}

export function WeatherSettingsSection({ app }: { app: Dashboard }) {
  const state = weatherState.value;
  const [working, setWorking] = useState(false);
  const [error, setError] = useState('');

  async function retry() {
    setWorking(true);
    setError('');
    try {
      await refreshWeather();
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'Could not update weather. Try again.');
    } finally {
      setWorking(false);
    }
  }

  return <section class="weather-settings-section" aria-label="Frame Location and Weather Snapshot">
    <div class="weather-settings-row">
      <div>
        <strong>Frame Location</strong>
        <p>{locationLabel(state)}</p>
      </div>
      <span>{state.location?.source === 'manual' ? 'Selected place' : state.location ? 'Automatic' : 'Not set'}</span>
    </div>
    <div class="weather-settings-row">
      <div>
        <strong>Weather Snapshot</strong>
        <p>{state.status === 'available' ? conditionLabel(state.current?.conditionCode || 0) : state.status === 'loading' ? 'Checking weather…' : failureTitle(state.failureCategory)}</p>
      </div>
      <span class={`weather-status weather-status--${state.status}`}>
        {state.status === 'available' ? 'Available' : state.status === 'loading' ? 'Checking' : 'Unavailable'}
      </span>
    </div>
    <div class="weather-settings-row">
      <div><strong>Last successful update</strong><p>{formatTimestamp(state.lastSuccess)}</p></div>
      <button type="button" class="weather-action" disabled={working || state.status === 'loading'} onClick={() => void retry()}>
        {working || state.status === 'loading' ? 'Checking…' : 'Try again'}
      </button>
    </div>
    <div class="weather-settings-row">
      <div><strong>Location and provider details</strong><p>Correct the location or read the update explanation.</p></div>
      <button type="button" class="weather-action" onClick={() => app.openWeatherDetails?.()}>Update location</button>
    </div>
    {error && <p class="weather-error" role="alert">{error}</p>}
  </section>;
}
