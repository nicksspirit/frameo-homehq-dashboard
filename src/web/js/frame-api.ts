import { err, ok, type Result } from './result.ts';
import { FRAME_ORIGIN, SESSION_HEADER, readHostSession } from './host-session.ts';

export type FrameApiError =
  | { kind: 'wrong-origin' }
  | { kind: 'missing-session' }
  | { kind: 'network' }
  | { kind: 'http'; status: number }
  | { kind: 'invalid-response' };

export interface FrameRequest {
  method?: 'GET' | 'POST' | 'DELETE';
  signal?: AbortSignal;
}

export async function frameApi<T>(
  path: string,
  request: FrameRequest = {},
  fetcher: typeof fetch = fetch,
  windowRef: Window = window,
): Promise<Result<T | null, FrameApiError>> {
  const session = readHostSession(windowRef);
  if (session.origin !== FRAME_ORIGIN) return err({ kind: 'wrong-origin' });
  if (!session.token) return err({ kind: 'missing-session' });

  let response: Response;
  try {
    response = await fetcher(path, {
      method: request.method ?? 'GET',
      headers: { [SESSION_HEADER]: session.token },
      cache: 'no-store',
      signal: request.signal,
    });
  } catch {
    return err({ kind: 'network' });
  }
  if (!response.ok) return err({ kind: 'http', status: response.status });
  if (response.status === 204) return ok(null);
  try {
    return ok(await response.json() as T);
  } catch {
    return err({ kind: 'invalid-response' });
  }
}
