export type TemperatureUnit = 'fahrenheit' | 'celsius';

export type WeatherFailureReason =
  | 'location-permission'
  | 'location-not-found'
  | 'network'
  | 'weather-service';

export interface WeatherLocation {
  label: string;
  source: 'automatic' | 'manual' | string;
  latitude: number;
  longitude: number;
  timezone: string;
}

export interface WeatherCurrent {
  temperature: number;
  conditionCode: number;
  isDay: boolean;
  windSpeed: number;
  precipitation: number;
}

export interface WeatherHour {
  time: number | string;
  temperature: number;
  conditionCode: number;
  precipitationProbability: number;
}

export interface ClockStatus {
  warning: boolean;
  category: string | null;
  lastChecked: number | null;
  detail: string;
}

export type WeatherStatusState =
  | { kind: 'loading' }
  | { kind: 'available'; current: WeatherCurrent; hourly: WeatherHour[] }
  | { kind: 'unavailable'; reason: WeatherFailureReason; diagnostics: string };

export interface WeatherSnapshot {
  status: WeatherStatusState;
  location: WeatherLocation | null;
  lastSuccess: number | null;
  temperatureUnit: TemperatureUnit;
  clock: ClockStatus;
}

export interface WeatherPlace {
  id: string | number;
  label: string;
  latitude?: number;
  longitude?: number;
  timezone?: string;
  detail?: string;
}

export const initialWeatherSnapshot: WeatherSnapshot = {
  status: { kind: 'loading' },
  location: null,
  lastSuccess: null,
  temperatureUnit: 'fahrenheit',
  clock: { warning: false, category: null, lastChecked: null, detail: '' },
};
