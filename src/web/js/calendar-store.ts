import { signal } from '@preact/signals';
import type { CalendarViewMode } from './core/calendar';

export interface CalendarViewState {
  mode: CalendarViewMode;
  focusDate: Date | null;
  scrollPositions: Record<string, number>;
}

export const calendarViewState = signal<CalendarViewState>({
  mode: 'day',
  focusDate: null,
  scrollPositions: {},
});

export function selectCalendarMode(mode: CalendarViewMode): void {
  calendarViewState.value = { ...calendarViewState.value, mode };
}

export function focusCalendarDate(date: Date | null): void {
  calendarViewState.value = { ...calendarViewState.value, focusDate: date };
}

export function saveCalendarScroll(period: string, top: number): void {
  calendarViewState.value = {
    ...calendarViewState.value,
    scrollPositions: { ...calendarViewState.value.scrollPositions, [period]: top },
  };
}

export function resetCalendarScroll(): void {
  calendarViewState.value = { ...calendarViewState.value, scrollPositions: {} };
}
