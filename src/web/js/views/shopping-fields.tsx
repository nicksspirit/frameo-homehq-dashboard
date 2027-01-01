import type { ComponentProps } from 'preact';
import { SelectField } from '../components/select-field';
import type { GroceryStore } from '../shopping-store';
import styles from './shopping-form.module.css';

export function ShoppingSelect(props: Omit<ComponentProps<typeof SelectField>, 'controlClass' | 'fieldClass'>) {
  return <SelectField {...props} controlClass={styles.control} fieldClass={styles.field} />;
}

export function shoppingStoreOptions(stores: readonly GroceryStore[], emptyLabel = 'No store') {
  return [{ value: '', label: emptyLabel }, ...stores.map(store => ({ value: store.id, label: store.name }))];
}

export function shoppingCategoryOptions(categories: readonly string[]) {
  return categories.map(category => ({ value: category, label: category }));
}
