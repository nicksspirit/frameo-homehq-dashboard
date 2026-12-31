export function photoActionError(payload: unknown): string | null {
  if (!payload || typeof payload !== 'object') return null;
  const actionError = (payload as Record<string, unknown>).actionError;
  return typeof actionError === 'string' && actionError ? actionError : null;
}

export function weatherPlaceSearchError(payload: unknown): string | null {
  if (!payload || typeof payload !== 'object' || Array.isArray(payload)) return null;
  const error = (payload as Record<string, unknown>).error;
  return typeof error === 'string' && error ? error : null;
}
