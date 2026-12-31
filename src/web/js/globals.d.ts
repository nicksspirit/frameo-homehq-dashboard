import type { CalendarEvent, DashboardView } from './calendar-types';

export interface LegacyPerson {
  id: string;
  name: string;
  color: string;
  rgb: string;
  ink: string;
  age?: number;
  home?: boolean;
  status?: string;
  eta?: number;
}

export interface LegacyChore {
  id: string;
  r: string;
  who: string;
  title: string;
  emoji: string;
  stars: number;
  done: boolean;
  overdue?: boolean;
  doneBy?: string;
}

export interface LegacyGrocery {
  id: string;
  name: string;
  cat: string;
  qty: number;
  store: string | null;
  done: boolean;
  note: string;
}

export interface LegacyStore { id: string; name: string }
export interface LegacyRoutine { id: string; name: string; range: string; from: number; to: number }
export interface LegacyWeather {
  hi: number;
  lo: number;
  feels: number;
  humidity: number;
  wind: number;
  t: number[];
  c: string[];
  p: number[];
}

export interface LegacyData {
  people: LegacyPerson[];
  family: LegacyPerson;
  routines: LegacyRoutine[];
  chores: LegacyChore[];
  stars: Record<string, number>;
  week: Record<string, Array<number | null>>;
  stores: LegacyStore[];
  catOrder: Record<string, string[]>;
  groceries: LegacyGrocery[];
  catalog: string[][];
  usuals: string[];
  weather: LegacyWeather;
  photos: LegacyPhoto[];
  _gid(): string;
}

export interface LegacyPhoto {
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

export interface LegacySlide {
  layout: 'cover' | 'pair' | 'collage' | 'polaroid';
  photos: LegacyPhoto[];
}

export type LegacyLayout = 'cover' | 'pair' | 'collage' | 'polaroid' | 'auto';

export interface LegacySlideshowOptions {
  layout: LegacyLayout;
  captions: boolean;
  interval: number;
  onChange?: (slide: LegacySlide) => void;
}

export interface LegacySlideshow {
  el: HTMLElement;
  o: LegacySlideshowOptions;
  queue: LegacyPhoto[];
  history: LegacySlide[];
  count: number;
  timer: ReturnType<typeof setInterval> | null;
  current: LegacySlide | null;
  pendingImage: HTMLImageElement | null;
  pendingReveal: (() => void) | null;
  revealTimer: ReturnType<typeof setTimeout> | null;
  refill(): void;
  take(predicate?: (photo: LegacyPhoto) => boolean): LegacyPhoto | null;
  pick(): LegacySlide | null;
  render(slide: LegacySlide): void;
  armReveal(): void;
  clearReveal(keepPending: boolean): void;
  next(): void;
  prev(): void;
  setLayout(layout: LegacyLayout): void;
  restart(): void;
  start(): void;
  stop(): void;
}

export interface LegacyEventMap {
  minute: Date;
  second: Date;
  time: Date;
  mode: LegacyDashboard['mode'];
  data: undefined;
  photos: undefined;
  calendar: undefined;
  ready: undefined;
  'photo-layout': LegacyLayout;
  'open-photo-gallery': undefined;
  'photo-details': undefined;
}

export interface LegacyView extends DashboardView {
  _built?: boolean;
  _dirty?: boolean;
  _min?: number;
  minutely?: boolean;
  show(root: HTMLElement, options?: { rerender?: boolean }): void;
}

export interface LegacyDashboard {
  state: LegacyData;
  views: Record<string, LegacyView>;
  current: string | null;
  mode: 'day' | 'ambient' | 'night' | 'nightdash';
  idle: { home: number };
  $<T extends HTMLElement = HTMLElement>(selector: string, root?: ParentNode): T;
  $$(selector: string, root?: ParentNode): HTMLElement[];
  start(): void;
  configureRuntime(options?: {
    now?: () => Date;
    idleScheduler?: import('./core/idle').IdleScheduler;
  }): void;
  now(): Date;
  dayStart(date: Date): Date;
  addDays(date: Date, days: number): Date;
  sameDay(left: Date, right: Date): boolean;
  isNight(): boolean;
  register(name: string, view: LegacyView): void;
  on<K extends keyof LegacyEventMap>(name: K, listener: (value: LegacyEventMap[K]) => void): void;
  off<K extends keyof LegacyEventMap>(name: K, listener: (value: LegacyEventMap[K]) => void): void;
  emit(name: string, value?: unknown): void;
  toast(message: string, options?: { icon?: string; ms?: number; tone?: string; undo?: () => void }): void;
  sheet(html: string, options?: {
    cls?: string;
    onClose?: () => void;
    onMount?: (root: HTMLElement, close: () => void) => void;
  }): () => void;
  closeSheet(): void;
  centerOf(element: HTMLElement): { x: number; y: number };
  hold(element: HTMLElement, duration: number, callbacks: {
    enabled?: () => boolean;
    done: () => void;
    cancel?: () => void;
  }): void;
  resetIdle(): void;
  setMode(mode: LegacyDashboard['mode']): void;
  go(view: string, options?: { rerender?: boolean; preserveIdle?: boolean }): void;
  rerender(): void;
  fmt: {
    time(date: Date, showPeriod?: boolean): string;
    hour(date: Date): string;
    ampm(date: Date): string;
    range(from: Date, until: Date): string;
    day(date: Date): string;
    dayShort(date: Date): string;
    month(date: Date): string;
    monthShort(date: Date): string;
    mins(minutes: number): string;
    rel(date: Date): string;
  };
  esc(value: string): string;
  icon(name: string, size?: number, className?: string): string;
  person(id: string): LegacyPerson;
  pstyle(person: string | LegacyPerson): string;
  avatar(person: string | LegacyPerson, size?: number, className?: string): string;
  dots(ids: string[], size?: number): string;
  events(): CalendarEvent[];
  calendarEvents?: () => CalendarEvent[];
  currentRoutine(): LegacyRoutine;
  weatherNow(now?: Date): {
    temp: number;
    cond: LegacyWeather['c'][number];
    label: string;
    hi: number;
    lo: number;
    summary: string;
    advice: string;
    hour: number;
  };
  hourly(count: number): Array<{ h: number; t: number; c: LegacyWeather['c'][number]; p: number; label: string }>;
  photoMeta(photo: LegacyPhoto): { date: string; monthYear: string; kicker: string; onThisDay: boolean; place: string };
  Slideshow: new (root: HTMLElement, options: LegacySlideshowOptions) => LegacySlideshow;
  openWeatherDetails?: () => void;
  openWeatherDetailsDialog?: () => () => void;
  openFloatingView?(view: import('./core/shell-state').FloatingView): void;
}

declare global {
  interface Window {
    App: LegacyDashboard;
    DATA: LegacyData;
    ICONS: Record<string, string>;
    homeHQCalendarSession?: string;
  }
  var App: LegacyDashboard;
}
