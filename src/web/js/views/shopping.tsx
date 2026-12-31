import { useEffect, useMemo, useRef, useState } from 'preact/hooks';
import type { Dashboard } from '../calendar-types';
import { PageTimers } from '../core/page-timers';
import { filterShoppingItems } from '../core/lists';
import { Icon } from '../components/primitives';
import { shoppingStore, type GroceryItem, type ShoppingCatalogItem, type ShoppingSnapshot } from '../shopping-store';
import styles from './shopping.module.css';

const categories = ['Produce', 'Bakery', 'Meat & Fish', 'Dairy & Eggs', 'Pantry', 'Frozen', 'Snacks', 'Household', 'Other'];

function errorText(error: { kind: string; status?: number } | null): string {
  if (!error) return '';
  if (error.kind === 'missing-session') return 'Waiting for the frame connection.';
  if (error.kind === 'wrong-origin') return 'Open HomeHQ from the frame to edit this list.';
  if (error.kind === 'http' && error.status === 400) return 'Check the item details and try again.';
  if (error.kind === 'http' && error.status === 404) return 'That item or Store is no longer available. Refresh the list.';
  if (error.kind === 'http' && error.status === 409) return 'That name is already in use.';
  return 'Shopping could not be updated. Try again.';
}

function itemCategory(name: string, catalog: readonly ShoppingCatalogItem[]): string {
  const normalized = name.trim().toLocaleLowerCase();
  const match = catalog.find(item => item.name.toLocaleLowerCase() === normalized)
    ?? catalog.find(item => item.name.toLocaleLowerCase().includes(normalized) || normalized.includes(item.name.toLocaleLowerCase()));
  return match?.category ?? 'Other';
}

