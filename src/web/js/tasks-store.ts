import { signal } from '@preact/signals';
import { err, ok, type Result } from './result';
import { frameApi, type FrameApiError } from './frame-api';
import { isLocalDate, localDate, validateTodoTitle } from './core/lists';

export { localDate };

export interface TodoTask {
  readonly id: string;
  readonly title: string;
  readonly date: string;
  readonly createdDate: string;
  readonly createdAt: number;
  readonly completedDate: string | null;
  readonly completedAt: number | null;
  readonly overdue: boolean;
  readonly overdueDays: number;
}

export interface TodoChecklist {
  readonly selectedDate: string;
  readonly active: readonly TodoTask[];
  readonly completed: readonly TodoTask[];
}

export type ListStoreError = FrameApiError | { kind: 'invalid-response' | 'invalid-title' | 'invalid-date' };
export interface TodoState {
  readonly checklist: TodoChecklist | null;
  readonly loading: boolean;
  readonly saving: boolean;
  readonly error: ListStoreError | null;
}

const emptyState: TodoState = { checklist: null, loading: false, saving: false, error: null };
const state = signal<TodoState>(emptyState);

function validTask(value: unknown): value is TodoTask {
  if (!value || typeof value !== 'object') return false;
  const task = value as Partial<TodoTask>;
  return typeof task.id === 'string' && typeof task.title === 'string'
    && typeof task.date === 'string' && typeof task.createdDate === 'string'
    && typeof task.createdAt === 'number' && (typeof task.completedDate === 'string' || task.completedDate === null)
    && (typeof task.completedAt === 'number' || task.completedAt === null)
    && typeof task.overdue === 'boolean' && typeof task.overdueDays === 'number';
}

function validChecklist(value: unknown): value is TodoChecklist {
  if (!value || typeof value !== 'object') return false;
  const checklist = value as Partial<TodoChecklist>;
  return typeof checklist.selectedDate === 'string' && Array.isArray(checklist.active)
    && Array.isArray(checklist.completed) && checklist.active.every(validTask) && checklist.completed.every(validTask);
}

function queryPath(path: string, values: Record<string, string>): string {
  const query = new URLSearchParams(values);
  return `${path}?${query.toString()}`;
}

async function requestChecklist(path: string, request: { method?: 'GET' | 'POST' } = {}): Promise<Result<TodoChecklist, ListStoreError>> {
  const response = await frameApi<unknown>(path, request);
  if (!response.ok) return err(response.error);
  if (!validChecklist(response.value)) return err({ kind: 'invalid-response' });
  return ok(response.value);
}

export const tasksStore = {
  get value() { return state.value; },

  async load(selectedDate: string, today: string): Promise<Result<TodoChecklist, ListStoreError>> {
    state.value = { ...state.value, loading: true, error: null };
    const result = await requestChecklist(queryPath('/api/todo', { date: selectedDate, today }));
    state.value = result.ok
      ? { checklist: result.value, loading: false, saving: false, error: null }
      : { ...state.value, loading: false, error: result.error };
    return result;
  },

  async add(title: string, selectedDate: string, today: string, now: number): Promise<Result<TodoChecklist, ListStoreError>> {
    const validTitle = validateTodoTitle(title);
    if (!validTitle.ok) return err({ kind: validTitle.error });
    if (!isLocalDate(selectedDate) || !isLocalDate(today)) return err({ kind: 'invalid-date' });
    return this.mutate(queryPath('/api/todo', { title: validTitle.value, date: selectedDate, createdDate: today, createdAt: String(now) }), 'POST', today);
  },

  async complete(task: TodoTask, today: string, now: number): Promise<Result<TodoChecklist, ListStoreError>> {
    return this.mutate(queryPath('/api/todo/complete', {
      id: task.id,
      completedDate: today,
      completedAt: String(now),
    }), 'POST', today);
  },

  async delete(task: TodoTask, today: string): Promise<Result<TodoChecklist, ListStoreError>> {
    return this.mutate(queryPath('/api/todo/delete', { id: task.id }), 'POST', today);
  },

  async mutate(path: string, method: 'GET' | 'POST', today: string): Promise<Result<TodoChecklist, ListStoreError>> {
    const selectedDate = state.value.checklist?.selectedDate ?? today;
    state.value = { ...state.value, saving: true, error: null };
    const mutation = await frameApi<unknown>(path, { method });
    if (!mutation.ok) {
      state.value = { ...state.value, loading: false, saving: false, error: mutation.error };
      return err(mutation.error);
    }
    const result = await requestChecklist(queryPath('/api/todo', { date: selectedDate, today }));
    state.value = result.ok
      ? { checklist: result.value, loading: false, saving: false, error: null }
      : { ...state.value, loading: false, saving: false, error: result.error };
    return result;
  },
};
