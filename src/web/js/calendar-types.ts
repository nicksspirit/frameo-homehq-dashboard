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

export type Dashboard = import('./globals').LegacyDashboard;
