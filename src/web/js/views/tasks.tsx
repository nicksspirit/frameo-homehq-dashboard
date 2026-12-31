import { signal } from '@preact/signals';
import { useEffect, useState } from 'preact/hooks';
import type { Dashboard } from '../calendar-types';
import { PageTimers } from '../core/page-timers';
import { tasksStore, type TaskItem } from '../tasks-store';
import styles from './tasks.module.css';

const lanes = ['alex', 'jordan', 'maya', 'otto', 'any'];
const weekdays = ['M', 'T', 'W', 'T', 'F', 'S', 'S'];
const pendingTasks = signal<ReadonlySet<string>>(new Set());
const taskTimers = new PageTimers();

function scheduleCompletion(app: Dashboard, itemId: string, doneBy?: string) {
  const item = tasksStore.value.tasks.find(task => task.id === itemId);
  if (!item || item.done || pendingTasks.value.has(itemId)) return;
  pendingTasks.value = new Set([...pendingTasks.value, itemId]);
  taskTimers.schedule(() => {
    const nextPending = new Set(pendingTasks.value);
    nextPending.delete(itemId);
    pendingTasks.value = nextPending;
    const result = tasksStore.complete(item.id, doneBy);
    if (!result) return;
    const routineTasks = tasksStore.value.tasks.filter(task => task.routineId === item.routineId);
    if (routineTasks.length > 0 && routineTasks.every(task => task.done)) {
      const routineName = tasksStore.value.routines.find(value => value.id === item.routineId)?.name ?? 'Routine';
      app.toast(`${routineName} routine complete! Everyone crushed it.`, { icon: 'star', ms: 5000 });
      return;
    }
    const earnerName = result.earner ? tasksStore.person(result.earner)?.name : undefined;
    const stars = result.earner && item.stars ? ` · +${item.stars}★ ${earnerName}` : '';
    app.toast(`${item.title} done${stars}`, { icon: 'check', undo: () => tasksStore.undo(item.id) });
  }, 350);
}

function ProgressRing({ done, total }: { done: number; total: number }) {
  const progress = total ? done * 100 / total : 0;
  return <svg class={styles.ring} viewBox="0 0 100 100" aria-hidden="true">
    <circle class={styles.ringBackground} cx="50" cy="50" r="44" />
    <circle class={styles.ringForeground} cx="50" cy="50" r="44" pathLength="100" transform="rotate(-90 50 50)" stroke-dasharray={`${progress} 100`} />
  </svg>;
}

function TaskLane({ ownerId, activeRoutine, pending, today, onToggle }: { ownerId: string; activeRoutine: string; pending: ReadonlySet<string>; today: number; onToggle(id: string): void }) {
  const state = tasksStore.value;
  const person = tasksStore.person(ownerId);
  const items = state.tasks.filter(task => task.routineId === activeRoutine && task.ownerId === ownerId)
    .sort((left, right) => Number(left.done) - Number(right.done) || Number(right.overdue) - Number(left.overdue));
  const completed = items.filter(item => item.done).length;
  const complete = items.length > 0 && completed === items.length;
  const starCount = state.stars[ownerId];
  const style = person ? { '--c': person.color, '--c-rgb': person.rgb, '--c-ink': person.ink } : undefined;

  return <section class={`${styles.lane}${complete ? ` ${styles.laneComplete}` : ''}`} data-lane={ownerId} style={style}>
    <header class={styles.laneHeader}>
      {person && <span class={styles.avatar} aria-hidden="true">{ownerId === 'any' ? '★' : person.name[0]}</span>}
      <div class={styles.ownerName}><b>{ownerId === 'any' ? 'Anyone' : person?.name ?? 'Household'}</b>
        {starCount !== undefined
          ? <span class={styles.stars} aria-label={`${starCount} stars`}>★ <span class={styles.number}>{starCount}</span></span>
          : <span class={styles.ownerSub}>{ownerId === 'any' ? 'Up for grabs' : items.length ? `${completed} of ${items.length}` : 'Nothing'}</span>}
      </div>
      <div class={styles.progress} aria-label={`${completed} of ${items.length} complete`}>
        <ProgressRing done={completed} total={items.length} />
        <span class={styles.progressNumber}>{complete ? '✓' : items.length ? `${completed}/${items.length}` : '–'}</span>
      </div>
    </header>
    <div class={styles.taskList}>
      {items.length ? items.map(item => <TaskRow key={item.id} item={item} personName={item.doneBy ? tasksStore.person(item.doneBy)?.name : undefined}
        pending={pending.has(item.id)} onToggle={() => onToggle(item.id)} />) : <div class={styles.emptyLane}>Nothing this {activeRoutine === 'evening' ? 'evening' : activeRoutine === 'morning' ? 'morning' : 'afternoon'}</div>}
      {complete && <div class={styles.allDone}>All done<i>!</i></div>}
    </div>
    {state.week[ownerId] && <div class={styles.week}>
      <div class={styles.weekLabel}>This week</div>
      <div class={styles.weekRow}>{weekdays.map((day, index) => {
        const status = index > today ? styles.weekFuture : index === today ? styles.weekToday : state.week[ownerId][index] ? styles.weekHit : styles.weekMiss;
        return <span class={status}><i />{day}</span>;
      })}</div>
    </div>}
  </section>;
}

