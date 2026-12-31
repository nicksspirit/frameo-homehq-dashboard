import { signal } from '@preact/signals';
import type { Dashboard } from './calendar-types';
import { frameApi } from './frame-api';
import { err, ok, type Result } from './result';
import { weatherPlaceSearchError } from './core/response-errors';
import { FRAME_ORIGIN, onHostSessionReady, readHostSession } from './host-session';
import {
  initialWeatherState,
  type TemperatureUnit,
  type WeatherPlace,
  type WeatherState,
} from './weather-types';

let app: Dashboard | undefined;
let started = false;
let connected = false;
let pendingRead: Promise<Result<void, WeatherClientError>> | null = null;
let pollTimer: number | undefined;

export const weatherState = signal<WeatherState>(initialWeatherState);

export interface WeatherClientError {
  category: 'network' | 'weather-service';
  message: string;
}

export function parseWeatherPlaces(payload: unknown): Result<WeatherPlace[], WeatherClientError> {
  if (payload && typeof payload === 'object' && !Array.isArray(payload)) {
    const object = payload as Record<string, unknown>;
    const error = weatherPlaceSearchError(payload);
    if (error) return err({ category: 'weather-service', message: error });
    if (Array.isArray(object.places)) return ok(object.places as WeatherPlace[]);
    if (Array.isArray(object.results)) return ok(object.results as WeatherPlace[]);
  }
  if (Array.isArray(payload)) return ok(payload as WeatherPlace[]);
  return err({ category: 'weather-service', message: 'Place search returned an invalid response.' });
}

function stateFromPayload(value: unknown): WeatherState | null {
  if (!value || typeof value !== 'object') return null;
  const object = value as Record<string, unknown>;
  const candidate = object.weather && typeof object.weather === 'object'
    ? object.weather as Record<string, unknown>
    : object;
  if (candidate.status !== 'loading' && candidate.status !== 'available' && candidate.status !== 'unavailable') return null;
  if (candidate.status === 'available') {
    if (!candidate.location || !candidate.current || !Array.isArray(candidate.hourly)) return null;
  }
  if (candidate.temperatureUnit !== 'fahrenheit' && candidate.temperatureUnit !== 'celsius') return null;
  return candidate as unknown as WeatherState;
}

function normalizedCategory(category: string | null) {
  if (category === 'location_permission') return 'location-permission';
  if (category === 'location_not_found') return 'location-not-found';
  if (category === 'no_internet') return 'network';
  return category;
}

function applyWeather(state: WeatherState) {
  const previous = weatherState.peek();
  weatherState.value = {
    ...state,
    hourly: Array.isArray(state.hourly) ? state.hourly : [],
    clock: state.clock || previous.clock,
    failureCategory: normalizedCategory(state.failureCategory),
  };
  app?.emit('weather', weatherState.value);
}

function unavailable(category: string, diagnostics: string) {
  const previous = weatherState.peek();
  weatherState.value = {
    ...previous,
    status: 'unavailable',
    current: null,
    hourly: [],
    failureCategory: category,
    diagnostics,
  };
  app?.emit('weather', weatherState.value);
}

async function api(path: string, method = 'GET'): Promise<Result<unknown, WeatherClientError>> {
  const response = await frameApi<unknown>(path, { method: method as 'GET' | 'POST' });
  if (!response.ok) {
    const network = response.error.kind === 'network';
    return err({
      message: network ? 'No internet connection.' : 'Weather service is unavailable.',
      category: network ? 'network' : 'weather-service',
    });
  }
  const payload = response.value;
  if (payload && typeof payload === 'object' && 'actionError' in payload) {
    return err({ category: 'weather-service', message: String(payload.actionError) });
  }
  return ok(payload);
}

async function readWeatherState(): Promise<Result<void, WeatherClientError>> {
  const response = await api('/api/weather');
  if (!response.ok) return response;
  const state = stateFromPayload(response.value);
  if (!state) return err({ category: 'weather-service', message: 'Weather service returned an invalid response.' });
  applyWeather(state);
  return ok(undefined);
}

