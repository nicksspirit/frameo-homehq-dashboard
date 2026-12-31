import { err, ok, type Result } from './result.ts';
import { normalizeWeatherFailure } from './core/weather.ts';
import { weatherPlaceSearchError } from './core/response-errors.ts';
import type {
  ClockStatus,
  TemperatureUnit,
  WeatherCurrent,
  WeatherHour,
  WeatherLocation,
  WeatherPlace,
  WeatherSnapshot,
} from './weather-types';

export interface WeatherPayloadError {
  message: string;
}

export function parseWeatherSnapshot(payload: unknown, fallbackClock: ClockStatus): Result<WeatherSnapshot, WeatherPayloadError> {
  const object = record(payload);
  const candidate = object && record(object.weather) ? record(object.weather) : object;
  if (!candidate) return invalidSnapshot();

  const unit = candidate.temperatureUnit;
  if (unit !== 'fahrenheit' && unit !== 'celsius') return invalidSnapshot();
  const location = parseLocation(candidate.location);
  const clock = parseClock(candidate.clock) ?? fallbackClock;
  const lastSuccess = finiteNumberOrNull(candidate.lastSuccess);

  if (candidate.status === 'loading') {
    return ok({ status: { kind: 'loading' }, location, lastSuccess, temperatureUnit: unit, clock });
  }
  if (candidate.status === 'unavailable') {
    return ok({
      status: {
        kind: 'unavailable',
        reason: normalizeWeatherFailure(candidate.failureCategory),
        diagnostics: typeof candidate.diagnostics === 'string' ? candidate.diagnostics : '',
      },
      location,
      lastSuccess,
      temperatureUnit: unit,
      clock,
    });
  }
  if (candidate.status !== 'available') return invalidSnapshot();

  const current = parseCurrent(candidate.current);
  const hourly = Array.isArray(candidate.hourly) ? candidate.hourly.map(parseHour) : null;
  if (!location || !current || !hourly || hourly.some(hour => hour === null)) return invalidSnapshot();
  return ok({
    status: { kind: 'available', current, hourly: hourly as WeatherHour[] },
    location,
    lastSuccess,
    temperatureUnit: unit,
    clock,
  });
}

export function parseWeatherPlaces(payload: unknown): Result<WeatherPlace[], WeatherPayloadError> {
  const object = record(payload);
  const message = weatherPlaceSearchError(payload);
  if (message) return err({ message });
  const places = Array.isArray(payload) ? payload : object?.places ?? object?.results;
  if (!Array.isArray(places)) return err({ message: 'Place search returned an invalid response.' });

  const parsed = places.map(parsePlace);
  if (parsed.some(place => place === null)) return err({ message: 'Place search returned an invalid response.' });
  return ok(parsed as WeatherPlace[]);
}

export function parseWeatherActionError(payload: unknown): string | null {
  const object = record(payload);
  return typeof object?.actionError === 'string' ? object.actionError : null;
}

function parseLocation(value: unknown): WeatherLocation | null {
  const object = record(value);
  if (!object || typeof object.label !== 'string' || typeof object.source !== 'string'
    || !finite(object.latitude) || !finite(object.longitude) || typeof object.timezone !== 'string') return null;
  return {
    label: object.label,
    source: object.source,
    latitude: object.latitude,
    longitude: object.longitude,
    timezone: object.timezone,
  };
}

function parseCurrent(value: unknown): WeatherCurrent | null {
  const object = record(value);
  if (!object || !finite(object.temperature) || !finite(object.conditionCode) || typeof object.isDay !== 'boolean'
    || !finite(object.windSpeed) || !finite(object.precipitation)) return null;
  return {
    temperature: object.temperature,
    conditionCode: object.conditionCode,
    isDay: object.isDay,
    windSpeed: object.windSpeed,
    precipitation: object.precipitation,
  };
}

function parseHour(value: unknown): WeatherHour | null {
  const object = record(value);
  if (!object || (typeof object.time !== 'string' && !finite(object.time)) || !finite(object.temperature)
    || !finite(object.conditionCode) || !finite(object.precipitationProbability)) return null;
  return {
    time: object.time,
    temperature: object.temperature,
    conditionCode: object.conditionCode,
    precipitationProbability: object.precipitationProbability,
  };
}

function parseClock(value: unknown): ClockStatus | null {
  const object = record(value);
  if (!object || typeof object.warning !== 'boolean') return null;
  return {
    warning: object.warning,
    category: typeof object.category === 'string' ? object.category : null,
    lastChecked: finiteNumberOrNull(object.lastChecked),
    detail: typeof object.detail === 'string' ? object.detail : '',
  };
}

function parsePlace(value: unknown): WeatherPlace | null {
  const object = record(value);
  if (!object || (typeof object.id !== 'string' && typeof object.id !== 'number') || typeof object.label !== 'string') return null;
  return {
    id: object.id,
    label: object.label,
    ...(finite(object.latitude) ? { latitude: object.latitude } : {}),
    ...(finite(object.longitude) ? { longitude: object.longitude } : {}),
    ...(typeof object.timezone === 'string' ? { timezone: object.timezone } : {}),
    ...(typeof object.detail === 'string' ? { detail: object.detail } : {}),
  };
}

function record(value: unknown): Record<string, unknown> | null {
  return value && typeof value === 'object' && !Array.isArray(value) ? value as Record<string, unknown> : null;
}

function finite(value: unknown): value is number {
  return typeof value === 'number' && Number.isFinite(value);
}

function finiteNumberOrNull(value: unknown): number | null {
  return finite(value) ? value : null;
}

function invalidSnapshot(): Result<never, WeatherPayloadError> {
  return err({ message: 'Weather service returned an invalid response.' });
}
