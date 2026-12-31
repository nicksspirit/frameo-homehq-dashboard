export interface DevelopmentFixture<T> {
  source: 'development-fixture';
  data: T;
}

export function developmentFixture<T>(name: string, value: T, locationRef: Location = location): DevelopmentFixture<T> | null {
  if ((!import.meta.env.DEV && import.meta.env.MODE !== 'web-test')
    || new URLSearchParams(locationRef.search).get('homehqFixture') !== name) return null;
  return { source: 'development-fixture', data: value };
}
