import { signal } from '@preact/signals';
import type { Dashboard } from './calendar-types';
import { frameApi } from './frame-api';
import { err, ok, type Result } from './result';
import { photoActionError } from './core/response-errors';
import { FRAME_ORIGIN, onHostSessionReady, readHostSession } from './host-session';

export interface PhotoRecord {
  id: string;
  url: string;
  thumbnailUrl: string;
  date?: string;
  place?: string;
  title?: string;
  width: number;
  height: number;
  fav: boolean;
  o?: 'p' | 'l';
  tag?: string;
}

export interface PhotoResponse {
  photos: PhotoRecord[];
  loading: boolean;
  error?: string | null;
  actionError?: string;
}

export interface PhotoClientError { message: string; }

export function parsePhotoResponse(payload: unknown): Result<PhotoResponse, PhotoClientError> {
  if (!payload || typeof payload !== 'object') return err({ message: 'Photo response is invalid.' });
  const response = payload as Partial<PhotoResponse>;
  const actionError = photoActionError(payload);
  if (actionError) return err({ message: actionError });
  if (!Array.isArray(response.photos) || typeof response.loading !== 'boolean') {
    return err({ message: 'Photo response is invalid.' });
  }
  return ok(response as PhotoResponse);
}

let app: Dashboard;
let pending: Promise<void> | undefined;
let retry: ReturnType<typeof setTimeout> | undefined;

export const photos = signal<PhotoRecord[]>([]);
export const photoStatus = signal<{ loading: boolean; error?: string | null }>({ loading: true });

async function api(path = '', method = 'GET'): Promise<Result<PhotoResponse, PhotoClientError>> {
  const response = await frameApi<unknown>('/api/photos' + path, { method: method as 'GET' | 'POST' });
  if (!response.ok) return err({ message: 'Photo request failed.' });
  if (!response.value) return err({ message: 'Photo response is empty.' });
  return parsePhotoResponse(response.value);
}

function apply(response: PhotoResponse): Result<void, PhotoClientError> {
  if (response.actionError) return err({ message: response.actionError });
  const existing = new Map(photos.value.map(photo => [photo.id, photo]));
  const records = response.photos.map(record => Object.assign(existing.get(record.id) || {}, record, {
    o: record.height > record.width ? 'p' : 'l',
    tag: record.date || '',
  }));
  photos.value = records;
  photoStatus.value = { loading: response.loading, error: response.error };
  app.emit('photos');
  return ok(undefined);
}

function load() {
  if (pending) return pending;
  clearTimeout(retry);
  pending = api().then(result => {
    let failureMessage = 'Photo library is unavailable.';
    if (result.ok) {
      const applied = apply(result.value);
      if (applied.ok && result.value.loading) retry = setTimeout(load, 750);
      if (applied.ok) return;
      failureMessage = applied.error.message;
    } else {
      failureMessage = result.error.message;
    }
    photoStatus.value = { loading: false, error: failureMessage };
    app.emit('photos');
    retry = setTimeout(load, 3000);
  }).finally(() => { pending = undefined; });
  return pending;
}

export async function setPhotoFavourite(id: string, favourite: boolean): Promise<Result<void, PhotoClientError>> {
  if (!id.trim()) return err({ message: 'Choose a photo first.' });
  await pending;
  clearTimeout(retry);
  const query = new URLSearchParams({ id, value: favourite ? '1' : '0' });
  const response = await api('/favourite?' + query, 'POST');
  const result = response.ok ? apply(response.value) : response;
  if (photoStatus.value.loading) retry = setTimeout(load, 750);
  return result;
}

export async function deletePhoto(id: string): Promise<Result<void, PhotoClientError>> {
  if (!id.trim()) return err({ message: 'Choose a photo first.' });
  await pending;
  clearTimeout(retry);
  const query = new URLSearchParams({ id });
  const response = await api('/delete?' + query, 'POST');
  const result = response.ok ? apply(response.value) : response;
  if (photoStatus.value.loading) retry = setTimeout(load, 750);
  return result;
}

export function startPhotoClient(dashboard: Dashboard) {
  if (app) return;
  app = dashboard;
  if (readHostSession().origin !== FRAME_ORIGIN) {
    photoStatus.value = { loading: false };
    return;
  }
  onHostSessionReady(() => { void load(); });
}
