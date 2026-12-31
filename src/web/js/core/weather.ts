import type {
  TemperatureUnit,
  WeatherCurrent,
  WeatherFailureReason,
  WeatherHour,
  WeatherSnapshot,
} from '../weather-types';

const failureReasons: Record<string, WeatherFailureReason> = {
  location_permission: 'location-permission',
  'location-permission': 'location-permission',
  location_not_found: 'location-not-found',
  'location-not-found': 'location-not-found',
  no_internet: 'network',
  network: 'network',
  'weather-service': 'weather-service',
};

export function normalizeWeatherFailure(value: unknown): WeatherFailureReason {
  return typeof value === 'string' ? failureReasons[value] ?? 'weather-service' : 'weather-service';
}

export function convertTemperature(value: number, from: TemperatureUnit, to: TemperatureUnit) {
  if (from === to) return value;
  return to === 'celsius' ? (value - 32) * 5 / 9 : value * 9 / 5 + 32;
}

export function convertSnapshotTemperature(snapshot: WeatherSnapshot, unit: TemperatureUnit): WeatherSnapshot {
  if (unit === snapshot.temperatureUnit || snapshot.status.kind !== 'available') {
    return { ...snapshot, temperatureUnit: unit };
  }
  return {
    ...snapshot,
    temperatureUnit: unit,
    status: {
      kind: 'available',
      current: convertCurrent(snapshot.status.current, snapshot.temperatureUnit, unit),
      hourly: snapshot.status.hourly.map(hour => convertHour(hour, snapshot.temperatureUnit, unit)),
    },
  };
}

function convertCurrent(current: WeatherCurrent, from: TemperatureUnit, to: TemperatureUnit): WeatherCurrent {
  return { ...current, temperature: convertTemperature(current.temperature, from, to) };
}

function convertHour(hour: WeatherHour, from: TemperatureUnit, to: TemperatureUnit): WeatherHour {
  return { ...hour, temperature: convertTemperature(hour.temperature, from, to) };
}
