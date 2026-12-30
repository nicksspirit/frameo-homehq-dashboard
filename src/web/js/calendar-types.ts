export interface CalendarEventRecord {
  id: string;
  title: string;
  start: number | string;
  end: number | string;
  allDay: boolean;
  color?: string;
  location?: string;
  notes?: string;
}

export interface CalendarEvent extends Omit<CalendarEventRecord, 'start' | 'end'> {
  start: Date;
  end: Date;
  loc: string;
  people: string[];
}

export interface CalendarSnapshot {
  events: CalendarEvent[];
  revision: number | null;
  range: string;
}

export interface CalendarStatus {
  configured: boolean;
  loading: boolean;
  revision?: number;
  hasSnapshot?: boolean;
  browser?: boolean;
  checking?: boolean;
  error?: string | null;
  rangeError?: string;
  lastChecked?: number;
}

export interface DashboardView {
  show(root: HTMLElement): void;
  resume?(root: HTMLElement): void;
  hide?(): void;
}

export interface Dashboard {
  $<T extends HTMLElement = HTMLElement>(selector: string, root?: ParentNode): T | null;
  start(): void;
  calendarEvents?: () => CalendarEvent[];
  openWeatherDetails?: () => void;
  openWeatherDetailsDialog?: () => () => void;
  now(): Date;
  dayStart(date: Date): Date;
  addDays(date: Date, days: number): Date;
  sameDay(left: Date, right: Date): boolean;
  register(name: string, view: DashboardView): void;
  on(name: 'minute', listener: (date: Date) => void): void;
  on(name: 'mode', listener: (mode: Dashboard['mode']) => void): void;
  on(name: string, listener: (value: any) => void): void;
  off(name: string, listener: (value: any) => void): void;
  emit(name: string, value?: any): void;
  toast(message: string, options?: { icon?: string; ms?: number }): void;
  Slideshow: new (root: HTMLElement, options: { layout: string; captions: boolean; interval: number; onChange?: (slide: any) => void }) => {
    start(): void;
    stop(): void;
  };
  state: { photos: Array<Record<string, any>>; [key: string]: any };
  fmt: {
    time(date: Date, showPeriod?: boolean): string;
    ampm(date: Date): string;
    month(date: Date): string;
    day(date: Date): string;
    dayShort(date: Date): string;
    range(from: Date, until: Date): string;
    rel(date: Date): string;
  };
  weatherNow(date: Date): { temp: number; cond: string; label: string; summary: string };
  hourly(count: number): { h: number; t: number; c: string }[];
  icon(name: string, size: number): string;
  mode: 'day' | 'ambient' | 'night' | 'nightdash';
  current: string;
  setMode(mode: Dashboard['mode']): void;
  go(view: string): void;
}