function TaskRow({ item, personName, pending, onToggle }: { item: TaskItem; personName?: string; pending: boolean; onToggle(): void }) {
  return <button type="button" class={`${styles.task}${item.done ? ` ${styles.taskDone}` : ''}${pending ? ` ${styles.taskChecking}` : ''}${item.overdue && !item.done ? ` ${styles.taskOverdue}` : ''}`}
    data-ch={item.id} data-task-id={item.id} data-owner={item.ownerId} data-task-state={pending ? 'checking' : item.done ? 'done' : 'open'} data-done-by={item.doneBy ?? ''} aria-pressed={item.done} onClick={onToggle}>
    <span class={styles.taskEmoji}>{item.emoji}<span class={styles.taskCheck}><svg viewBox="0 0 24 24" width="30" height="30" aria-hidden="true"><path d="M5 12.5l4.5 4.5L19 7" /></svg></span></span>
    <span class={styles.taskText}><b>{item.title}</b>
      {item.overdue && !item.done ? <small class={styles.late}>Overdue</small>
        : item.stars ? <small>★ {item.stars}{personName ? ` · ${personName}` : ''}</small>
          : personName ? <small>by {personName}</small> : null}
    </span>
  </button>;
}

export function TasksView({ app, active }: { app: Dashboard; active: boolean }) {
  const [selectedRoutine, setSelectedRoutine] = useState<string | null>(null);
  const pending = pendingTasks.value;
  const state = tasksStore.value;
  const automatic = state.routines.find(routine => app.now().getHours() >= routine.from && app.now().getHours() < routine.to)
    ?? state.routines[state.routines.length - 1];
  const routine = state.routines.find(item => item.id === selectedRoutine) ?? automatic;
  const routineItems = routine ? state.tasks.filter(item => item.routineId === routine.id) : [];
  const completed = routineItems.filter(item => item.done).length;
  const today = (app.now().getDay() + 6) % 7;

  useEffect(() => {
    if (active) taskTimers.resume(); else taskTimers.pause();
  }, [active]);

  function toggle(itemId: string) {
    const item = tasksStore.value.tasks.find(task => task.id === itemId);
    if (!item || pending.has(itemId)) return;
    if (item.done) { tasksStore.undo(itemId); return; }
    if (item.ownerId === 'any') { app.openFloatingView?.({ kind: 'task-attribution', choreId: item.id }); return; }
    scheduleCompletion(app, item.id);
  }

  return <div class={styles.tasks}>
    <header class={styles.header}>
      <div class={styles.title}><div class="label">{routine && automatic?.id === routine.id ? 'Right now · ' : ''}{routine?.range ?? 'Any time'}</div><h1 class="serif">{routine?.name ?? 'To-do'}</h1></div>
      {state.routines.length > 1 && <div class={styles.segments} role="group" aria-label="Task time of day">
        {state.routines.map(item => <button type="button" class={selectedRoutine === item.id || (!selectedRoutine && automatic?.id === item.id) ? styles.segmentActive : styles.segment}
          aria-pressed={(selectedRoutine ?? automatic?.id) === item.id} onClick={() => setSelectedRoutine(item.id === automatic?.id ? null : item.id)}>{item.name}</button>)}
      </div>}
      <div class={styles.total}><span class={styles.number}>{completed}<small>/{routineItems.length}</small></span><div class={styles.bar}><i style={{ width: `${routineItems.length ? completed / routineItems.length * 100 : 0}%` }} /></div><span class="label">done</span></div>
    </header>
    {routineItems.length ? <div class={styles.lanes}>{lanes.map(ownerId => <TaskLane key={ownerId} ownerId={ownerId} activeRoutine={routine!.id} pending={pending} today={today} onToggle={toggle} />)}</div>
      : <div class={styles.emptyState}>No active tasks</div>}
  </div>;
}

export function TaskAttribution({ app, choreId }: { app: Dashboard; choreId: string }) {
  const item = tasksStore.value.tasks.find(task => task.id === choreId);
  if (!item) return null;
  return <section class="sheet-pad" aria-labelledby="task-attribution-title">
    <div class="label">{item.emoji} {item.title}</div><h2 class="serif sheet-h" id="task-attribution-title">Who did it?</h2>
    <div class="add-who add-who--big">{tasksStore.value.people.map(person => <button type="button" class="who-btn" data-by={person.id} style={{ '--c': person.color, '--c-rgb': person.rgb, '--c-ink': person.ink }}
      onClick={() => { app.closeSheet(); scheduleCompletion(app, item.id, person.id); }}>
      <span class="avatar" style={{ width: 88, height: 88, fontSize: 34 }}>{person.name[0]}</span><span>{person.name}</span>
    </button>)}</div>
  </section>;
}
