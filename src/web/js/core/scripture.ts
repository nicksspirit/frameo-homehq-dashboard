export interface ScripturePassage {
  id: string;
  reference: string;
  translation: string;
  text: string;
}

export interface WeeklyScripture {
  collectionVersion: string;
  weekStart: string;
  passage: ScripturePassage;
}

export type ScriptureState = {
  status: 'loading' | 'ready' | 'empty' | 'error';
  selection: WeeklyScripture | null;
  stale: boolean;
};

export type ScriptureEvent =
  | { type: 'reset' }
  | { type: 'load' }
  | { type: 'loaded'; selection: WeeklyScripture }
  | { type: 'empty' }
  | { type: 'failed' };

export const initialScriptureState: ScriptureState = { status: 'loading', selection: null, stale: false };

export function transitionScripture(state: ScriptureState, event: ScriptureEvent): ScriptureState {
  switch (event.type) {
    case 'reset': return initialScriptureState;
    case 'load': return { status: 'loading', selection: state.selection, stale: !!state.selection };
    case 'loaded': return { status: 'ready', selection: event.selection, stale: false };
    case 'empty': return { status: 'empty', selection: null, stale: false };
    case 'failed': return { status: 'error', selection: state.selection, stale: !!state.selection };
  }
}

function record(value: unknown): Record<string, unknown> | null {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
    ? value as Record<string, unknown> : null;
}

function nonempty(value: unknown): value is string {
  return typeof value === 'string' && value.trim().length > 0;
}

export function parseWeeklyScripture(value: unknown): WeeklyScripture | null {
  const selection = record(value);
  const passage = record(selection?.passage);
  if (!selection || !passage || !nonempty(selection.collectionVersion)
    || typeof selection.weekStart !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(selection.weekStart)
    || !nonempty(passage.id) || !nonempty(passage.reference) || !nonempty(passage.translation)
    || !nonempty(passage.text)) return null;
  return {
    collectionVersion: selection.collectionVersion,
    weekStart: selection.weekStart,
    passage: { id: passage.id, reference: passage.reference, translation: passage.translation, text: passage.text },
  };
}

export function localScriptureDateKey(date: Date): string {
  return [date.getFullYear(), date.getMonth() + 1, date.getDate(), date.getTimezoneOffset()].join('/');
}
