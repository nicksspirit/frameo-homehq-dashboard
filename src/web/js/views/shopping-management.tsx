import { useEffect, useRef, useState } from 'preact/hooks';
import type { ComponentChildren } from 'preact';
import { shoppingStore } from '../shopping-store';
import type { Dashboard } from '../calendar-types';
import styles from './shopping-management.module.css';
import formStyles from './shopping-form.module.css';
import { useKeyboardSafeSurface } from './shopping-keyboard';
import { ShoppingSelect, shoppingCategoryOptions, shoppingStoreOptions } from './shopping-fields';

const categories = ['Produce', 'Bakery', 'Meat & Fish', 'Dairy & Eggs', 'Pantry', 'Frozen', 'Snacks', 'Household', 'Other'];
const primaryButton = `${formStyles.button} ${formStyles.primary}`;

function errorText(error: { kind: string; status?: number } | null) {
  if (!error) return '';
  if (error.kind === 'http' && error.status === 409) return 'That name is already in use.';
  if (error.kind === 'http' && error.status === 404) return 'That entry is no longer available.';
  return 'The change could not be saved. Try again.';
}

function ResultNotice({ error, success }: { error: { kind: string; status?: number } | null; success: string }) {
  return error ? <p class={styles.error} role="alert">{errorText(error)}</p> : success ? <p class={styles.success} role="status">{success}</p> : null;
}

function ShoppingManagementPanel({ title, app, children }: { title: string; app: Dashboard; children: ComponentChildren }) {
  const panel = useRef<HTMLElement>(null);
  useKeyboardSafeSurface(panel);
  return <section ref={panel} class={styles.panel}>
    <header class={styles.header}>
      <h2 class="serif">{title}</h2>
      <button type="button" class={formStyles.button} onClick={() => app.closeSheet()}>Done</button>
    </header>
    <div class={styles.body}>{children}</div>
  </section>;
}

export function ManageStores({ app }: { app: Dashboard }) {
  const state = shoppingStore.value;
  const stores = state.snapshot?.stores ?? [];
  const [newName, setNewName] = useState('');
  const [editingId, setEditingId] = useState<string | null>(null);
  const [removingId, setRemovingId] = useState<string | null>(null);
  const [editName, setEditName] = useState('');
  const [error, setError] = useState<{ kind: string; status?: number } | null>(null);
  const [success, setSuccess] = useState('');

  async function save(result: Awaited<ReturnType<typeof shoppingStore.addStore>>, message: string) {
    setError(result.ok ? null : result.error);
    setSuccess(result.ok ? message : '');
    if (result.ok) app.toast(message, { icon: 'check' });
  }

  const editInput = useRef<HTMLInputElement>(null);
  useEffect(() => { if (editingId) editInput.current?.focus(); }, [editingId]);

  return <ShoppingManagementPanel title="Manage Stores" app={app}>
      <form class={styles.form} onSubmit={event => { event.preventDefault(); const name = newName.trim(); if (!name) return;
        void shoppingStore.addStore(name).then(result => { void save(result, `${name} added`); if (result.ok) setNewName(''); }); }}>
        <h3>Add a Store</h3>
        <div class={styles.formRow}>
          <label class={formStyles.field} for="new-store">Store name
            <input class={formStyles.control} id="new-store" value={newName} maxlength={80} enterkeyhint="done" onInput={event => setNewName(event.currentTarget.value)} />
          </label>
          <button class={primaryButton} type="submit" disabled={!newName.trim() || state.saving}>Add Store</button>
        </div>
      </form>
      <div class={styles.sectionHeading}>
        <h3>Your Stores</h3>
        <span>{stores.length}</span>
      </div>
      <ul class={styles.rows}>{stores.map(store => <li key={store.id}>
      {removingId === store.id ? <div class={styles.confirmation} role="group" aria-label={`Remove ${store.name}?`}>
        <span>Items assigned to {store.name} will move to No store.</span>
        <div class={styles.rowActions}>
          <button type="button" class={styles.quietButton} disabled={state.saving} onClick={() => setRemovingId(null)}>Keep Store</button>
          <button type="button" class={styles.dangerButton} disabled={state.saving} onClick={() => {
            void shoppingStore.removeStore(store).then(result => {
              void save(result, `${store.name} removed; its items have no Store.`);
              if (result.ok) setRemovingId(null);
            });
          }}>Remove Store</button>
        </div>
      </div> : editingId === store.id ? <form class={styles.formRow} onSubmit={event => { event.preventDefault();
        void shoppingStore.renameStore(store, editName.trim()).then(result => { void save(result, 'Store renamed'); if (result.ok) setEditingId(null); }); }}>
        <label class={formStyles.field}>Store name
          <input ref={editInput} class={formStyles.control} aria-label={`Rename ${store.name}`} value={editName} maxlength={80} enterkeyhint="done" onInput={event => setEditName(event.currentTarget.value)} />
        </label>
        <div class={styles.rowActions}>
          <button type="button" class={formStyles.button} onClick={() => setEditingId(null)}>Cancel</button>
          <button class={primaryButton} type="submit" disabled={!editName.trim() || state.saving}>Save</button>
        </div>
      </form> : <>
        <b>{store.name}</b><div class={styles.rowActions}>
          <button type="button" onClick={() => { setEditingId(store.id); setEditName(store.name); }}>Rename</button>
          <button type="button" class={styles.dangerButton} onClick={() => setRemovingId(store.id)}>Remove</button>
        </div>
      </>}
      </li>)}</ul>
      {!stores.length && <p class={styles.empty}>No Stores yet. Add the first Store above.</p>}
      <ResultNotice error={error} success={success} />
  </ShoppingManagementPanel>;
}

