import { signal } from '@preact/signals';
import { developmentListData } from './data';

export interface GroceryItem { id: string; name: string; category: string; quantity: number; storeId: string | null; done: boolean; note: string }
export interface GroceryStore { id: string; name: string }
export interface ShoppingState {
  items: GroceryItem[];
  stores: GroceryStore[];
  categoryOrder: Record<string, string[]>;
  catalog: Array<{ name: string; category: string }>;
  usuals: string[];
  nextId: number;
}

function initialState(): ShoppingState {
  const fixture = developmentListData;
  if (!fixture) return { items: [], stores: [], categoryOrder: { all: [] }, catalog: [], usuals: [], nextId: 1 };
  return {
    items: fixture.groceries.map(item => ({ id: item.id, name: item.name, category: item.cat, quantity: item.qty, storeId: item.store, done: item.done, note: item.note })),
    stores: fixture.stores.map(store => ({ ...store })),
    categoryOrder: Object.fromEntries(Object.entries(fixture.catOrder).map(([id, categories]) => [id, [...categories]])),
    catalog: fixture.catalog.map(([name, category]) => ({ name, category })),
    usuals: [...fixture.usuals],
    nextId: fixture.groceries.length + 1,
  };
}

const state = signal<ShoppingState>(initialState());

function updateItems(items: GroceryItem[]) { state.value = { ...state.value, items }; }

export const shoppingStore = {
  get value() { return state.value; },
  find(name: string, done: boolean) { return state.value.items.find(item => item.done === done && item.name.toLowerCase() === name.toLowerCase()); },
  add(name: string, storeId: string | null) {
    const existing = this.find(name, false);
    if (existing) {
      const quantity = existing.quantity + 1;
      updateItems(state.value.items.map(item => item.id === existing.id ? { ...item, quantity } : item));
      return { item: { ...existing, quantity }, message: `Already on the list · now ×${quantity} ${existing.name}` };
    }
    const revived = this.find(name, true);
    if (revived) {
      updateItems(state.value.items.map(item => item.id === revived.id ? { ...item, done: false, quantity: 1 } : item));
      return { item: { ...revived, done: false, quantity: 1 }, message: `Added back ${revived.name}` };
    }
    const category = this.categorize(name);
    const catalogItem = state.value.catalog.find(item => item.name.toLowerCase() === name.toLowerCase());
    const item: GroceryItem = {
      id: `g${state.value.nextId}`, name: catalogItem?.name ?? name.charAt(0).toUpperCase() + name.slice(1),
      category, quantity: 1, storeId, done: false, note: '',
    };
    state.value = { ...state.value, items: [...state.value.items, item], nextId: state.value.nextId + 1 };
    return { item, message: `Added ${item.name} to ${item.category}` };
  },
  categorize(name: string) {
    const query = name.toLowerCase();
    const exact = state.value.catalog.find(item => item.name.toLowerCase() === query);
    const partial = state.value.catalog.find(item => item.name.toLowerCase().includes(query) || query.includes(item.name.toLowerCase()));
    const word = state.value.catalog.find(item => query.split(/\s+/).some(part => part.length > 3 && item.name.toLowerCase().includes(part)));
    return (exact ?? partial ?? word)?.category ?? 'Other';
  },
  setQuantity(id: string, delta: number) {
    updateItems(state.value.items.map(item => item.id === id ? { ...item, quantity: Math.max(1, item.quantity + delta) } : item));
  },
  markDone(id: string, done: boolean) {
    updateItems(state.value.items.map(item => item.id === id ? { ...item, done } : item));
  },
  revive(id: string) { this.markDone(id, false); },
  remove(ids: Set<string>) {
    const removed = state.value.items.filter(item => ids.has(item.id));
    updateItems(state.value.items.filter(item => !ids.has(item.id)));
    return removed;
  },
  restore(items: GroceryItem[]) {
    const present = new Set(state.value.items.map(item => item.id));
    updateItems([...state.value.items, ...items.filter(item => !present.has(item.id))]);
  },
};
