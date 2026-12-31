import { signal } from '@preact/signals';
import type { Dashboard } from './calendar-types';
import { frameApi } from './frame-api';
import { CALENDAR_READY_EVENT, FRAME_ORIGIN, readHostSession } from './host-session';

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

interface PhotoResponse {
  photos: PhotoRecord[];
  loading: boolean;
  error?: string | null;
  actionError?: string;
}

let app: Dashboard;
let pending: Promise<void> | undefined;
let retry: ReturnType<typeof setTimeout> | undefined;

export const photos = signal<PhotoRecord[]>([]);
export const photoStatus = signal<{ loading: boolean; error?: string | null }>({ loading: true });

async function api(path = '', method = 'GET'): Promise<PhotoResponse> {
  const response = await frameApi<PhotoResponse>('/api/photos' + path, { method: method as 'GET' | 'POST' });
  if (!response.ok) throw new Error('Photo request failed.');
  if (!response.value) throw new Error('Photo response is empty.');
  return response.value;
}

function apply(response: PhotoResponse) {
  if (response.actionError) throw new Error(response.actionError);
  const existing = new Map(photos.value.map(photo => [photo.id, photo]));
  const records = response.photos.map(record => Object.assign(existing.get(record.id) || {}, record, {
    o: record.height > record.width ? 'p' : 'l',
    tag: record.date || '',
  }));
  photos.value = records;
  photoStatus.value = { loading: response.loading, error: response.error };
  app.emit('photos');
}

function load() {
  if (pending) return pending;
  clearTimeout(retry);
  pending = api().then(response => {
    apply(response);
    if (response.loading) retry = setTimeout(load, 750);
  }).catch(() => {
    photoStatus.value = { loading: false, error: 'Photo library is unavailable.' };
    app.emit('photos');
    retry = setTimeout(load, 3000);
  }).finally(() => { pending = undefined; });
  return pending;
}

export async function setPhotoFavourite(id: string, favourite: boolean) {
  await pending;
  clearTimeout(retry);
  const query = new URLSearchParams({ id, value: favourite ? '1' : '0' });
  try {
    apply(await api('/favourite?' + query, 'POST'));
  } finally {
    if (photoStatus.value.loading) retry = setTimeout(load, 750);
  }
}

export async function deletePhoto(id: string) {
  await pending;
  clearTimeout(retry);
  const query = new URLSearchParams({ id });
  try {
    apply(await api('/delete?' + query, 'POST'));
  } finally {
    if (photoStatus.value.loading) retry = setTimeout(load, 750);
  }
}

export function startPhotoClient(dashboard: Dashboard) {
  if (app) return;
  app = dashboard;
  if (readHostSession().origin !== FRAME_ORIGIN) {
    photoStatus.value = { loading: false };
    return;
  }
  const connect = () => { if (window.homeHQCalendarSession) void load(); };
  window.addEventListener(CALENDAR_READY_EVENT, connect);
  connect();
}
