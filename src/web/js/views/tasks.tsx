import { useEffect, useState } from 'preact/hooks';
import type { Dashboard } from '../calendar-types';
import { localDate, tasksStore, type TodoTask } from '../tasks-store';
import styles from './tasks.module.css';

function shiftDate(value: string, days: number): string {
  const [year, month, day] = value.split('-').map(Number);
  const date = new Date(year, month - 1, day + days);
  return localDate(date);
}

function errorText(error: { kind: string; status?: number } | null): string {
  if (!error) return '';
  if (error.kind === 'missing-session') return 'Waiting for the frame connection.';
  if (error.kind === 'wrong-origin') return 'Open HomeHQ from the frame to edit this list.';
  if (error.kind === 'http' && error.status === 400) return 'Check the task details and try again.';
  if (error.kind === 'http' && error.status === 404) return 'That task is no longer available. Refresh the list.';
  if (error.kind === 'http' && error.status === 409) return 'That task has already been completed.';
  return 'The To-do list could not be updated. Try again.';
}

function TaskRow({ task, completed, saving, confirming, onComplete, onDelete, onConfirm, onCancel }: {
  task: TodoTask;
  completed: boolean;
  saving: boolean;
  confirming: boolean;
  onComplete(): void;
  onDelete(): void;
  onConfirm(): void;
  onCancel(): void;
}) {
  return <li class={styles.taskRow} data-task-id={task.id} data-task-state={completed ? 'done' : 'open'}>
    <div class={styles.taskCopy}>
      <b>{task.title}</b>
      <span class={styles.taskMeta}>
        {task.date !== task.createdDate && <>Added {task.createdDate} · </>}
        {task.overdue && !completed ? `Overdue ${task.overdueDays} ${task.overdueDays === 1 ? 'day' : 'days'}` : completed ? `Completed ${task.completedDate}` : `For ${task.date}`}
      </span>
    </div>
    {confirming ? <div class={styles.deleteConfirm} role="group" aria-label={`Delete ${task.title}?`}>
      <span>Delete this task?</span>
      <div class={styles.deleteConfirmActions}>
        <button type="button" class={styles.cancelDeleteButton} disabled={saving} onClick={onCancel}>Keep task</button>
        <button type="button" class={styles.confirmDeleteButton} disabled={saving} onClick={onConfirm}>{saving ? 'Deleting…' : 'Delete task'}</button>
      </div>
    </div> : <div class={styles.taskActions}>
      {!completed && <button type="button" class={styles.completeButton} disabled={saving} onClick={onComplete}>Complete</button>}
      <button type="button" class={styles.deleteButton} disabled={saving} aria-label={`Delete ${task.title}`} onClick={onDelete}>Delete</button>
    </div>}
  </li>;
}

export function TasksView({ app, active }: { app: Dashboard; active: boolean }) {
  const [selectedDate, setSelectedDate] = useState(() => localDate(app.now()));
  const [title, setTitle] = useState('');
  const [confirmingId, setConfirmingId] = useState<string | null>(null);
  const today = localDate(app.now());
  const state = tasksStore.value;
  const checklist = state.checklist?.selectedDate === selectedDate ? state.checklist : null;

  useEffect(() => {
    if (active) void tasksStore.load(selectedDate, today);
  }, [active, selectedDate, today]);

  useEffect(() => {
    if (confirmingId && !state.checklist?.active.concat(state.checklist.completed).some(task => task.id === confirmingId)) {
      setConfirmingId(null);
    }
  }, [confirmingId, state.checklist]);

  async function addTask(event: Event) {
    event.preventDefault();
    const cleanTitle = title.trim();
    if (!cleanTitle) return;
    const result = await tasksStore.add(cleanTitle, selectedDate, today, app.now().getTime());
    if (!result.ok) {
      app.toast(errorText(result.error), { tone: 'error' });
      return;
    }
    setTitle('');
    app.toast('Task added', { icon: 'check' });
  }

  async function complete(task: TodoTask) {
    setConfirmingId(null);
    const result = await tasksStore.complete(task, today, app.now().getTime());
    app.toast(result.ok ? 'Task completed' : errorText(result.error), { icon: result.ok ? 'check' : undefined, tone: result.ok ? 'default' : 'error' });
  }

  async function remove(task: TodoTask) {
    const result = await tasksStore.delete(task, today);
    setConfirmingId(null);
    app.toast(result.ok ? 'Task deleted' : errorText(result.error), { icon: result.ok ? 'check' : undefined, tone: result.ok ? 'default' : 'error' });
  }

  const activeTasks = checklist?.active ?? [];
  const completedTasks = checklist?.completed ?? [];
  return <div class={styles.tasks}>
    <header class={styles.header}>
      <div class={styles.title}><div class="label">Household list</div><h1 class="serif">To-do</h1></div>
      <div class={styles.dateControls} aria-label="Checklist date">
        <button type="button" aria-label="Previous day" onClick={() => setSelectedDate(date => shiftDate(date, -1))}>‹</button>
        <input aria-label="Selected checklist date" type="date" value={selectedDate} onInput={event => setSelectedDate(event.currentTarget.value)} />
        <button type="button" aria-label="Next day" onClick={() => setSelectedDate(date => shiftDate(date, 1))}>›</button>
        <button type="button" class={styles.todayButton} onClick={() => setSelectedDate(today)}>Today</button>
      </div>
      <div class={styles.dateCaption}>{selectedDate === today ? 'Today' : selectedDate}</div>
    </header>

    <form class={styles.addForm} onSubmit={addTask}>
      <label class={styles.visuallyHidden} for="todo-title">Add a task</label>
      <input id="todo-title" value={title} placeholder="Add a task…" maxlength={200}
        onInput={event => setTitle(event.currentTarget.value)} />
      <button type="submit" disabled={!title.trim() || state.saving}>Add task</button>
    </form>

    {state.error && <p class={styles.error} role="alert">{errorText(state.error)} <button type="button" onClick={() => void tasksStore.load(selectedDate, today)}>Try again</button></p>}
    {state.loading && !checklist && <p class={styles.status} role="status">Loading tasks…</p>}
    {(!state.loading || checklist) && checklist && <div class={styles.lists}>
      <section class={styles.listSection} aria-labelledby="active-tasks-title">
        <header class={styles.sectionHeader}><h2 id="active-tasks-title">Active</h2><span>{activeTasks.length}</span></header>
        {activeTasks.length ? <ul class={styles.taskList}>{activeTasks.map(task => <TaskRow key={task.id} task={task} completed={false}
          saving={state.saving} confirming={confirmingId === task.id}
          onComplete={() => void complete(task)} onDelete={() => setConfirmingId(task.id)}
          onConfirm={() => void remove(task)} onCancel={() => setConfirmingId(null)} />)}</ul>
          : <p class={styles.empty}>Nothing due on this date.</p>}
      </section>
      <section class={styles.listSection} aria-labelledby="completed-tasks-title">
        <header class={styles.sectionHeader}><h2 id="completed-tasks-title">Completed</h2><span>{completedTasks.length}</span></header>
        {completedTasks.length ? <ul class={`${styles.taskList} ${styles.completedList}`}>{completedTasks.map(task => <TaskRow key={task.id} task={task} completed
          saving={state.saving} confirming={confirmingId === task.id}
          onComplete={() => undefined} onDelete={() => setConfirmingId(task.id)}
          onConfirm={() => void remove(task)} onCancel={() => setConfirmingId(null)} />)}</ul>
          : <p class={styles.empty}>Completed tasks stay here until the end of their creation month.</p>}
      </section>
    </div>}
  </div>;
}
