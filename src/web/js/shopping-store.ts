import { signal } from '@preact/signals';
import { err, ok, type Result } from './result';
import { frameApi } from './frame-api';
import type { ListStoreError } from './tasks-store';
import { planQuantityChange, validateShoppingEntry } from './core/lists';
import { queryPath } from './core/query-path';

export interface GroceryItem {
  readonly id: string;
  readonly name: string;
  readonly category: string;
  readonly quantity: number;
  readonly storeId: string | null;
}

export interface GroceryStore { readonly id: string; readonly name: string }
export interface ShoppingCatalogItem { readonly id: string; readonly name: string; readonly category: string }
export interface ShoppingUsual {
  readonly id: string;
  readonly name: string;
  readonly category: string;
  readonly preferredStoreId: string | null;
}
export interface ShoppingSnapshot {
  readonly items: readonly GroceryItem[];
  readonly recyclable: readonly ShoppingCatalogItem[];
  readonly stores: readonly GroceryStore[];
  readonly usuals: readonly ShoppingUsual[];
}
export interface ShoppingState {
  readonly snapshot: ShoppingSnapshot | null;
  readonly loading: boolean;
  readonly saving: boolean;
  readonly error: ListStoreError | null;
}

const empty: ShoppingState = { snapshot: null, loading: false, saving: false, error: null };
const state = signal<ShoppingState>(empty);
let requestRevision = 0;
let readRequest: AbortController | null = null;
let pendingMutations = 0;
let refreshAfterMutations = false;

function validItem(value: unknown): value is GroceryItem {
  if (!value || typeof value !== 'object') return false;
  const item = value as Partial<GroceryItem>;
  return typeof item.id === 'string' && typeof item.name === 'string' && typeof item.category === 'string'
    && Number.isInteger(item.quantity) && item.quantity! >= 1 && item.quantity! <= 999
    && (typeof item.storeId === 'string' || item.storeId === null);
}

function validSnapshot(value: unknown): value is ShoppingSnapshot {
  if (!value || typeof value !== 'object') return false;
  const snapshot = value as Partial<ShoppingSnapshot>;
  return Array.isArray(snapshot.items) && snapshot.items.every(validItem)
    && Array.isArray(snapshot.recyclable) && snapshot.recyclable.every(item => item && typeof item.id === 'string' && typeof item.name === 'string' && typeof item.category === 'string')
    && Array.isArray(snapshot.stores) && snapshot.stores.every(store => store && typeof store.id === 'string' && typeof store.name === 'string')
    && Array.isArray(snapshot.usuals) && snapshot.usuals.every(usual => usual && typeof usual.id === 'string'
      && typeof usual.name === 'string' && typeof usual.category === 'string'
      && (typeof usual.preferredStoreId === 'string' || usual.preferredStoreId === null));
}

async function readSnapshot(path: string, method: 'GET' | 'POST' = 'GET', signal?: AbortSignal): Promise<Result<ShoppingSnapshot, ListStoreError>> {
  const response = await frameApi<unknown>(path, { method, signal });
  if (!response.ok) return err(response.error);
  if (!validSnapshot(response.value)) return err({ kind: 'invalid-response' });
  return ok(response.value);
}

export const shoppingStore = {
  get value() {
    const current = state.value;
    return { ...current, items: current.snapshot?.items ?? [], stores: current.snapshot?.stores ?? [] };
  },

  async load(): Promise<Result<ShoppingSnapshot, ListStoreError>> {
    const revision = ++requestRevision;
    readRequest?.abort();
    const controller = new AbortController();
    readRequest = controller;
    state.value = { ...state.value, loading: true, error: null };
    const result = await readSnapshot('/api/shopping', 'GET', controller.signal);
    if (revision !== requestRevision) return result;
    readRequest = null;
    state.value = result.ok
      ? { snapshot: result.value, loading: false, saving: pendingMutations > 0, error: null }
      : { ...state.value, loading: false, saving: pendingMutations > 0, error: result.error };
    return result;
  },

  async add(name: string, category: string, storeId: string | null, quantity = 1) {
    const validated = validateShoppingEntry(name, category, quantity, storeId, state.value.snapshot?.stores ?? []);
    if (!validated.ok) return err({ kind: validated.error });
    return this.mutate(queryPath('/api/shopping/items', {
      name: validated.value.name,
      category: validated.value.category,
      quantity: String(validated.value.quantity),
      storeId: validated.value.storeId,
    }));
  },

  async addCatalogItem(item: ShoppingCatalogItem, storeId: string | null, quantity = 1) {
    return this.mutate(queryPath('/api/shopping/items/catalog', { id: item.id, storeId, quantity: String(quantity) }));
  },

  async setQuantity(item: GroceryItem, quantity: number) {
    const planned = planQuantityChange(item, quantity);
    if (!planned.ok) return err({ kind: planned.error });
    return this.mutate(queryPath('/api/shopping/items/quantity', { id: planned.value.id, quantity: String(planned.value.quantity) }));
  },

  async checkOff(item: GroceryItem) {
    return this.mutate(queryPath('/api/shopping/items/check', { id: item.id }));
  },

  async clear() { return this.mutate('/api/shopping/clear'); },
  async addStore(name: string) { return this.mutate(queryPath('/api/shopping/stores', { name })); },
  async renameStore(store: GroceryStore, name: string) {
    return this.mutate(queryPath('/api/shopping/stores/rename', { id: store.id, name }));
  },
  async removeStore(store: GroceryStore) {
    return this.mutate(queryPath('/api/shopping/stores/remove', { id: store.id }));
  },
  async addUsual(name: string, category: string, preferredStoreId: string | null) {
    return this.mutate(queryPath('/api/shopping/usuals', { name, category, preferredStoreId }));
  },
  async updateUsual(usual: ShoppingUsual, name: string, category: string, preferredStoreId: string | null) {
    return this.mutate(queryPath('/api/shopping/usuals/update', { id: usual.id, name, category, preferredStoreId }));
  },
  async removeUsual(usual: ShoppingUsual) {
    return this.mutate(queryPath('/api/shopping/usuals/remove', { id: usual.id }));
  },
  async addUsualToList(usual: ShoppingUsual) {
    return this.mutate(queryPath('/api/shopping/usuals/add', { id: usual.id }));
  },

  async mutate(path: string): Promise<Result<ShoppingSnapshot, ListStoreError>> {
    const revision = ++requestRevision;
    readRequest?.abort();
    readRequest = null;
    pendingMutations++;
    state.value = { ...state.value, saving: true, error: null };
    const result = await readSnapshot(path, 'POST');
    if (revision === requestRevision) {
      state.value = result.ok
        ? { snapshot: result.value, loading: false, saving: true, error: null }
        : { ...state.value, loading: false, saving: true, error: result.error };
    }
    if (result.ok) refreshAfterMutations = true;
    pendingMutations--;
    if (pendingMutations === 0) {
      if (refreshAfterMutations) {
        refreshAfterMutations = false;
        await this.load();
      } else {
        state.value = { ...state.value, saving: false };
      }
    }
    return result;
  },

  async undoCheckOff(item: GroceryItem): Promise<Result<ShoppingSnapshot, ListStoreError>> {
    const snapshot = state.value.snapshot;
    if (!snapshot || snapshot.recyclable.every(candidate => candidate.id !== item.id)) {
      return err({ kind: 'invalid-response' });
    }
    return this.addCatalogItem({ id: item.id, name: item.name, category: item.category }, item.storeId, item.quantity);
  },
};
