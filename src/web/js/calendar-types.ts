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

import type { DisplayMode, FloatingView, PageView, ToastIcon } from './core/shell-state';

export interface Dashboard {
  mode: DisplayMode;
  now(): Date;
  elapsedNow(): number;
  dayStart(date: Date): Date;
  addDays(date: Date, days: number): Date;
  sameDay(left: Date, right: Date): boolean;
  isNight(): boolean;
  go(page: PageView, options?: { preserveIdle?: boolean }): void;
  toast(message: string, options?: { icon?: ToastIcon; ms?: number; tone?: string; undo?: () => void }): void;
  closeSheet(): void;
  resetIdle(): void;
  setMode(mode: DisplayMode): void;
  openScreensaver(): void;
  showPhotosForNight(): void;
  wakeAmbient(): void;
  wakeNight(): void;
  openFloatingView(view: FloatingView): void;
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
}
