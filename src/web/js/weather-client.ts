import { signal } from '@preact/signals';
import type { Dashboard } from './calendar-types';
import {
  initialWeatherState,
  type TemperatureUnit,
  type WeatherPlace,
  type WeatherState,
} from './weather-types';

const origin = 'http://127.0.0.1:8765';
let app: Dashboard | undefined;
let started = false;
let connected = false;
let pendingRead: Promise<void> | null = null;
let pollTimer: number | undefined;

export const weatherState = signal<WeatherState>(initialWeatherState);

class WeatherRequestError extends Error {
  constructor(message: string, readonly category: 'network' | 'weather-service') {
    super(message);
  }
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

async function api(path: string, method = 'GET'): Promise<unknown> {
  const token = window.homeHQCalendarSession;
  if (!token) throw new WeatherRequestError('Weather session is unavailable.', 'weather-service');
  let response: Response;
  try {
    response = await fetch(path, {
      method,
      headers: { 'X-Home-HQ-Session': token },
      cache: 'no-store',
    });
  } catch {
    throw new WeatherRequestError('No internet connection.', 'network');
  }
  if (!response.ok) {
    throw new WeatherRequestError('Weather service is unavailable.', 'weather-service');
  }
  if (response.status === 204) return null;
  const payload = await response.json();
  if (payload && typeof payload === 'object' && 'actionError' in payload) {
    throw new WeatherRequestError(String(payload.actionError), 'weather-service');
  }
  return payload;
  return response.json();
}

async function readWeatherState() {
  const payload = await api('/api/weather');
  const state = stateFromPayload(payload);
  if (!state) throw new WeatherRequestError('Weather service returned an invalid response.', 'weather-service');
  applyWeather(state);
}

export function loadWeather() {
  if (pendingRead) return pendingRead;
  pendingRead = readWeatherState().catch(failure => {
    unavailable(
      failure instanceof WeatherRequestError ? failure.category : 'weather-service',
      failure instanceof Error ? failure.message : 'Weather service is unavailable.',
    );
  }).finally(() => { pendingRead = null; });
  return pendingRead;
}

async function runWeatherAction(path: string) {
  const payload = await api(path, 'POST');
  const state = stateFromPayload(payload);
  if (state) applyWeather(state);
  else await readWeatherState();
}

export async function refreshWeather() {
  const previous = weatherState.peek();
  weatherState.value = {
    ...previous,
    status: 'loading',
    current: null,
    hourly: [],
    failureCategory: null,
    diagnostics: null,
  };
  try {
    await runWeatherAction('/api/weather/refresh');
  } catch (failure) {
    unavailable(
      failure instanceof WeatherRequestError ? failure.category : 'weather-service',
      failure instanceof Error ? failure.message : 'Weather service is unavailable.',
    );
    throw failure;
  }
}

function convertedTemperature(value: number, from: TemperatureUnit, to: TemperatureUnit) {
  if (from === to) return value;
  return to === 'celsius' ? (value - 32) * 5 / 9 : value * 9 / 5 + 32;
}

export async function setTemperatureUnit(unit: TemperatureUnit) {
  const previous = weatherState.peek();
  if (previous.temperatureUnit === unit) return;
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
  try {
    await runWeatherAction('/api/weather/unit?value=' + encodeURIComponent(unit));
  } catch (failure) {
    applyWeather(previous);
    throw failure;
  }
}

export async function updateAutomaticLocation() {
  await runWeatherAction('/api/weather/location/automatic');
}

export async function searchWeatherPlaces(query: string) {
  const payload = await api('/api/weather/places?query=' + encodeURIComponent(query));
  if (Array.isArray(payload)) return payload as WeatherPlace[];
  if (payload && typeof payload === 'object') {
    const object = payload as Record<string, unknown>;
    if (Array.isArray(object.places)) return object.places as WeatherPlace[];
    if (Array.isArray(object.results)) return object.results as WeatherPlace[];
  }
  throw new WeatherRequestError('Place search returned an invalid response.', 'weather-service');
}

export async function selectWeatherLocation(id: string | number) {
  await runWeatherAction('/api/weather/location/select?id=' + encodeURIComponent(String(id)));
}

function connect() {
  if (connected || !window.homeHQCalendarSession) return;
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
  if (location.origin !== origin) {
    unavailable(
      'weather-service',
      'Weather is unavailable in browser development mode. Open HomeHQ on the Frameo to load weather.',
    );
    return;
  }
  window.addEventListener('homehq-calendar-ready', connect);
  connect();
}
