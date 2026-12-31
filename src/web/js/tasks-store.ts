import { signal } from '@preact/signals';
import { developmentListData } from './data';

export interface TaskPerson {
  id: string;
  name: string;
  color: string;
  rgb: string;
  ink: string;
}

export interface TaskItem {
  id: string;
  routineId: string;
  ownerId: string;
  title: string;
  emoji: string;
  stars: number;
  done: boolean;
  overdue: boolean;
  doneBy?: string;
}

export interface TaskRoutine { id: string; name: string; range: string; from: number; to: number }
export interface TaskState {
  people: TaskPerson[];
  routines: TaskRoutine[];
  tasks: TaskItem[];
  stars: Record<string, number>;
  week: Record<string, Array<number | null>>;
}

function initialState(): TaskState {
  const fixture = developmentListData;
  if (!fixture) return { people: [], routines: [], tasks: [], stars: {}, week: {} };
  return {
    people: [...fixture.people, fixture.family].map(person => ({
      id: person.id, name: person.name, color: person.color, rgb: person.rgb, ink: person.ink,
    })),
    routines: fixture.routines.map(({ id, name, range, from, to }) => ({ id, name, range, from, to })),
    tasks: fixture.chores.map(task => ({
      id: task.id, routineId: task.r, ownerId: task.who, title: task.title, emoji: task.emoji,
      stars: task.stars, done: task.done, overdue: Boolean(task.overdue), doneBy: task.doneBy,
    })),
    stars: { ...fixture.stars },
    week: Object.fromEntries(Object.entries(fixture.week).map(([id, days]) => [id, [...days]])),
  };
}

const state = signal<TaskState>(initialState());

export const tasksStore = {
  get value() { return state.value; },
  person(id: string) { return state.value.people.find(person => person.id === id) ?? state.value.people.find(person => person.id === 'family'); },
  complete(id: string, doneBy?: string) {
    const task = state.value.tasks.find(item => item.id === id);
    if (!task || task.done) return null;
    const earner = state.value.stars[task.ownerId] !== undefined
      ? task.ownerId
      : doneBy && state.value.stars[doneBy] !== undefined ? doneBy : null;
    state.value = {
      ...state.value,
      tasks: state.value.tasks.map(item => item.id === id ? { ...item, done: true, doneBy } : item),
      stars: earner && task.stars ? { ...state.value.stars, [earner]: state.value.stars[earner] + task.stars } : state.value.stars,
    };
    return { task, earner };
  },
  undo(id: string) {
    const task = state.value.tasks.find(item => item.id === id);
    if (!task?.done) return;
    const earner = state.value.stars[task.ownerId] !== undefined
      ? task.ownerId
      : task.doneBy && state.value.stars[task.doneBy] !== undefined ? task.doneBy : null;
    state.value = {
      ...state.value,
      tasks: state.value.tasks.map(item => item.id === id ? { ...item, done: false, doneBy: undefined } : item),
      stars: earner && task.stars ? { ...state.value.stars, [earner]: state.value.stars[earner] - task.stars } : state.value.stars,
    };
  },
};
