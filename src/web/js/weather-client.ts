import { signal } from '@preact/signals';
import type { Dashboard } from './calendar-types';
import { frameApi } from './frame-api';
import { err, ok, type Result } from './result';
import { FRAME_ORIGIN, onHostSessionReady, readHostSession } from './host-session';
import { convertSnapshotTemperature } from './core/weather';
import { parseWeatherActionError, parseWeatherPlaces, parseWeatherSnapshot } from './weather-api';
import {
  initialWeatherSnapshot,
  type TemperatureUnit,
  type WeatherFailureReason,
  type WeatherPlace,
  type WeatherSnapshot,
} from './weather-types';

let started = false;
let connected = false;
let pendingRead: Promise<Result<void, WeatherClientError>> | null = null;
let pollTimer: number | undefined;
let weatherRevision = 0;
let weatherReadRevision = 0;
let pendingWeatherOperations = 0;
let weatherOperationWaiters: Array<() => void> = [];

export const weatherState = signal<WeatherSnapshot>(initialWeatherSnapshot);

export interface WeatherClientError {
  category: WeatherFailureReason;
  message: string;
}

function apiError(message: string, category: WeatherFailureReason = 'weather-service'): Result<never, WeatherClientError> {
  return err({ category, message });
}

function applyWeather(snapshot: WeatherSnapshot) {
  const previous = weatherState.peek();
  weatherState.value = {
    ...snapshot,
    clock: snapshot.clock ?? previous.clock,
  };
}

function unavailable(category: WeatherFailureReason, diagnostics: string) {
  const previous = weatherState.peek();
  weatherState.value = {
    ...previous,
    status: { kind: 'unavailable', reason: category, diagnostics },
  };
}

async function api(path: string, method: 'GET' | 'POST' = 'GET'): Promise<Result<unknown, WeatherClientError>> {
  const response = await frameApi<unknown>(path, { method });
  if (!response.ok) {
    const network = response.error.kind === 'network';
    return apiError(
      network ? 'No internet connection.' : 'Weather service is unavailable.',
      network ? 'network' : 'weather-service',
    );
  }
  const message = parseWeatherActionError(response.value);
  return message ? apiError(message) : ok(response.value);
}

async function readWeatherState(revision: number, readRevision: number): Promise<Result<void, WeatherClientError>> {
  const response = await api('/api/weather');
  if (!response.ok) return response;
  const parsed = parseWeatherSnapshot(response.value, weatherState.peek().clock);
  if (!parsed.ok) return apiError(parsed.error.message);
  if (revision === weatherRevision && readRevision === weatherReadRevision) {
    applyWeather(parsed.value);
  }
  return ok(undefined);
}

export function loadWeather(): Promise<Result<void, WeatherClientError>> {
  if (pendingWeatherOperations > 0) {
    return new Promise<void>(resolve => weatherOperationWaiters.push(() => resolve())).then(async () => {
      if (pendingRead) await pendingRead;
      return loadWeather();
    });
  }
  if (pendingRead) return pendingRead;
  const revision = weatherRevision;
  const readRevision = ++weatherReadRevision;
  pendingRead = readWeatherState(revision, readRevision).then(result => {
    if (!result.ok && revision === weatherRevision && readRevision === weatherReadRevision) {
      unavailable(result.error.category, result.error.message);
    }
    return result;
  }).finally(() => { pendingRead = null; });
  return pendingRead;
}

async function runWeatherAction(path: string, revision: number): Promise<Result<void, WeatherClientError>> {
  pendingWeatherOperations++;
  let refreshAfterAction = false;
  try {
    const response = await api(path, 'POST');
    if (!response.ok) return response;
    const parsed = parseWeatherSnapshot(response.value, weatherState.peek().clock);
    if (parsed.ok) {
      if (revision === weatherRevision) applyWeather(parsed.value);
    } else if (revision === weatherRevision) {
      refreshAfterAction = true;
    }
  } finally {
    pendingWeatherOperations--;
    if (pendingWeatherOperations === 0) {
      const waiters = weatherOperationWaiters;
      weatherOperationWaiters = [];
      waiters.forEach(resolve => resolve());
    }
  }
  if (refreshAfterAction) return loadWeather();
  return ok(undefined);
}

export async function refreshWeather(): Promise<Result<void, WeatherClientError>> {
  const revision = ++weatherRevision;
  const previous = weatherState.peek();
  weatherState.value = { ...previous, status: { kind: 'loading' } };
  const result = await runWeatherAction('/api/weather/refresh', revision);
  if (!result.ok && revision === weatherRevision) unavailable(result.error.category, result.error.message);
  return result;
}

export async function setTemperatureUnit(unit: TemperatureUnit): Promise<Result<void, WeatherClientError>> {
  const previous = weatherState.peek();
  if (previous.temperatureUnit === unit) return ok(undefined);
  const revision = ++weatherRevision;
  weatherState.value = convertSnapshotTemperature(previous, unit);
  const result = await runWeatherAction('/api/weather/unit?value=' + encodeURIComponent(unit), revision);
  if (!result.ok && revision === weatherRevision) applyWeather(previous);
  return result;
}

export async function updateAutomaticLocation(): Promise<Result<void, WeatherClientError>> {
  const revision = ++weatherRevision;
  const result = await runWeatherAction('/api/weather/location/automatic', revision);
  if (!result.ok && revision === weatherRevision) unavailable(result.error.category, result.error.message);
  return result;
}

export async function searchWeatherPlaces(query: string): Promise<Result<WeatherPlace[], WeatherClientError>> {
  if (!query.trim()) return apiError('Enter a town, city, or postcode.');
  const response = await api('/api/weather/places?query=' + encodeURIComponent(query));
  if (!response.ok) return response;
  const parsed = parseWeatherPlaces(response.value);
  return parsed.ok ? parsed : apiError(parsed.error.message);
}

export async function selectWeatherLocation(id: string | number): Promise<Result<void, WeatherClientError>> {
  if (!String(id).trim()) return apiError('Choose a place before saving.');
  const revision = ++weatherRevision;
  const result = await runWeatherAction('/api/weather/location/select?id=' + encodeURIComponent(String(id)), revision);
  if (!result.ok && revision === weatherRevision) unavailable(result.error.category, result.error.message);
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
  dashboard.openWeatherDetails = () => { dashboard.openWeatherDetailsDialog?.(); };
  if (readHostSession().origin !== FRAME_ORIGIN) {
    unavailable(
      'weather-service',
      'Weather is unavailable in browser development mode. Open HomeHQ on the Frameo to load weather.',
    );
    return;
  }
  onHostSessionReady(connect);
}
