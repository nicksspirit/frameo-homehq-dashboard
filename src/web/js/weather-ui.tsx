import { useRef, useState } from 'preact/hooks';
import type { Dashboard } from './calendar-types';
import {
  refreshWeather,
  searchWeatherPlaces,
  selectWeatherLocation,
  updateAutomaticLocation,
  weatherState,
} from './weather-client';
import type { TemperatureUnit, WeatherHour, WeatherPlace, WeatherSnapshot } from './weather-types';
import styles from './weather.module.css';
import ambientStyles from './views/ambient.module.css';

type WeatherIconName = 'sun' | 'moon' | 'partly' | 'rain' | 'bolt' | 'cloud' | 'clock' | 'check' | 'close';
const iconPaths: Record<WeatherIconName, string[]> = {
  sun: ['M12 3v2', 'M12 19v2', 'M3 12h2', 'M19 12h2', 'm5.6 5.6 1.4 1.4', 'm17 17 1.4 1.4', 'm18.4 5.6-1.4 1.4', 'm7 17-1.4 1.4', 'M16 12a4 4 0 1 1-8 0 4 4 0 0 1 8 0'],
  moon: ['M20.5 14A8 8 0 0 1 10 3.5 8.5 8.5 0 1 0 20.5 14Z'],
  partly: ['M12 3v2', 'M4.9 4.9l1.4 1.4', 'M3 12h2', 'M16 8a4 4 0 0 0-7.5-1.8', 'M7 18h10a4 4 0 0 0 .4-8 5.5 5.5 0 0 0-10.6 1.1A3.5 3.5 0 0 0 7 18Z'],
  rain: ['M7 16h10a4 4 0 0 0 .4-8 5.5 5.5 0 0 0-10.6 1.1A3.5 3.5 0 0 0 7 16Z', 'm8 19-1 2', 'm13 19-1 2', 'm18 19-1 2'],
  bolt: ['M13 2 4 14h7l-1 8 10-13h-7l1-7Z'],
  cloud: ['M7 18h10a4 4 0 0 0 .4-8 5.5 5.5 0 0 0-10.6 1.1A3.5 3.5 0 0 0 7 18Z'],
  clock: ['M12 8v4l3 2', 'M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0Z'],
  check: ['m5 12 4 4L19 6'],
  close: ['m6 6 12 12', 'm18 6-12 12'],
};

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

function cx(names: string) {
  return names.split(' ').map(name => {
    const key = name.replace(/--([a-z0-9])/g, (_, letter: string) => letter.toUpperCase())
      .replace(/-([a-z0-9])/g, (_, letter: string) => letter.toUpperCase());
    return styles[key] ?? name;
  }).join(' ');
}

function Icon({ name, size = 24 }: { name: WeatherIconName; size?: number }) {
  return <svg class={styles.icon} width={size} height={size} viewBox="0 0 24 24" fill="none"
    stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
    {iconPaths[name].map(path => <path d={path} />)}
  </svg>;
}

function conditionIcon(code: number, isDay: boolean): WeatherIconName {
  if ((code === 0 || code === 1) && !isDay) return 'moon';
  if (code === 0 || code === 1) return 'sun';
  if (code === 2) return 'partly';
  if ([51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82].includes(code)) return 'rain';
  if ([95, 96, 99].includes(code)) return 'bolt';
  return 'cloud';
}

const conditionLabels: Record<number, string> = {
  0: 'Clear', 1: 'Mostly clear', 2: 'Partly cloudy', 3: 'Overcast', 45: 'Fog', 48: 'Icy fog',
  51: 'Light drizzle', 53: 'Drizzle', 55: 'Heavy drizzle', 56: 'Freezing drizzle', 57: 'Heavy freezing drizzle',
  61: 'Light rain', 63: 'Rain', 65: 'Heavy rain', 66: 'Freezing rain', 67: 'Heavy freezing rain',
  71: 'Light snow', 73: 'Snow', 75: 'Heavy snow', 77: 'Snow grains', 80: 'Light showers',
  81: 'Rain showers', 82: 'Heavy showers', 85: 'Snow showers', 86: 'Heavy snow showers',
  95: 'Thunderstorm', 96: 'Storm with hail', 99: 'Heavy storm with hail',
};

export function conditionLabel(code: number) {
  return conditionLabels[code] || 'Current weather';
}

