import { signal } from '@preact/signals';
import { LatestWinsQueue } from './core/latest-wins-queue';
import { frameApi } from './frame-api';
import { err, ok, type Result } from './result';

export type BrightnessState =
  | { kind: 'loading' }
  | { kind: 'ready'; applied: number; display: number; applying: boolean; error?: string }
  | { kind: 'load-failed'; error: string };

export type DeviceAction = 'brightness' | 'calendar' | 'wifi' | 'android' | 'reload' | 'launcher' | 'time';
export type DeviceActionState =
  | { kind: 'idle' }
  | { kind: 'running'; action: DeviceAction }
  | { kind: 'failed'; message: string };

export interface SettingsError { message: string; }
export type SettingsResult<Value> = Result<Value, SettingsError>;

export const brightnessState = signal<BrightnessState>({ kind: 'loading' });
export const deviceActionState = signal<DeviceActionState>({ kind: 'idle' });

let brightnessLoaded = false;
let brightnessLoading: Promise<SettingsResult<void>> | null = null;
let brightnessRevision = 0;

const brightnessQueue = new LatestWinsQueue<{ level: number; revision: number }, SettingsResult<void>>(
  async ({ level, revision }) => {
    const result = await sendDeviceAction('brightness', level);
    const current = brightnessState.peek();
    if (current.kind !== 'ready') return result;
    if (result.ok) {
      brightnessState.value = {
        kind: 'ready', applied: level,
        display: revision === brightnessRevision ? level : current.display,
        applying: revision !== brightnessRevision,
      };
    } else if (revision === brightnessRevision) {
      brightnessState.value = {
        kind: 'ready', applied: current.applied, display: current.applied,
        applying: false, error: result.error.message,
      };
    }
    return result;
  },
);

export async function loadBrightness(): Promise<SettingsResult<void>> {
  if (brightnessLoaded) return ok(undefined);
  if (brightnessLoading) return brightnessLoading;
  brightnessLoading = readBrightness();
  const result = await brightnessLoading;
  brightnessLoading = null;
  return result;
}

async function readBrightness(): Promise<SettingsResult<void>> {
  const response = await frameApi<unknown>('/api/settings/brightness');
  if (!response.ok) {
    const error = { message: 'Unable to read brightness. Check Wi-Fi and try again.' };
    brightnessState.value = { kind: 'load-failed', error: error.message };
    return err(error);
  }
  const object = asRecord(response.value);
  const value = object?.brightness;
  if (typeof value !== 'number' || !Number.isInteger(value) || value < 0 || value > 100) {
    const error = { message: 'The frame returned an invalid brightness value.' };
    brightnessState.value = { kind: 'load-failed', error: error.message };
    return err(error);
  }
  brightnessLoaded = true;
  brightnessState.value = { kind: 'ready', applied: value, display: value, applying: false };
  return ok(undefined);
}

export function setBrightness(level: number): Promise<SettingsResult<void>> {
  if (!Number.isInteger(level) || level < 0 || level > 100) {
    return Promise.resolve(err({ message: 'Brightness must be between 0 and 100.' }));
  }
  const current = brightnessState.peek();
  if (current.kind !== 'ready') return Promise.resolve(err({ message: 'Brightness is not ready.' }));
  const revision = ++brightnessRevision;
  brightnessState.value = { ...current, display: level, applying: true, error: undefined };
  return brightnessQueue.enqueue({ level, revision });
}

export function previewBrightness(level: number) {
  const current = brightnessState.peek();
  if (current.kind === 'ready' && Number.isInteger(level) && level >= 0 && level <= 100) {
    brightnessState.value = { ...current, display: level, applying: true, error: undefined };
  }
}

export async function runDeviceAction(action: DeviceAction): Promise<SettingsResult<void>> {
  if (deviceActionState.peek().kind === 'running') {
    return err({ message: 'Another frame action is still running.' });
  }
  deviceActionState.value = { kind: 'running', action };
  const result = await sendDeviceAction(action);
  deviceActionState.value = result.ok ? { kind: 'idle' } : { kind: 'failed', message: result.error.message };
  return result;
}

async function sendDeviceAction(action: DeviceAction, level?: number): Promise<SettingsResult<void>> {
  if (level !== undefined && (!Number.isFinite(level) || level < 0 || level > 100)) {
    return err({ message: 'Brightness must be between 0 and 100.' });
  }
  const query = new URLSearchParams({ action });
  if (level !== undefined) query.set('level', String(level));
  const response = await frameApi<unknown>('/api/settings/action?' + query, { method: 'POST' });
  if (!response.ok) return err({ message: 'Unable to reach the frame. Check Wi-Fi and try again.' });
  const object = asRecord(response.value);
  if (!object) return err({ message: 'The frame returned an invalid settings response.' });
  return typeof object.error === 'string' && object.error
    ? err({ message: object.error })
    : ok(undefined);
}

function asRecord(value: unknown): Record<string, unknown> | null {
  return value && typeof value === 'object' && !Array.isArray(value) ? value as Record<string, unknown> : null;
}
