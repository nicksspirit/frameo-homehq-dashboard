import { computed, signal } from '@preact/signals';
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

export type PhotoLibraryState =
  | { kind: 'loading'; photos: PhotoRecord[] }
  | { kind: 'ready'; photos: PhotoRecord[]; syncing: boolean; error?: string | null }
  | { kind: 'unavailable'; photos: PhotoRecord[]; error: string };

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
let actionCount = 0;
let actions = Promise.resolve();

export const photoLibrary = signal<PhotoLibraryState>({ kind: 'loading', photos: [] });
export const photos = computed(() => photoLibrary.value.photos);
export const photoStatus = computed(() => ({
  loading: photoLibrary.value.kind === 'loading'
    || (photoLibrary.value.kind === 'ready' && photoLibrary.value.syncing),
  error: photoLibrary.value.kind === 'unavailable' ? photoLibrary.value.error
    : photoLibrary.value.kind === 'ready' ? photoLibrary.value.error : undefined,
}));

async function api(path = '', method = 'GET'): Promise<Result<PhotoResponse, PhotoClientError>> {
  const response = await frameApi<unknown>('/api/photos' + path, { method: method as 'GET' | 'POST' });
  if (!response.ok) return err({ message: 'Photo request failed.' });
  if (!response.value) return err({ message: 'Photo response is empty.' });
  return parsePhotoResponse(response.value);
}

function apply(response: PhotoResponse): Result<void, PhotoClientError> {
  if (response.actionError) return err({ message: response.actionError });
  const records: PhotoRecord[] = response.photos.map(record => ({ ...record,
    o: record.height > record.width ? 'p' : 'l',
    tag: record.date || '',
  }));
  photoLibrary.value = { kind: 'ready', photos: records, syncing: response.loading, error: response.error };
  return ok(undefined);
}

function load() {
  if (actionCount) return Promise.resolve();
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
    photoLibrary.value = { kind: 'unavailable', photos: photos.peek(), error: failureMessage };
    retry = setTimeout(load, 3000);
  }).finally(() => { pending = undefined; });
  return pending;
}

export async function refreshPhotos() {
  if (readHostSession().origin !== FRAME_ORIGIN) return;
  while (actionCount || pending) {
    await actions;
    if (pending) await pending;
  }
  await load();
}

function photoAction(action: () => Promise<Result<void, PhotoClientError>>) {
  actionCount++;
  const result = actions.then(async () => {
    await pending;
    clearTimeout(retry);
    return action();
  }).finally(() => {
    actionCount--;
    if (!actionCount && photoStatus.value.loading) retry = setTimeout(load, 750);
  });
  actions = result.then(() => undefined, () => undefined);
  return result;
}

export async function setPhotoFavourite(id: string, favourite: boolean): Promise<Result<void, PhotoClientError>> {
  if (!id.trim()) return err({ message: 'Choose a photo first.' });
  return photoAction(async () => {
    const query = new URLSearchParams({ id, value: favourite ? '1' : '0' });
    const response = await api('/favourite?' + query, 'POST');
    return response.ok ? apply(response.value) : response;
  });
}

export async function deletePhoto(id: string): Promise<Result<void, PhotoClientError>> {
  if (!id.trim()) return err({ message: 'Choose a photo first.' });
  return photoAction(async () => {
    const query = new URLSearchParams({ id });
    const response = await api('/delete?' + query, 'POST');
    return response.ok ? apply(response.value) : response;
  });
}

export function startPhotoClient(dashboard: Dashboard) {
  if (app) return;
  app = dashboard;
  if (readHostSession().origin !== FRAME_ORIGIN) {
    photoLibrary.value = { kind: 'ready', photos: [], syncing: false };
    return;
  }
  onHostSessionReady(() => { void load(); });
}
