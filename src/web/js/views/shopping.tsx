import { useEffect, useMemo, useRef, useState } from 'preact/hooks';
import type { Dashboard } from '../calendar-types';
import { PageTimers } from '../core/page-timers';
import { filterShoppingItems, paginateShoppingItems } from '../core/lists';
import { Icon } from '../components/primitives';
import { shoppingStore, type GroceryItem, type ShoppingCatalogItem, type ShoppingSnapshot } from '../shopping-store';
import styles from './shopping.module.css';
import formStyles from './shopping-form.module.css';
import { useKeyboardSafeSurface } from './shopping-keyboard';
import { ShoppingSelect, shoppingCategoryOptions, shoppingStoreOptions } from './shopping-fields';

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


export function ShoppingView({ app, active }: { app: Dashboard; active: boolean }) {
  const [storeFilter, setStoreFilter] = useState('all');
  const [query, setQuery] = useState('');
  const [category, setCategory] = useState('Other');
  const [addStoreId, setAddStoreId] = useState('');
  const [pendingUsualId, setPendingUsualId] = useState<string | null>(null);
  const [pendingUsualStoreId, setPendingUsualStoreId] = useState('');
  const [checkingId, setCheckingId] = useState<string | null>(null);
  const [pageIndex, setPageIndex] = useState(0);
  const [listHeight, setListHeight] = useState(580);
  const [confirmingClear, setConfirmingClear] = useState(false);
  const [flashId, setFlashId] = useState<string | null>(null);
  const timers = useRef(new PageTimers());
  const flashCancel = useRef<(() => void) | null>(null);
  const list = useRef<HTMLElement>(null);
  const composer = useRef<HTMLElement>(null);
  useKeyboardSafeSurface(composer, active);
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
    const panel = list.current;
    if (!active || !panel) return;
    const resize = new ResizeObserver(() => setListHeight(panel.clientHeight));
    resize.observe(panel);
    setListHeight(panel.clientHeight);
    return () => resize.disconnect();
  }, [active]);

  useEffect(() => {
    if (active && pendingUsualId) composer.current?.querySelector<HTMLButtonElement>('#usual-quick-add-store')?.focus();
  }, [active, pendingUsualId]);

  const filteredItems = useMemo(() => filterShoppingItems(items, storeFilter), [items, storeFilter]);
  const pages = useMemo(() => paginateShoppingItems(filteredItems, categories, listHeight, { row: 66, group: 50, controls: 54 }),
    [filteredItems, listHeight]);
  const currentPage = Math.min(pageIndex, pages.length - 1);
  const pageItems = pages[currentPage];
  useEffect(() => {
    if (pageIndex >= pages.length) setPageIndex(pages.length - 1);
    if (flashId) {
      const page = pages.findIndex(rows => rows.some(item => item.id === flashId));
      if (page >= 0) setPageIndex(page);
    }
  }, [pages, flashId]);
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

  async function checkOff(item: GroceryItem) {
    if (shoppingStore.value.saving) return;
    setCheckingId(item.id);
    const result = await shoppingStore.checkOff(item);
    setCheckingId(null);
    if (!result.ok) { report(result, ''); return; }
    app.toast(`${item.name} checked off`, {
      icon: 'check',
      ms: 5000,
      undo: () => { void shoppingStore.undoCheckOff(item).then(undoResult => report(undoResult, `${item.name} restored`)); },
    });
  }

  async function clearList() {
    if (!items.length || shoppingStore.value.saving) return;
    setConfirmingClear(false);
    const result = await shoppingStore.clear();
    report(result, 'List cleared. Items are available in the dropdown.');
  }

  const currentStore = storeFilter === 'all' ? null : stores.find(store => store.id === storeFilter) ?? null;
  const filterTabs = [{ id: 'all', name: 'All' }, ...stores];
  const filterUsesDropdown = stores.length > 5 || stores.reduce((length, store) => length + store.name.length, 0) > 70;
  const filteredUsuals = usuals.filter(usual => storeFilter === 'all' || usual.preferredStoreId === storeFilter || !usual.preferredStoreId);
  const pendingUsual = usuals.find(usual => usual.id === pendingUsualId) ?? null;

  return <div class={styles.shop}>
    <header class={styles.header}>
      <div class={styles.heading}><h1 class="serif">Shopping</h1><span class={styles.summary}>{filteredItems.length} {filteredItems.length === 1 ? 'item' : 'items'}</span></div>
      <div class={styles.headerActions}>
        <button type="button" onClick={() => app.openFloatingView({ kind: 'manage-stores' })}>Manage Stores</button>
        <button type="button" onClick={() => app.openFloatingView({ kind: 'manage-usuals' })}>Manage Usuals</button>
        {confirmingClear ? <div class={styles.clearConfirmation} role="group" aria-label="Confirm clear shopping list">
          <span>Clear {items.length} items? They will stay in the item dropdown.</span>
          <button type="button" onClick={() => setConfirmingClear(false)}>Keep list</button>
          <button type="button" class={styles.confirmClearButton} disabled={state.saving} onClick={() => void clearList()}>Clear all</button>
        </div> : <button type="button" class={styles.clearButton} disabled={!items.length || state.saving}
          onClick={() => setConfirmingClear(true)}>Clear list</button>}
      </div>
    </header>

    {state.error && <p class={styles.error} role="alert">{errorText(state.error)} <button type="button" onClick={() => void shoppingStore.load()}>Try again</button></p>}
    <nav class={styles.storeFilters} aria-label="Filter by store">
      {filterUsesDropdown ? <ShoppingSelect label="Filter by Store" value={storeFilter}
        options={filterTabs.map(store => ({ value: store.id, label: store.name }))}
        onChange={id => { setStoreFilter(id); setPendingUsualId(null); setPageIndex(0); }} />
        : filterTabs.map(store => <button type="button" class={storeFilter === store.id ? styles.storeActive : styles.store}
        aria-pressed={storeFilter === store.id} key={store.id} onClick={() => { setStoreFilter(store.id); setPendingUsualId(null); setPageIndex(0); }}>
        {store.name}<span>{store.id === 'all' ? items.length : items.filter(item => item.storeId === store.id).length}</span>
      </button>)}
      <span class={styles.filterSpacer} />
      {currentStore && <span class={styles.filterContext}>Showing {currentStore.name}</span>}
    </nav>

    <div class={styles.content}>
      <section class={styles.listPanel} ref={list} aria-label="Active Shopping items">
        {state.loading && !snapshot ? <p class={styles.empty}>Loading list…</p> : null}
        {snapshot && filteredItems.length === 0 && <p class={styles.empty}>Your shopping list is clear.<br /><span>Use Add an item or choose a Usual.</span></p>}
        {[...new Set(pageItems.map(item => item.category))].map(group => {
          const rows = pageItems.filter(item => item.category === group);
          if (!rows.length) return null;
          return <section class={styles.category} key={group}>
            <h2><span>{group}</span><span>{rows.length}</span></h2>
            <ul>{rows.map(item => <li class={`${styles.row}${checkingId === item.id ? ` ${styles.rowChecking}` : ''}${flashId === item.id ? ` ${styles.rowFlash}` : ''}`}
              data-item-id={item.id} key={item.id}>
              <button type="button" class={styles.checkButton} data-check={item.id} aria-label={`Check off ${item.name}`}
                disabled={state.saving} onClick={() => void checkOff(item)}>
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
        {pages.length > 1 && <nav class={styles.pages} aria-label="Shopping list pages">
          <button class={formStyles.button} type="button" disabled={currentPage === 0} onClick={() => setPageIndex(currentPage - 1)}>Previous</button>
          <span aria-live="polite">{currentPage + 1} of {pages.length}</span>
          <button class={formStyles.button} type="button" disabled={currentPage + 1 === pages.length} onClick={() => setPageIndex(currentPage + 1)}>Next</button>
        </nav>}
      </section>

      <aside class={styles.side} ref={composer} aria-label="Add shopping items">
        <form class={styles.addPanel} onSubmit={addNew}>
          <h2>Add an item</h2>
          <label class={formStyles.field} for="shopping-entry">Item name
            <input class={formStyles.control} id="shopping-entry" value={query} autocomplete="off" enterkeyhint="done" placeholder="Type an item…" onInput={event => { setQuery(event.currentTarget.value); }} />
          </label>
          <div class={styles.fieldRow}>
            <ShoppingSelect label="Category" value={category} options={shoppingCategoryOptions([...new Set([...categories, ...catalog.map(item => item.category)])])} onChange={setCategory} />
            <ShoppingSelect label="Store" value={addStoreId} options={shoppingStoreOptions(stores)} onChange={setAddStoreId} />
          </div>
          <button class={`${formStyles.button} ${formStyles.primary}`} type="submit" disabled={!query.trim() || state.saving}>Add to list</button>
          {suggestions.length > 0 && <ShoppingSelect label="Saved matches" placeholder="Choose a saved item" value=""
            options={suggestions.map(item => ({ value: item.id, label: item.name }))}
            onChange={id => { const item = suggestions.find(candidate => candidate.id === id); if (item && !state.saving) void addRecyclable(item); }} />}
        </form>

        <section class={styles.usualsPanel} aria-labelledby="usuals-title">
          <header><h2 id="usuals-title">Usuals</h2><span>{filteredUsuals.length}</span></header>
          {pendingUsual && <div class={styles.usualStorePrompt} role="group" aria-label={`Choose a Store for ${pendingUsual.name}`}>
            <ShoppingSelect id="usual-quick-add-store" label={`Choose a Store for ${pendingUsual.name}`} value={pendingUsualStoreId}
              options={shoppingStoreOptions(stores, 'Select a Store')} onChange={setPendingUsualStoreId} />
            {!stores.length && <p class={styles.noUsuals}>Add a Store in Manage Stores first.</p>}
            <div>
              <button class={formStyles.button} type="button" onClick={() => { setPendingUsualId(null); setPendingUsualStoreId(''); }}>Cancel</button>
              <button class={`${formStyles.button} ${formStyles.primary}`} type="button" disabled={!pendingUsualStoreId || state.saving}
                onClick={() => void addUsual(pendingUsual.id, pendingUsualStoreId)}>Add to Store</button>
            </div>
          </div>}
          {filteredUsuals.length ? <div class={styles.usuals} role="group" aria-label="Usual items">{filteredUsuals.map(usual => {
            const activeItem = items.find(item => item.name.toLocaleLowerCase() === usual.name.toLocaleLowerCase());
            return <button type="button" class={styles.usual} key={usual.id} onClick={() => void addUsual(usual.id)}>
              <b>{usual.name}</b><small>{activeItem ? `On list · quantity ${activeItem.quantity}` : usual.category}</small>
            </button>;
          })}</div> : <p class={styles.noUsuals}>Add repeat items in Manage Usuals.</p>}
        </section>
      </aside>
    </div>
  </div>;
}
