export type WeatherStatus = 'loading' | 'available' | 'unavailable';
export type TemperatureUnit = 'fahrenheit' | 'celsius';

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

export interface WeatherState {
  status: WeatherStatus;
  location: WeatherLocation | null;
  current: WeatherCurrent | null;
  hourly: WeatherHour[];
  lastSuccess: number | null;
  failureCategory: string | null;
  diagnostics: string | null;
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

export const initialWeatherState: WeatherState = {
  status: 'loading',
  location: null,
  current: null,
  hourly: [],
  lastSuccess: null,
  failureCategory: null,
  diagnostics: null,
  temperatureUnit: 'fahrenheit',
  clock: { warning: false, category: null, lastChecked: null, detail: '' },
};
