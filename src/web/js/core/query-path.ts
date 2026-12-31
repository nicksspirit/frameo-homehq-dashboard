export function queryPath(path: string, values: Record<string, string | null | undefined> = {}): string {
  const query = Object.entries(values)
    .filter(([, value]) => value !== undefined)
    .map(([key, value]) => `${encodeURIComponent(key)}=${encodeURIComponent(value ?? '')}`)
    .join('&');
  return query ? `${path}?${query}` : path;
}