export function ShoppingView({ app, active }: { app: Dashboard; active: boolean }) {
  const [storeFilter, setStoreFilter] = useState('all');
  const [query, setQuery] = useState('');
  const [category, setCategory] = useState('Other');
  const [addStoreId, setAddStoreId] = useState('');
  const [pendingUsualId, setPendingUsualId] = useState<string | null>(null);
  const [pendingUsualStoreId, setPendingUsualStoreId] = useState('');
  const [pendingIds, setPendingIds] = useState<ReadonlySet<string>>(new Set());
  const [confirmingClear, setConfirmingClear] = useState(false);
  const [flashId, setFlashId] = useState<string | null>(null);
  const timers = useRef(new PageTimers());
  const pendingCancels = useRef(new Map<string, () => void>());
  const flashCancel = useRef<(() => void) | null>(null);
  const list = useRef<HTMLDivElement>(null);
  const state = shoppingStore.value;
  const snapshot = state.snapshot;
  const stores = snapshot?.stores ?? [];
  const items = snapshot?.items ?? [];
  const catalog = snapshot?.recyclable ?? [];
  const usuals = snapshot?.usuals ?? [];

  useEffect(() => {
    if (active) {
      timers.current.resume();
      if (!shoppingStore.value.snapshot) void shoppingStore.load();
    } else {
      timers.current.pause();
    }
  }, [active]);

  useEffect(() => {
    if (storeFilter !== 'all' && !stores.some(store => store.id === storeFilter)) setStoreFilter('all');
    if (addStoreId && !stores.some(store => store.id === addStoreId)) setAddStoreId('');
  }, [stores, storeFilter, addStoreId]);

  useEffect(() => {
    if (flashId) list.current?.querySelector<HTMLElement>(`[data-item-id="${CSS.escape(flashId)}"]`)?.scrollIntoView({ block: 'nearest' });
  }, [flashId, items]);

  const filteredItems = useMemo(() => filterShoppingItems(items, storeFilter), [items, storeFilter]);
  const suggestions = useMemo(() => {
    const search = query.trim().toLocaleLowerCase();
    if (!search) return [];
    return catalog.filter(item => item.name.toLocaleLowerCase().includes(search)).slice(0, 6);
  }, [catalog, query]);
  const storeName = (id: string | null) => stores.find(store => store.id === id)?.name ?? 'No store';

  function flash(itemId: string) {
    flashCancel.current?.();
    setFlashId(itemId);
    flashCancel.current = timers.current.schedule(() => {
      setFlashId(current => current === itemId ? null : current);
      flashCancel.current = null;
    }, 900);
  }

  function report(result: { ok: boolean; error?: { kind: string; status?: number } }, success: string) {
    if (!result.ok) app.toast(errorText(result.error ?? null), { tone: 'error' });
    else app.toast(success, { icon: 'check', ms: 2200 });
  }

  async function addNew(event: Event) {
    event.preventDefault();
    const name = query.trim();
    if (!name) return;
    const result = await shoppingStore.add(name, category, addStoreId || null);
    if (!result.ok) { report(result, ''); return; }
    setQuery('');
    flash(result.value.items.find(item => item.name.toLocaleLowerCase() === name.toLocaleLowerCase())?.id ?? '');
    report(result, `${name} added`);
  }

  async function addRecyclable(item: ShoppingCatalogItem) {
    const result = await shoppingStore.addCatalogItem(item, addStoreId || null);
    if (result.ok) {
      setQuery('');
      flash(item.id);
    }
    report(result, `${item.name} added`);
  }

  function storeForUsual(usual: ShoppingSnapshot['usuals'][number]): string | null {
    if (storeFilter !== 'all' && stores.some(store => store.id === storeFilter)) return storeFilter;
    if (usual.preferredStoreId && stores.some(store => store.id === usual.preferredStoreId)) return usual.preferredStoreId;
    return stores.some(store => store.id === addStoreId) ? addStoreId : null;
  }

  async function addUsual(id: string, selectedStoreId?: string) {
    const usual = usuals.find(item => item.id === id);
    if (!usual) return;
    const activeItem = items.find(item => item.name.toLocaleLowerCase() === usual.name.toLocaleLowerCase());
    if (activeItem) {
      setPendingUsualId(null);
      setPendingUsualStoreId('');
      const result = await shoppingStore.add(usual.name, usual.category, activeItem.storeId);
      if (result.ok) flash(activeItem.id);
      report(result, `${usual.name} added`);
      return;
    }
    const storeId = selectedStoreId ?? storeForUsual(usual);
    if (!storeId) {
      setPendingUsualId(id);
      setPendingUsualStoreId('');
      return;
    }
    setPendingUsualId(null);
    setPendingUsualStoreId('');
    const result = await shoppingStore.add(usual.name, usual.category, storeId);
    if (result.ok) flash(result.value.items.find(item => item.name === usual.name)?.id ?? '');
    report(result, `${usual.name} added`);
  }

  async function setQuantity(item: GroceryItem, quantity: number) {
    if (quantity < 1 || quantity > 999) return;
    const result = await shoppingStore.setQuantity(item, quantity);
    report(result, `${item.name} quantity updated`);
  }

  function clearPendingChecks() {
    for (const cancel of pendingCancels.current.values()) cancel();
    pendingCancels.current.clear();
    setPendingIds(new Set());
  }

  function scheduleCheckOff(itemId: string, itemName: string, delay = 1200) {
    const cancel = timers.current.schedule(() => {
      if (shoppingStore.value.saving) {
        pendingCancels.current.set(itemId, scheduleCheckOff(itemId, itemName, 50));
        return;
      }
      pendingCancels.current.delete(itemId);
      setPendingIds(current => {
        const next = new Set(current);
        next.delete(itemId);
        return next;
      });
      const latestItem = shoppingStore.value.snapshot?.items.find(item => item.id === itemId);
      if (!latestItem) return;
      void shoppingStore.checkOff(latestItem).then(result => {
        if (!result.ok) { report(result, ''); return; }
        app.toast(`${itemName} checked off`, {
          icon: 'check',
          ms: 5000,
          undo: () => {
            void shoppingStore.undoCheckOff(latestItem).then(undoResult => report(undoResult, `${itemName} restored`));
          },
        });
      });
    }, delay);
    return cancel;
  }

  function cancelPending(id: string) {
    pendingCancels.current.get(id)?.();
    pendingCancels.current.delete(id);
    setPendingIds(current => {
      const next = new Set(current);
      next.delete(id);
      return next;
    });
  }

  function checkOff(item: GroceryItem) {
    if (pendingCancels.current.has(item.id)) {
      cancelPending(item.id);
      app.toast(`${item.name} kept on the list`, { ms: 1800 });
      return;
    }
    const cancel = scheduleCheckOff(item.id, item.name);
    pendingCancels.current.set(item.id, cancel);
    setPendingIds(current => new Set([...current, item.id]));
  }

  async function clearList() {
    if (!items.length) return;
    clearPendingChecks();
    setConfirmingClear(false);
    const result = await shoppingStore.clear();
    report(result, 'List cleared. Items are available in the dropdown.');
  }

  const currentStore = storeFilter === 'all' ? null : stores.find(store => store.id === storeFilter) ?? null;
  const filterTabs = [{ id: 'all', name: 'All' }, ...stores];
  const filteredUsuals = usuals.filter(usual => storeFilter === 'all' || usual.preferredStoreId === storeFilter || !usual.preferredStoreId);
  const pendingUsual = usuals.find(usual => usual.id === pendingUsualId) ?? null;

  return <div class={styles.shop}>
    <header class={styles.header}>
      <div class={styles.heading}><div class="label">Shared household list</div><h1 class="serif">Shopping</h1></div>
      <div class={styles.summary}><b>{filteredItems.length}</b> items</div>
      <div class={styles.headerActions}>
        <button type="button" onClick={() => app.openFloatingView({ kind: 'manage-stores' })}>Manage Stores</button>
        <button type="button" onClick={() => app.openFloatingView({ kind: 'manage-usuals' })}>Manage Usuals</button>
        {confirmingClear ? <div class={styles.clearConfirmation} role="group" aria-label="Confirm clear shopping list">
          <span>Clear {items.length} items? They will stay in the item dropdown.</span>
          <button type="button" onClick={() => setConfirmingClear(false)}>Keep list</button>
          <button type="button" class={styles.confirmClearButton} onClick={() => void clearList()}>Clear all</button>
        </div> : <button type="button" class={styles.clearButton} disabled={!items.length}
          onClick={() => setConfirmingClear(true)}>Clear list</button>}
      </div>
    </header>

    {state.error && <p class={styles.error} role="alert">{errorText(state.error)} <button type="button" onClick={() => void shoppingStore.load()}>Try again</button></p>}
    <nav class={styles.storeFilters} aria-label="Filter by store">
      {filterTabs.map(store => <button type="button" class={storeFilter === store.id ? styles.storeActive : styles.store}
        aria-pressed={storeFilter === store.id} key={store.id} onClick={() => { setStoreFilter(store.id); setPendingUsualId(null); }}>
        {store.name}<span>{store.id === 'all' ? items.length : items.filter(item => item.storeId === store.id).length}</span>
      </button>)}
      <span class={styles.filterSpacer} />
      {currentStore && <span class={styles.filterContext}>Showing {currentStore.name}</span>}
    </nav>

    <div class={styles.content}>
      <section class={styles.listPanel} ref={list} aria-label="Active Shopping items">
        {state.loading && !snapshot ? <p class={styles.empty}>Loading list…</p> : null}
        {snapshot && filteredItems.length === 0 && <p class={styles.empty}>Your shopping list is clear.<br /><span>Choose an item from your list or add one below.</span></p>}
        {categories.map(group => {
          const rows = filteredItems.filter(item => item.category === group);
          if (!rows.length) return null;
          return <section class={styles.category} key={group}>
            <h2><span>{group}</span><span>{rows.length}</span></h2>
            <ul>{rows.map(item => <li class={`${styles.row}${pendingIds.has(item.id) ? ` ${styles.rowChecking}` : ''}${flashId === item.id ? ` ${styles.rowFlash}` : ''}`}
              data-item-id={item.id} key={item.id}>
              <button type="button" class={styles.checkButton} data-check={item.id} aria-label={pendingIds.has(item.id) ? `Cancel check-off for ${item.name}` : `Check off ${item.name}`}
                aria-pressed={pendingIds.has(item.id)} onClick={() => checkOff(item)}>
                <span class={styles.checkBox}><Icon name="check" size={20} /></span>
                <span class={styles.itemCopy}><b>{item.name}</b>{storeFilter === 'all' && <small>{storeName(item.storeId)}</small>}</span>
              </button>
              <div class={styles.quantity} aria-label={`${item.name} quantity`}>
                <button type="button" aria-label={`Decrease ${item.name} quantity`} disabled={item.quantity <= 1 || state.saving} onClick={() => void setQuantity(item, item.quantity - 1)}><Icon name="minus" size={19} /></button>
                <span class="num">{item.quantity}</span>
                <button type="button" aria-label={`Increase ${item.name} quantity`} disabled={item.quantity >= 999 || state.saving} onClick={() => void setQuantity(item, item.quantity + 1)}><Icon name="plus" size={19} /></button>
              </div>
            </li>)}</ul>
          </section>;
        })}
      </section>

      <aside class={styles.side}>
        <form class={styles.addPanel} onSubmit={addNew}>
          <label for="shopping-entry">Add an item</label>
          <input id="shopping-entry" value={query} autocomplete="off" placeholder="Type an item…" onInput={event => { setQuery(event.currentTarget.value); }} />
          <div class={styles.fieldRow}>
            <label>Category<select aria-label="Category" value={category} onChange={event => setCategory(event.currentTarget.value)}>
              {[...new Set([...categories, ...catalog.map(item => item.category)])].map(value => <option value={value}>{value}</option>)}
            </select></label>
            <label>Store<select aria-label="Store" value={addStoreId} onChange={event => setAddStoreId(event.currentTarget.value)}>
              <option value="">No store</option>{stores.map(store => <option value={store.id}>{store.name}</option>)}
            </select></label>
          </div>
          <button class={styles.addButton} type="submit" disabled={!query.trim() || state.saving}>Add to list</button>
          {query.trim() && <div class={styles.recyclable} aria-label="Recyclable items">
            <p class="label">Reusable items</p>
            {suggestions.length ? suggestions.map(item => <button type="button" key={item.id} onClick={() => void addRecyclable(item)}>
              <span><b>{item.name}</b><small>{item.category}</small></span><Icon name="plus" size={20} />
            </button>) : <span class={styles.noSuggestion}>No matching saved item</span>}
          </div>}
        </form>

        <section class={styles.usualsPanel} aria-labelledby="usuals-title">
          <header><div><p class="label">Quick add</p><h2 id="usuals-title">Usuals</h2></div><span>{filteredUsuals.length}</span></header>
          {filteredUsuals.length ? <div class={styles.usuals}>{filteredUsuals.map(usual => {
            const activeItem = items.find(item => item.name.toLocaleLowerCase() === usual.name.toLocaleLowerCase());
            return <button type="button" class={styles.usual} key={usual.id} onClick={() => void addUsual(usual.id)}>
              <b>{usual.name}</b><small>{activeItem ? `On list · quantity ${activeItem.quantity}` : usual.category}</small>
            </button>;
          })}</div> : <p class={styles.noUsuals}>Add repeat items in Manage Usuals.</p>}
          {pendingUsual && <div class={styles.usualStorePrompt} role="group" aria-label={`Choose a Store for ${pendingUsual.name}`}>
              <label for="usual-quick-add-store">Choose a Store for {pendingUsual.name}</label>
              <select id="usual-quick-add-store" value={pendingUsualStoreId}
                onChange={event => setPendingUsualStoreId(event.currentTarget.value)}>
                <option value="">Select a Store</option>{stores.map(store => <option value={store.id}>{store.name}</option>)}
              </select>
              <div>
                <button type="button" onClick={() => { setPendingUsualId(null); setPendingUsualStoreId(''); }}>Cancel</button>
                <button type="button" disabled={!pendingUsualStoreId || state.saving}
                  onClick={() => void addUsual(pendingUsual.id, pendingUsualStoreId)}>Add to Store</button>
              </div>
          </div>}
        </section>
      </aside>
    </div>
  </div>;
}

export function shoppingCategoryOptions(snapshot: ShoppingSnapshot | null): readonly string[] {
  return [...new Set([...categories, ...(snapshot?.recyclable.map(item => item.category) ?? [])])];
}