export function loadWeather(): Promise<Result<void, WeatherClientError>> {
  if (pendingRead) return pendingRead;
  pendingRead = readWeatherState().then(result => {
    if (!result.ok) unavailable(result.error.category, result.error.message);
    return result;
  }).finally(() => { pendingRead = null; });
  return pendingRead;
}

async function runWeatherAction(path: string): Promise<Result<void, WeatherClientError>> {
  const response = await api(path, 'POST');
  if (!response.ok) return response;
  const state = stateFromPayload(response.value);
  if (state) applyWeather(state);
  else return readWeatherState();
  return ok(undefined);
}

export async function refreshWeather(): Promise<Result<void, WeatherClientError>> {
  const previous = weatherState.peek();
  weatherState.value = {
    ...previous,
    status: 'loading',
    current: null,
    hourly: [],
    failureCategory: null,
    diagnostics: null,
  };
  const result = await runWeatherAction('/api/weather/refresh');
  if (!result.ok) unavailable(result.error.category, result.error.message);
  return result;
}

function convertedTemperature(value: number, from: TemperatureUnit, to: TemperatureUnit) {
  if (from === to) return value;
  return to === 'celsius' ? (value - 32) * 5 / 9 : value * 9 / 5 + 32;
}

export async function setTemperatureUnit(unit: TemperatureUnit): Promise<Result<void, WeatherClientError>> {
  const previous = weatherState.peek();
  if (previous.temperatureUnit === unit) return ok(undefined);
  weatherState.value = {
    ...previous,
    temperatureUnit: unit,
    current: previous.current
      ? { ...previous.current, temperature: convertedTemperature(previous.current.temperature, previous.temperatureUnit, unit) }
      : null,
    hourly: previous.hourly.map(hour => ({
      ...hour,
      temperature: convertedTemperature(hour.temperature, previous.temperatureUnit, unit),
    })),
  };
  const result = await runWeatherAction('/api/weather/unit?value=' + encodeURIComponent(unit));
  if (!result.ok) {
    applyWeather(previous);
    return result;
  }
  return ok(undefined);
}

export async function updateAutomaticLocation(): Promise<Result<void, WeatherClientError>> {
  const result = await runWeatherAction('/api/weather/location/automatic');
  if (!result.ok) unavailable(result.error.category, result.error.message);
  return result;
}

export async function searchWeatherPlaces(query: string): Promise<Result<WeatherPlace[], WeatherClientError>> {
  if (!query.trim()) return err({ category: 'weather-service', message: 'Enter a town, city, or postcode.' });
  const response = await api('/api/weather/places?query=' + encodeURIComponent(query));
  if (!response.ok) return response;
  return parseWeatherPlaces(response.value);
}

export async function selectWeatherLocation(id: string | number): Promise<Result<void, WeatherClientError>> {
  if (!String(id).trim()) return err({ category: 'weather-service', message: 'Choose a place before saving.' });
  const result = await runWeatherAction('/api/weather/location/select?id=' + encodeURIComponent(String(id)));
  if (!result.ok) unavailable(result.error.category, result.error.message);
  return result;
}

function connect() {
  if (connected) return;
  connected = true;
  void loadWeather();
  clearInterval(pollTimer);
  pollTimer = window.setInterval(() => {
    if (!document.hidden) void loadWeather();
  }, 60000);
  document.addEventListener('visibilitychange', () => {
    if (!document.hidden) void loadWeather();
  });
  window.addEventListener('homehq-weather-changed', () => { void loadWeather(); });
}

export function startWeatherClient(dashboard: Dashboard) {
  if (started) return;
  started = true;
  app = dashboard;
  dashboard.openWeatherDetails = () => window.dispatchEvent(new Event('homehq-open-weather-details'));
  if (readHostSession().origin !== FRAME_ORIGIN) {
    unavailable(
      'weather-service',
      'Weather is unavailable in browser development mode. Open HomeHQ on the Frameo to load weather.',
    );
    return;
  }
  onHostSessionReady(connect);
}