export function ManageUsuals({ app }: { app: Dashboard }) {
  const state = shoppingStore.value;
  const snapshot = state.snapshot;
  const usuals = snapshot?.usuals ?? [];
  const [name, setName] = useState('');
  const [category, setCategory] = useState('Other');
  const [storeId, setStoreId] = useState('');
  const [editingId, setEditingId] = useState<string | null>(null);
  const [removingId, setRemovingId] = useState<string | null>(null);
  const [edit, setEdit] = useState({ name: '', category: 'Other', storeId: '' });
  const [error, setError] = useState<{ kind: string; status?: number } | null>(null);
  const [success, setSuccess] = useState('');
  const categoryList = [...new Set([...categories, ...(snapshot?.recyclable.map(item => item.category) ?? [])])];
  const categoryOptions = shoppingCategoryOptions(categoryList);
  const storeOptions = shoppingStoreOptions(snapshot?.stores ?? []);

  async function save(result: Awaited<ReturnType<typeof shoppingStore.addStore>>, message: string) {
    setError(result.ok ? null : result.error);
    setSuccess(result.ok ? message : '');
    if (result.ok) app.toast(message, { icon: 'check' });
  }

  const editInput = useRef<HTMLInputElement>(null);
  useEffect(() => { if (editingId) editInput.current?.focus(); }, [editingId]);

  return <ShoppingManagementPanel title="Manage Usuals" app={app}>
      <form class={styles.usualForm} onSubmit={event => { event.preventDefault(); const cleanName = name.trim(); if (!cleanName) return;
        void shoppingStore.addUsual(cleanName, category, storeId || null).then(result => { void save(result, `${cleanName} added to Usuals`); if (result.ok) setName(''); }); }}>
        <h3>Add a Usual</h3>
        <label class={formStyles.field} for="usual-name">Item name
          <input class={formStyles.control} id="usual-name" value={name} maxlength={120} enterkeyhint="done" onInput={event => setName(event.currentTarget.value)} />
        </label>
        <div class={styles.fieldRow}>
          <ShoppingSelect id="usual-category" label="Category" accessibleLabel="Usual category" value={category} options={categoryOptions} onChange={setCategory} />
          <ShoppingSelect id="usual-store" label="Preferred Store" accessibleLabel="Usual preferred Store" value={storeId} options={storeOptions} onChange={setStoreId} />
          <button class={primaryButton} type="submit" disabled={!name.trim() || state.saving}>Add Usual</button>
        </div>
      </form>
      <div class={styles.sectionHeading}>
        <h3>Saved Usuals</h3>
        <span>{usuals.length}</span>
      </div>
      <ul class={styles.rows}>{usuals.map(usual => <li key={usual.id}>
      {removingId === usual.id ? <div class={styles.confirmation} role="group" aria-label={`Remove ${usual.name} from Usuals?`}>
        <span>Remove {usual.name} from Usuals?</span>
        <div class={styles.rowActions}>
          <button type="button" class={styles.quietButton} disabled={state.saving} onClick={() => setRemovingId(null)}>Keep Usual</button>
          <button type="button" class={styles.dangerButton} disabled={state.saving} onClick={() => {
            void shoppingStore.removeUsual(usual).then(result => {
              void save(result, `${usual.name} removed`);
              if (result.ok) setRemovingId(null);
            });
          }}>Remove Usual</button>
        </div>
      </div> : editingId === usual.id ? <form class={styles.editForm} onSubmit={event => { event.preventDefault();
        void shoppingStore.updateUsual(usual, edit.name.trim(), edit.category, edit.storeId || null).then(result => { void save(result, 'Usual updated'); if (result.ok) setEditingId(null); }); }}>
        <label class={formStyles.field}>Item name
          <input ref={editInput} class={formStyles.control} aria-label="Usual name" value={edit.name} maxlength={120} enterkeyhint="done" onInput={event => setEdit({ ...edit, name: event.currentTarget.value })} />
        </label>
        <div class={styles.fieldRow}>
          <ShoppingSelect label="Category" accessibleLabel="Edit Usual category" value={edit.category} options={categoryOptions}
            onChange={category => setEdit(current => ({ ...current, category }))} />
          <ShoppingSelect label="Preferred Store" accessibleLabel="Edit Usual preferred Store" value={edit.storeId} options={storeOptions}
            onChange={storeId => setEdit(current => ({ ...current, storeId }))} />
          <div class={styles.rowActions}>
            <button type="button" class={formStyles.button} onClick={() => setEditingId(null)}>Cancel</button>
            <button class={primaryButton} type="submit" disabled={!edit.name.trim() || state.saving}>Save</button>
          </div>
        </div>
      </form> : <>
        <span><b>{usual.name}</b><small>{usual.category} · {(snapshot?.stores ?? []).find(store => store.id === usual.preferredStoreId)?.name ?? 'No store'}</small></span>
        <div class={styles.rowActions}>
          <button type="button" onClick={() => { setEditingId(usual.id); setEdit({ name: usual.name, category: usual.category, storeId: usual.preferredStoreId ?? '' }); }}>Edit</button>
          <button type="button" class={styles.dangerButton} onClick={() => setRemovingId(usual.id)}>Remove</button>
        </div>
      </>}
      </li>)}</ul>
      {!usuals.length && <p class={styles.empty}>No Usuals yet. Add a repeat item above.</p>}
      <ResultNotice error={error} success={success} />
  </ShoppingManagementPanel>;
}
