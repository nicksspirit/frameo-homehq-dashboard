import { useEffect, useRef, useState } from 'preact/hooks';
import type { Dashboard } from '../calendar-types';
import { PageTimers } from '../core/page-timers';
import { Icon } from '../components/primitives';
import { shoppingStore, type GroceryItem } from '../shopping-store';
import styles from './shopping.module.css';

export function ShoppingView({ app, active }: { app: Dashboard; active: boolean }) {
  const [storeId, setStoreId] = useState('all');
  const [query, setQuery] = useState('');
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [pending, setPending] = useState<Set<string>>(() => new Set());
  const pendingIds = useRef(new Set<string>());
  const timers = useRef(new PageTimers());
  const pendingTimers = useRef(new Map<string, () => void>());
  const state = shoppingStore.value;
  const open = state.items.filter(item => !item.done && (storeId === 'all' || item.storeId === storeId));
  const done = state.items.filter(item => item.done && (storeId === 'all' || item.storeId === storeId));
  const allOpen = state.items.filter(item => !item.done);
  const storeName = (id: string | null) => state.stores.find(store => store.id === id)?.name ?? 'No store';
  const queryText = query.trim().toLowerCase();
  const suggestions = queryText
    ? state.catalog.filter(item => item.name.toLowerCase().startsWith(queryText))
      .concat(state.catalog.filter(item => !item.name.toLowerCase().startsWith(queryText) && item.name.toLowerCase().includes(queryText))).slice(0, 5)
    : [];
  const exactSuggestion = suggestions.some(item => item.name.toLowerCase() === queryText);
  const categoryOrder = [...(state.categoryOrder[storeId] ?? state.categoryOrder.all ?? []), 'Other'];

  useEffect(() => {
    if (active) timers.current.resume(); else timers.current.pause();
  }, [active]);

  function add(name: string) {
    const cleanName = name.trim();
    if (!cleanName) return;
    const defaultStore = state.stores[0]?.id ?? null;
    const result = shoppingStore.add(cleanName, storeId === 'all' ? defaultStore : storeId);
    setQuery('');
    flash(result.item.id);
    app.toast(result.message, { icon: 'cart', ms: 3000 });
  }

  function flash(itemId: string) {
    const cancel = timers.current.schedule(() => {
      document.querySelector(`[data-item-id="${CSS.escape(itemId)}"]`)?.classList.remove(styles.itemFlash);
    }, 1200);
    requestAnimationFrame(() => document.querySelector(`[data-item-id="${CSS.escape(itemId)}"]`)?.classList.add(styles.itemFlash));
    return cancel;
  }

  function check(item: GroceryItem) {
    if (pendingIds.current.has(item.id)) {
      pendingTimers.current.get(item.id)?.();
      pendingTimers.current.delete(item.id);
      pendingIds.current.delete(item.id);
      setPending(new Set(pendingIds.current));
      return;
    }
    pendingIds.current.add(item.id);
    setPending(new Set(pendingIds.current));
    const cancel = timers.current.schedule(() => {
      pendingTimers.current.delete(item.id);
      pendingIds.current.delete(item.id);
      setPending(new Set(pendingIds.current));
      shoppingStore.markDone(item.id, true);
    }, 1200);
    pendingTimers.current.set(item.id, cancel);
    app.toast(`${item.name} checked off`, {
      icon: 'check',
      undo: () => {
        pendingTimers.current.get(item.id)?.();
        pendingTimers.current.delete(item.id);
        pendingIds.current.delete(item.id);
        setPending(new Set(pendingIds.current));
        shoppingStore.markDone(item.id, false);
      },
    });
  }

  function clearChecked() {
    const removed = shoppingStore.remove(new Set(done.map(item => item.id)));
    setDrawerOpen(false);
    app.toast(`Cleared ${removed.length} items`, { icon: 'check', undo: () => shoppingStore.restore(removed) });
  }

  function suggestionsFor(name: string) {
    const existing = shoppingStore.find(name, false);
    const category = state.catalog.find(item => item.name.toLowerCase() === name.toLowerCase())?.category ?? shoppingStore.categorize(name);
    return <button class={styles.suggestion} type="button" key={name} onClick={() => add(name)}>
      <b>{name}</b><span class="label">{existing ? `On list · ×${existing.quantity}` : category}</span><Icon name="plus" size={26} />
    </button>;
  }

  return <div class={styles.shop}>
    <header class={styles.header}>
      <div><div class="label">Shared list</div><h1 class="serif">Groceries</h1></div>
      <div class={styles.count}><span class={styles.countNumber}>{open.length}</span> to get</div>
      <div class={styles.stores} role="group" aria-label="Filter by store">
        {[{ id: 'all', name: 'All' }, ...state.stores].map(store => {
          const count = store.id === 'all' ? allOpen.length : allOpen.filter(item => item.storeId === store.id).length;
          return <button type="button" class={storeId === store.id ? styles.storeActive : styles.store} aria-pressed={storeId === store.id}
            onClick={() => setStoreId(store.id)}>{store.name} <span class={styles.countNumberSmall}>{count}</span></button>;
        })}
      </div>
    </header>
    <div class={styles.list}>
      {open.length ? categoryOrder.map(category => {
        const items = open.filter(item => item.category === category);
        if (!items.length) return null;
        return <section class={styles.category} key={category}>
          <div class={styles.categoryHeading}><span class="label">{category}</span><span class="label">{items.length}</span></div>
          {items.map(item => <div class={`${styles.row}${pending.has(item.id) ? ` ${styles.rowChecking}` : ''}`} data-item-id={item.id} key={item.id}>
            <button type="button" class={styles.checkButton} data-check={item.id} aria-label={`Check off ${item.name}`} aria-pressed={pending.has(item.id)} onClick={() => check(item)}>
              <span class={styles.checkBox}><Icon name="check" size={22} /></span>
              <span class={styles.itemName}><b>{item.name}</b>{item.note && <small>{item.note}</small>}</span>
              {storeId === 'all' && item.storeId === 'costco' && <span class={styles.storeTag}>{storeName(item.storeId)}</span>}
            </button>
            <div class={styles.quantity} aria-label={`${item.name} quantity`}>
              <button type="button" aria-label={`Decrease ${item.name} quantity`} onClick={() => shoppingStore.setQuantity(item.id, -1)}><Icon name="minus" size={22} /></button>
              <span class="num" aria-live="polite">{item.quantity}</span>
              <button type="button" aria-label={`Increase ${item.name} quantity`} onClick={() => shoppingStore.setQuantity(item.id, 1)}><Icon name="plus" size={22} /></button>
            </div>
          </div>)}
        </section>;
      }) : <div class={styles.empty}>All stocked up.<br /><i>Nothing left to buy.</i></div>}
      {!!done.length && <section class={`${styles.drawer}${drawerOpen ? ` ${styles.drawerOpen}` : ''}`}>
        <button class={styles.drawerHeading} type="button" aria-expanded={drawerOpen} onClick={() => setDrawerOpen(value => !value)}>
          <span><Icon name="check" size={22} /> Got it <b class="num" data-testid="shopping-checked-count">({done.length})</b></span><span class="label">{drawerOpen ? 'Hide' : 'Show'}</span>
        </button>
        {drawerOpen && <div class={styles.drawerItems}>
          {done.map(item => <button class={styles.revive} type="button" key={item.id} onClick={() => { shoppingStore.revive(item.id); app.toast(`Added back ${item.name}`, { icon: 'cart', ms: 2500 }); }}>
            {item.name}<span class="label">Add back</span>
          </button>)}
          <button class={styles.clear} type="button" onClick={clearChecked}>Clear {done.length} checked items</button>
        </div>}
      </section>}
    </div>
    <aside class={styles.side}>
      <div class={styles.addBox}><label class={styles.inputWrap}><Icon name="plus" size={30} /><span class={styles.visuallyHidden}>Add an item</span>
        <input class={styles.input} value={query} placeholder="Add an item…" autocomplete="off" enterkeyhint="done"
          onInput={event => setQuery(event.currentTarget.value)} onKeyDown={event => { if (event.key === 'Enter') add(query); }} />
      </label></div>
      <div class={styles.suggestions}>
        {queryText ? <><div class="label">Suggestions</div><div class={styles.suggestionList}>
          {suggestions.map(item => suggestionsFor(item.name))}
          {!exactSuggestion && suggestionsFor(query.trim())}
        </div></> : <><div class="label">Usuals · tap to add</div><div class={styles.usuals}>
          {state.usuals.map(name => {
            const existing = shoppingStore.find(name, false);
            return <button class={`${styles.usual}${existing ? ` ${styles.usualActive}` : ''}`} type="button" key={name} onClick={() => add(name)}>
              <b>{name}</b><span>{existing ? <>✓ On list{existing.quantity > 1 ? ` ×${existing.quantity}` : ''}</> : shoppingStore.categorize(name)}</span>
            </button>;
          })}
        </div></>}
      </div>
    </aside>
  </div>;
}
