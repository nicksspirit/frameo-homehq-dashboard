import { useRef, useState } from 'preact/hooks';
import { shoppingStore } from '../shopping-store';
import type { Dashboard } from '../calendar-types';
import styles from './shopping-management.module.css';
import { useKeyboardSafeSurface } from './shopping-keyboard';

const categories = ['Produce', 'Bakery', 'Meat & Fish', 'Dairy & Eggs', 'Pantry', 'Frozen', 'Snacks', 'Household', 'Other'];

function errorText(error: { kind: string; status?: number } | null) {
  if (!error) return '';
  if (error.kind === 'http' && error.status === 409) return 'That name is already in use.';
  if (error.kind === 'http' && error.status === 404) return 'That entry is no longer available.';
  return 'The change could not be saved. Try again.';
}

function ResultNotice({ error, success }: { error: { kind: string; status?: number } | null; success: string }) {
  return error ? <p class={styles.error} role="alert">{errorText(error)}</p> : success ? <p class={styles.success} role="status">{success}</p> : null;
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

  const panel = useRef<HTMLElement>(null);
  useKeyboardSafeSurface(panel);

  return <section ref={panel} class={styles.panel}>
    <header class={styles.header}>
      <div>
        <p class="label">Shopping</p>
        <h2 class="serif">Manage Stores</h2>
        <p>Add, rename, or remove the places where you shop.</p>
      </div>
    </header>
    <div class={styles.body}>
      <form class={styles.form} onSubmit={event => { event.preventDefault(); const name = newName.trim(); if (!name) return;
        void shoppingStore.addStore(name).then(result => { void save(result, `${name} added`); if (result.ok) setNewName(''); }); }}>
        <label for="new-store">Add a Store</label>
        <div class={styles.formRow}>
          <input id="new-store" value={newName} maxlength={80} placeholder="Store name" onInput={event => setNewName(event.currentTarget.value)} />
          <button type="submit" disabled={!newName.trim() || state.saving}>Add Store</button>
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
        <input aria-label={`Rename ${store.name}`} value={editName} maxlength={80} onInput={event => setEditName(event.currentTarget.value)} />
        <button type="submit" disabled={!editName.trim() || state.saving}>Save</button>
        <button type="button" class={styles.quietButton} onClick={() => setEditingId(null)}>Cancel</button>
      </form> : <>
        <b>{store.name}</b><div class={styles.rowActions}>
          <button type="button" onClick={() => { setEditingId(store.id); setEditName(store.name); }}>Rename</button>
          <button type="button" class={styles.dangerButton} onClick={() => setRemovingId(store.id)}>Remove</button>
        </div>
      </>}
      </li>)}</ul>
      {!stores.length && <p class={styles.empty}>No Stores yet. Add the first Store above.</p>}
      <ResultNotice error={error} success={success} />
    </div>
    <footer class={styles.footer}>
      <button type="button" class={styles.close} onClick={() => app.closeSheet()}>Done</button>
    </footer>
  </section>;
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

  async function save(result: Awaited<ReturnType<typeof shoppingStore.addStore>>, message: string) {
    setError(result.ok ? null : result.error);
    setSuccess(result.ok ? message : '');
    if (result.ok) app.toast(message, { icon: 'check' });
  }

  const panel = useRef<HTMLElement>(null);
  useKeyboardSafeSurface(panel);

  return <section ref={panel} class={styles.panel}>
    <header class={styles.header}>
      <div>
        <p class="label">Shopping</p>
        <h2 class="serif">Manage Usuals</h2>
        <p>Save repeat items for faster shopping-list updates.</p>
      </div>
    </header>
    <div class={styles.body}>
      <form class={styles.usualForm} onSubmit={event => { event.preventDefault(); const cleanName = name.trim(); if (!cleanName) return;
        void shoppingStore.addUsual(cleanName, category, storeId || null).then(result => { void save(result, `${cleanName} added to Usuals`); if (result.ok) setName(''); }); }}>
        <label for="usual-name">Add a Usual</label>
        <input id="usual-name" value={name} maxlength={120} placeholder="Item name" onInput={event => setName(event.currentTarget.value)} />
        <div class={styles.fieldRow}>
          <label for="usual-category">Category
            <select id="usual-category" aria-label="Usual category" value={category} onChange={event => setCategory(event.currentTarget.value)}>{categoryList.map(value => <option value={value}>{value}</option>)}</select>
          </label>
          <label for="usual-store">Preferred Store
            <select id="usual-store" aria-label="Usual preferred Store" value={storeId} onChange={event => setStoreId(event.currentTarget.value)}>
              <option value="">No store</option>{(snapshot?.stores ?? []).map(store => <option value={store.id}>{store.name}</option>)}
            </select>
          </label>
        </div>
        <button type="submit" disabled={!name.trim() || state.saving}>Add Usual</button>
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
        <input aria-label="Usual name" value={edit.name} maxlength={120} onInput={event => setEdit({ ...edit, name: event.currentTarget.value })} />
        <select aria-label="Usual category" value={edit.category} onChange={event => setEdit({ ...edit, category: event.currentTarget.value })}>{categoryList.map(value => <option value={value}>{value}</option>)}</select>
        <select aria-label="Usual preferred Store" value={edit.storeId} onChange={event => setEdit({ ...edit, storeId: event.currentTarget.value })}>
          <option value="">No store</option>{(snapshot?.stores ?? []).map(store => <option value={store.id}>{store.name}</option>)}
        </select>
        <div class={styles.rowActions}><button type="submit" disabled={!edit.name.trim() || state.saving}>Save</button>
          <button type="button" class={styles.quietButton} onClick={() => setEditingId(null)}>Cancel</button></div>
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
    </div>
    <footer class={styles.footer}>
      <button type="button" class={styles.close} onClick={() => app.closeSheet()}>Done</button>
    </footer>
  </section>;
}
