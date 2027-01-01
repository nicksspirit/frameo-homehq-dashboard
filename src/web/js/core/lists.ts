import { err, ok, type Result } from '../result.ts';
import type { GroceryItem, GroceryStore, ShoppingSnapshot } from '../shopping-store';

export type TodoInputError = 'invalid-title' | 'invalid-date';
export type ShoppingInputError = 'invalid-name' | 'invalid-category' | 'invalid-quantity' | 'invalid-store';

export function localDate(date: Date): string {
  const year = date.getFullYear();
  const month = String(date.getMonth() + 1).padStart(2, '0');
  const day = String(date.getDate()).padStart(2, '0');
  return `${year}-${month}-${day}`;
}

export function isLocalDate(value: string): boolean {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) return false;
  const [year, month, day] = value.split('-').map(Number);
  const date = new Date(Date.UTC(year, month - 1, day));
  return date.getUTCFullYear() === year && date.getUTCMonth() === month - 1 && date.getUTCDate() === day;
}

export function validateTodoTitle(value: string): Result<string, TodoInputError> {
  const title = value.trim();
  return title.length > 0 && title.length <= 200 ? ok(title) : err('invalid-title');
}

export function overdueDays(assignedDate: string, today: string): Result<number, TodoInputError> {
  if (!isLocalDate(assignedDate) || !isLocalDate(today)) return err('invalid-date');
  const toEpochDay = (value: string) => {
    const [year, month, day] = value.split('-').map(Number);
    return Date.UTC(year, month - 1, day) / 86_400_000;
  };
  return ok(Math.max(0, toEpochDay(today) - toEpochDay(assignedDate)));
}

export function validateShoppingEntry(
  nameValue: string,
  categoryValue: string,
  quantity: number,
  storeId: string | null,
  stores: readonly GroceryStore[],
): Result<{ name: string; category: string; quantity: number; storeId: string | null }, ShoppingInputError> {
  const name = nameValue.trim();
  const category = categoryValue.trim();
  if (!name || name.length > 100) return err('invalid-name');
  if (!category || category.length > 60) return err('invalid-category');
  if (!Number.isInteger(quantity) || quantity < 1 || quantity > 999) return err('invalid-quantity');
  if (storeId !== null && !stores.some(store => store.id === storeId)) return err('invalid-store');
  return ok({ name, category, quantity, storeId });
}

export function planQuantityChange(item: GroceryItem, quantity: number): Result<GroceryItem, ShoppingInputError> {
  if (!Number.isInteger(quantity) || quantity < 1 || quantity > 999) return err('invalid-quantity');
  return ok({ ...item, quantity });
}

export function filterShoppingItems(
  items: readonly GroceryItem[],
  selectedStore: 'all' | string,
): readonly GroceryItem[] {
  return items.filter(item => selectedStore === 'all' || item.storeId === selectedStore);
}

export function paginateShoppingItems(items: readonly GroceryItem[], categoryOrder: readonly string[], height: number, dimensions: { row: number; group: number; controls: number }) {
  const order = [...new Set([...categoryOrder, ...items.map(item => item.category)])];
  const sorted = order.flatMap(category => items.filter(item => item.category === category));
  const { row: rowHeight, group: categoryHeight, controls } = dimensions;
  const fullHeight = sorted.length * rowHeight + new Set(sorted.map(item => item.category)).size * categoryHeight;
  if (fullHeight <= height) return [sorted];

  const pages: GroceryItem[][] = [[]];
  const available = Math.max(rowHeight + categoryHeight, height - controls);
  let used = 0;
  let previousCategory: string | undefined;
  for (const item of sorted) {
    const cost = rowHeight + (previousCategory === item.category ? 0 : categoryHeight);
    if (used > 0 && used + cost > available) {
      pages.push([]);
      used = categoryHeight + rowHeight;
    } else {
      used += cost;
    }
    pages[pages.length - 1].push(item);
    previousCategory = item.category;
  }
  return pages;
}

export function storeExists(stores: readonly GroceryStore[], storeId: string): boolean {
  return stores.some(store => store.id === storeId);
}

export function recyclableItem(snapshot: ShoppingSnapshot | null, id: string) {
  return snapshot?.recyclable.find(item => item.id === id) ?? null;
}