export function WeatherIcon({ code, isDay, size = 30 }: { code: number; isDay: boolean; size?: number }) {
  return <span class={styles.weatherIcon}><Icon name={conditionIcon(code, isDay)} size={size} /></span>;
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
  return new Intl.DateTimeFormat('en-US', { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' }).format(date);
}

function failureTitle(reason: string) {
  if (reason === 'location-permission') return 'Location permission is needed';
  if (reason === 'location-not-found') return 'Frame Location was not found';
  if (reason === 'network') return 'No internet connection';
  return 'Weather service is unavailable';
}

function failureExplanation(reason: string) {
  if (reason === 'location-permission') return 'Allow approximate location so HomeHQ can find weather for the frame.';
  if (reason === 'location-not-found') return 'Try automatic location again or search for a town, city, or postcode.';
  if (reason === 'network') return 'Check the frame Wi-Fi connection, then try again.';
  return 'HomeHQ could not obtain a valid Weather Snapshot. Try again in a few minutes.';
}

export function compactLocationLabel(state: WeatherSnapshot) {
  if (!state.location) return 'Not set';
  const parts = state.location.label.split(',').map(part => part.trim());
  if (parts.length < 2) return state.location.label;
  return `${parts[0]}, ${stateCodes[parts[1]] || parts[1]}`;
}

function locationLabel(state: WeatherSnapshot) {
  return state.location?.label || 'Not set';
}

function Attribution() {
  return <p class={styles.weatherAttribution}>Weather data by <a href="https://open-meteo.com/" target="_blank" rel="noreferrer">Open-Meteo.com</a></p>;
}

function available(state: WeatherSnapshot) {
  return state.status.kind === 'available' ? state.status : null;
}

function failure(state: WeatherSnapshot) {
  return state.status.kind === 'unavailable' ? state.status : null;
}

export function NoticeboardWeather({ onOpen }: { onOpen: () => void }) {
  const state = weatherState.value;
  if (state.status.kind === 'loading') return <footer class={`p-nb-weather ${cx('weather-panel weather-panel--loading')}`} aria-live="polite">
    <div class={styles.weatherLoading}><span class={styles.weatherSpinner} aria-hidden="true" /><strong>Checking weather…</strong></div><Attribution />
  </footer>;
  const weatherFailure = failure(state);
  if (weatherFailure) return <footer class={`p-nb-weather ${cx('weather-panel weather-panel--unavailable')}`}>
    <div class={styles.weatherUnavailable}><WeatherIcon code={3} isDay size={32} /><div><strong>Weather unavailable</strong><p>{failureTitle(weatherFailure.reason)}</p></div>
      <button type="button" class={styles.weatherWhy} onClick={onOpen}>Why unavailable?</button></div><Attribution />
  </footer>;
  const weather = available(state);
  if (!weather) return null;
  return <footer class={`p-nb-weather ${styles.weatherPanel}`}>
    <div class={styles.weatherCurrent}><WeatherIcon code={weather.current.conditionCode} isDay={weather.current.isDay} size={38} />
      <div class={styles.weatherCurrentCopy}><strong>{formatTemperature(weather.current.temperature, state.temperatureUnit)}</strong><span>{conditionLabel(weather.current.conditionCode)}</span></div>
      <span class={styles.weatherLocation} title={locationLabel(state)}>{compactLocationLabel(state)}</span></div>
    <div class={styles.weatherForecast} aria-label="Next four hourly forecasts">
      {weather.hourly.slice(0, 4).map(hour => <div class={styles.weatherHour} data-testid="weather-preview-hour" key={String(hour.time)}>
        <time>{formatWeatherTime(hour.time, state.location?.timezone)}</time><WeatherIcon code={hour.conditionCode} isDay size={19} />
        <span>{Math.round(hour.temperature)}°</span><small aria-label={`${Math.round(hour.precipitationProbability)} percent chance of precipitation`}>{Math.round(hour.precipitationProbability)}%</small>
      </div>)}
    </div>
    <div class={styles.weatherPanelFooter}><button type="button" class={styles.weatherMore} onClick={onOpen}>Weather details</button><Attribution /></div>
  </footer>;
}

export function ClockWarning({ onOpen }: { onOpen?: () => void }) {
  const clock = weatherState.value.clock;
  if (!clock.warning) return null;
  const content = <><Icon name="clock" size={17} /><span>Clock needs attention</span></>;
  return onOpen ? <button type="button" class={styles.weatherClockNotice} onClick={onOpen}>{content}</button>
    : <div class={styles.weatherClockNotice} role="status">{content}</div>;
}

export function AmbientWeather() {
  const state = weatherState.value;
  const weather = available(state);
  if (!weather) return null;
  return <div class={`${ambientStyles.ambientWeather} ${styles.weatherScreenWeather}`}>
    <WeatherIcon code={weather.current.conditionCode} isDay={weather.current.isDay} size={44} />
    <span class="num">{formatTemperature(weather.current.temperature, state.temperatureUnit)}</span>
    <div class={styles.weatherScreenDetails}><small>{conditionLabel(weather.current.conditionCode)}</small><span class={styles.weatherScreenLocation}>{compactLocationLabel(state)}</span></div>
  </div>;
}

export function NightWeather() {
  const state = weatherState.value;
  const weather = available(state);
  if (!weather) return null;
  return <div class={`${ambientStyles.nightLine} ${styles.weatherNightWeather}`}>
    <WeatherIcon code={weather.current.conditionCode} isDay={weather.current.isDay} size={24} />
    <span>{formatTemperature(weather.current.temperature, state.temperatureUnit)}</span>
    <span class={styles.weatherNightLocation}>{compactLocationLabel(state)}</span>
  </div>;
}

function HourlyDetails({ hours, state }: { hours: WeatherHour[]; state: WeatherSnapshot }) {
  return <section class={styles.weatherHourly} aria-labelledby="weather-hourly-title"><h3 id="weather-hourly-title">Next 12 hours</h3>
    <div class={styles.weatherDetailsHours}>{hours.slice(0, 12).map(hour => <div class={styles.weatherDetailsHour} data-testid="weather-detail-hour" key={String(hour.time)}>
      <time>{formatWeatherTime(hour.time, state.location?.timezone)}</time><WeatherIcon code={hour.conditionCode} isDay size={21} />
      <span>{formatTemperature(hour.temperature, state.temperatureUnit)}</span><small>{Math.round(hour.precipitationProbability)}% precipitation</small>
    </div>)}</div>
  </section>;
}

type PlaceSearchState =
  | { kind: 'idle' }
  | { kind: 'searching' }
  | { kind: 'results'; places: WeatherPlace[] }
  | { kind: 'empty' }
  | { kind: 'error'; message: string }
  | { kind: 'saving'; placeId: string; places: WeatherPlace[] };

function PlaceSearch() {
  const [query, setQuery] = useState('');
  const [searchState, setSearchState] = useState<PlaceSearchState>({ kind: 'idle' });

  async function search(event: Event) {
    event.preventDefault();
    setSearchState({ kind: 'searching' });
    const result = await searchWeatherPlaces(query.trim());
    if (!result.ok) setSearchState({ kind: 'error', message: result.error.message });
    else if (result.value.length === 0) setSearchState({ kind: 'empty' });
    else setSearchState({ kind: 'results', places: result.value });
  }

  async function choose(place: WeatherPlace) {
    const places = searchState.kind === 'results' ? searchState.places : [];
    setSearchState({ kind: 'saving', placeId: String(place.id), places });
    const result = await selectWeatherLocation(place.id);
    if (result.ok) setSearchState({ kind: 'idle' });
    else setSearchState({ kind: 'error', message: result.error.message });
  }

  const working = searchState.kind === 'searching' || searchState.kind === 'saving';
  const places = searchState.kind === 'results' || searchState.kind === 'saving' ? searchState.places : [];
  const error = searchState.kind === 'error' ? searchState.message : '';

  return <section class={styles.weatherPlaceSearch} aria-labelledby="weather-place-search-title">
    <h3 id="weather-place-search-title">Find a place</h3>
    <p>Search for a town, city, or postcode. Choose one result to save the Frame Location.</p>
    <form onSubmit={event => void search(event)}>
      <label class={styles.weatherFieldLabel} for="weather-place-query">Town, city, or postcode</label>
      <div class={styles.weatherSearchRow}><input id="weather-place-query" value={query} placeholder="For example, Portland or 97205"
        autocomplete="off" required aria-invalid={Boolean(error)} aria-describedby={error ? 'weather-place-error' : undefined}
        onInput={event => setQuery(event.currentTarget.value)} />
        <button class={`${styles.weatherAction} ${styles.weatherActionSolid}`} type="submit" disabled={working}>{searchState.kind === 'searching' ? 'Searching…' : 'Search'}</button>
      </div>
    </form>
    {error && <p class={styles.weatherError} id="weather-place-error" role="alert">{error}</p>}
    {searchState.kind === 'empty' && <p class={styles.weatherEmptyResults}>No matching places. Check the spelling or try a nearby town.</p>}
    {places.length > 0 && <ul class={styles.weatherPlaceList} aria-label="Frame Location results">{places.map(place => <li key={String(place.id)}>
      <button type="button" disabled={working} onClick={() => void choose(place)}><span><strong>{place.label}</strong>{place.detail && <small>{place.detail}</small>}</span>
        <span>{searchState.kind === 'saving' && searchState.placeId === String(place.id) ? 'Saving…' : 'Use this place'}</span></button>
    </li>)}</ul>}
    <p class={styles.weatherProviderCredit}>Place data by <a href="https://www.geonames.org/" target="_blank" rel="noreferrer">GeoNames</a></p>
  </section>;
}

export function WeatherDetailsContent({ onClose, closeButton }: {
  onClose: () => void;
  closeButton: preact.RefObject<HTMLButtonElement>;
}) {
  const state = weatherState.value;
  const weather = available(state);
  const weatherFailure = failure(state);
  const [moreDetails, setMoreDetails] = useState(false);
  const [updateLocation, setUpdateLocation] = useState(false);
  const [working, setWorking] = useState('');
  const [actionError, setActionError] = useState('');

  async function run(action: 'retry' | 'automatic') {
    setWorking(action);
    setActionError('');
    const result = action === 'retry' ? await refreshWeather() : await updateAutomaticLocation();
    if (!result.ok) setActionError(result.error.message);
    setWorking('');
  }

  return <section class={styles.weatherDetails}>
    <header class={styles.weatherDetailsHead}><div><p class={styles.weatherDetailsKicker}>Frame weather</p><h2 id="weather-details-title">Weather Details</h2><p>{locationLabel(state)}</p></div>
      <button ref={closeButton} type="button" class={styles.weatherClose} onClick={onClose} aria-label="Close Weather Details"><Icon name="close" size={25} /></button>
    </header>
    <div class={styles.weatherDetailsSummary} role="status"><span class={styles.weatherSummaryIcon}><Icon name={weather ? 'check' : 'cloud'} size={26} /></span><div>
      <strong>{weather ? 'Weather Snapshot available' : state.status.kind === 'loading' ? 'Checking weather…' : failureTitle(weatherFailure?.reason ?? 'weather-service')}</strong>
      <p>{weather ? 'Current conditions and the next 12 hours are ready.' : failureExplanation(weatherFailure?.reason ?? 'weather-service')}</p>
    </div></div>

    {weather && <><div class={styles.weatherDetailsCurrent}><WeatherIcon code={weather.current.conditionCode} isDay={weather.current.isDay} size={52} />
      <strong>{formatTemperature(weather.current.temperature, state.temperatureUnit)}</strong><div><span>{conditionLabel(weather.current.conditionCode)}</span>
        <small>Wind {Math.round(weather.current.windSpeed)} mph · Precipitation {weather.current.precipitation} in</small></div></div>
      <HourlyDetails hours={weather.hourly} state={state} /></>}

    <dl class={styles.weatherFacts}><div><dt>Frame Location</dt><dd>{locationLabel(state)}</dd></div>
      <div><dt>Last successful update</dt><dd>{formatTimestamp(state.lastSuccess)}</dd></div>
      <div><dt>Temperature Unit</dt><dd>{state.temperatureUnit === 'fahrenheit' ? 'Fahrenheit' : 'Celsius'}</dd></div></dl>

    {state.clock.warning && <div class={styles.weatherClockWarning} role="status"><Icon name="clock" size={22} /><div>
      <strong>Clock needs attention</strong><p>{state.clock.detail || 'Check Android automatic time and time zone.'}</p></div>
      <a class={styles.weatherAction} href="homehq://settings">Check time settings</a>
    </div>}
    <div class={styles.weatherDetailsActions}><button type="button" class={`${styles.weatherAction} ${styles.weatherActionSolid}`}
      disabled={Boolean(working) || state.status.kind === 'loading'} onClick={() => void run('retry')}>{working === 'retry' || state.status.kind === 'loading' ? 'Checking weather…' : 'Try again'}</button>
      <button type="button" class={styles.weatherAction} disabled={Boolean(working)} aria-expanded={updateLocation}
        onClick={() => setUpdateLocation(value => !value)}>Update location</button></div>
    {actionError && <p class={styles.weatherError} role="alert">{actionError}</p>}
    {updateLocation && <div class={styles.weatherLocationPanel}><div class={styles.weatherLocationChoice}><div>
      <strong>Find approximate location online</strong><p>Use the internet connection for an approximate location. This shares the public IP address with ipwho.is. HomeHQ does not use Android location tracking.</p></div>
      <button type="button" class={styles.weatherAction} disabled={Boolean(working)} onClick={() => void run('automatic')}>{working === 'automatic' ? 'Finding frame…' : 'Find approximate location online'}</button>
    </div><PlaceSearch /></div>}
    <div class={styles.weatherDiagnostics}><button type="button" class={styles.weatherDiagToggle} aria-expanded={moreDetails}
      aria-controls="weather-more-details" onClick={() => setMoreDetails(value => !value)}>More details <span aria-hidden="true">{moreDetails ? '−' : '+'}</span></button>
      {moreDetails && <div class={styles.weatherDiagBody} id="weather-more-details"><p><strong>Status:</strong> {state.status.kind}</p>
        <p><strong>Failure category:</strong> {weatherFailure?.reason || 'None'}</p>
        <p><strong>Coordinates:</strong> {state.location ? `${state.location.latitude}, ${state.location.longitude}` : 'Not available'}</p>
        <p><strong>Weather timezone:</strong> {state.location?.timezone || 'Not available'}</p>
        <p><strong>Diagnostics:</strong> {weatherFailure?.diagnostics || 'No technical details available.'}</p>
        <p>HomeHQ sends Frame Location coordinates to Open-Meteo for weather. Internet-based location lookup shares the public IP address with ipwho.is only after an owner action. Open-Meteo states that free-service troubleshooting logs can contain coordinates and are deleted after 90 days.</p>
      </div>}</div>
    <p class={styles.weatherProviderCredit}>Weather data by <a href="https://open-meteo.com/" target="_blank" rel="noreferrer">Open-Meteo.com</a>. Place data by <a href="https://www.geonames.org/" target="_blank" rel="noreferrer">GeoNames</a>.</p>
  </section>;
}

export function WeatherDetailsPanel({ onClose }: { onClose: () => void }) {
  const closeButton = useRef<HTMLButtonElement>(null);
  return <WeatherDetailsContent onClose={onClose} closeButton={closeButton} />;
}

export function WeatherDetails({ open, onClose }: { open: boolean; onClose: () => void }) {
  return open ? <WeatherDetailsPanel onClose={onClose} /> : null;
}

export function installWeatherDetailsBridge(app: Dashboard) {
  app.openWeatherDetailsDialog = () => {
    app.openFloatingView?.({ kind: 'weather-details' });
    return () => app.closeSheet();
  };
}

export function WeatherDetailsDialog({ onClose }: { app: Dashboard; onClose: () => void }) {
  return <WeatherDetailsPanel onClose={onClose} />;
}

export function WeatherSettingsSection({ app }: { app: Dashboard }) {
  const state = weatherState.value;
  const weather = available(state);
  const weatherFailure = failure(state);
  const [working, setWorking] = useState(false);
  const [error, setError] = useState('');

  async function retry() {
    setWorking(true);
    setError('');
    const result = await refreshWeather();
    if (!result.ok) setError(result.error.message);
    setWorking(false);
  }

  return <section class={styles.weatherSettingsSection} aria-label="Frame Location and Weather Snapshot">
    <div class={styles.weatherSettingsRow}><div><strong>Frame Location</strong><p>{locationLabel(state)}</p></div>
      <span>{state.location?.source === 'manual' ? 'Selected place' : state.location ? 'Automatic' : 'Not set'}</span></div>
    <div class={styles.weatherSettingsRow}><div><strong>Weather Snapshot</strong><p>{weather ? conditionLabel(weather.current.conditionCode)
      : state.status.kind === 'loading' ? 'Checking weather…' : failureTitle(weatherFailure?.reason ?? 'weather-service')}</p></div>
      <span class={styles.weatherStatus} data-testid="weather-status">{weather ? 'Available' : state.status.kind === 'loading' ? 'Checking' : 'Unavailable'}</span></div>
    <div class={styles.weatherSettingsRow}><div><strong>Last successful update</strong><p>{formatTimestamp(state.lastSuccess)}</p></div>
      <button type="button" class={styles.weatherAction} disabled={working || state.status.kind === 'loading'} onClick={() => void retry()}>{working || state.status.kind === 'loading' ? 'Checking…' : 'Try again'}</button></div>
    <div class={styles.weatherSettingsRow}><div><strong>Location and provider details</strong><p>Correct the location or read the update explanation.</p></div>
      <button type="button" class={styles.weatherAction} onClick={() => app.openWeatherDetails?.()}>Update location</button></div>
    {error && <p class={styles.weatherError} role="alert">{error}</p>}
  </section>;
}
