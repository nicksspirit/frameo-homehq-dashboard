import { useEffect, useRef } from 'preact/hooks';
import styles from './primitives.module.css';

export type IconName = 'home' | 'book' | 'calendar' | 'clock' | 'check' | 'close' | 'plus' | 'minus' | 'heart' | 'photo' | 'cart' | 'sliders' | 'star' | 'chevronDown';

const iconPaths: Record<IconName, string[]> = {
  home: ['M3 11l9-7 9 7', 'M5 10v10h14V10'],
  book: ['M12 6c-2.5-2-5.5-2.5-9-2v14c3.5-.5 6.5 0 9 2 2.5-2 5.5-2.5 9-2V4c-3.5-.5-6.5 0-9 2z', 'M12 6v14'],
  calendar: ['M3 5h18v16H3z', 'M3 10h18', 'M8 3v4', 'M16 3v4'],
  clock: ['M12 3a9 9 0 1 0 0 18 9 9 0 1 0 0-18z', 'M12 7v5l3 2'],
  check: ['M5 12.5l4.5 4.5L19 7'],
  close: ['M6 6l12 12', 'M18 6L6 18'],
  chevronDown: ['M6 9l6 6 6-6'],
  plus: ['M12 5v14', 'M5 12h14'],
  minus: ['M5 12h14'],
  heart: ['M12 20s-7.5-4.6-7.5-10.2A4.3 4.3 0 0 1 12 7.2a4.3 4.3 0 0 1 7.5 2.6C19.5 15.4 12 20 12 20z'],
  photo: ['M3 5h18v14H3z', 'M21 16l-5-5-8 8'],
  cart: ['M3 4h2.2l2.3 11h10.8L21 8H6.5', 'M10 19.5a1.5 1.5 0 1 0 .01 0', 'M17 19.5a1.5 1.5 0 1 0 .01 0'],
  sliders: ['M4 6h9M17 6h3M4 12h3M11 12h9M4 18h11M19 18h1', 'M15 6a2 2 0 1 0 .01 0', 'M9 12a2 2 0 1 0 .01 0', 'M17 18a2 2 0 1 0 .01 0'],
  star: ['m12 3 2.8 5.7 6.2.9-4.5 4.4 1.1 6.2-5.6-3-5.6 3 1.1-6.2L3 9.6l6.2-.9L12 3z'],
};

export function Icon({ name, size = 24, label }: { name: IconName; size?: number; label?: string }) {
  return <svg
    aria-hidden={label ? undefined : 'true'}
    aria-label={label}
    class={styles.icon}
    width={size}
    height={size}
    viewBox="0 0 24 24"
    fill="none"
    stroke="currentColor"
    stroke-width="2"
    stroke-linecap="round"
    stroke-linejoin="round"
    role={label ? 'img' : undefined}
    data-icon={name}
  >
    {iconPaths[name].map(path => <path d={path} />)}
  </svg>;
}

export type ButtonVariant = 'default' | 'primary' | 'danger' | 'ghost' | 'link';

export function Button({
  children,
  variant = 'default',
  type = 'button',
  class: className,
  ...props
}: preact.JSX.ButtonHTMLAttributes<HTMLButtonElement> & { variant?: ButtonVariant }) {
  return <button {...props} type={type} class={`${styles.button} ${styles[`button_${variant}`]} ${className ?? ''}`}>
    {children}
  </button>;
}

export function FloatingCloseButton({ label, onClose, testId }: { label: string; onClose(): void; testId?: string }) {
  return <Button class={styles.floatingClose} aria-label={label} data-testid={testId} onClick={onClose}>
    <span aria-hidden="true">×</span>
  </Button>;
}

export interface SegmentOption<T extends string> {
  value: T;
  label: string;
  count?: number;
  disabled?: boolean;
}

export function SegmentedControl<T extends string>({
  label,
  value,
  options,
  onChange,
}: {
  label: string;
  value: T;
  options: SegmentOption<T>[];
  onChange(value: T): void;
}) {
  return <div class={styles.segments} role="group" aria-label={label}>
    {options.map(option => <Button
      aria-pressed={option.value === value}
      disabled={option.disabled}
      onClick={() => onChange(option.value)}
    >
      {option.label}{option.count === undefined ? '' : ` ${option.count}`}
    </Button>)}
  </div>;
}

export function FloatingDialog({
  open,
  title,
  children,
  onClose,
  size = 'medium',
}: {
  open: boolean;
  title: string;
  children: preact.ComponentChildren;
  onClose(): void;
  size?: 'small' | 'medium' | 'large';
}) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const closeRef = useRef(onClose);
  closeRef.current = onClose;

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (open && !dialog.open) dialog.showModal();
    if (!open && dialog.open) dialog.close();
  }, [open]);

  return <dialog
    ref={dialogRef}
    class={`${styles.dialog} ${styles[`dialog_${size}`]}`}
    aria-label={title}
    onCancel={event => { event.preventDefault(); closeRef.current(); }}
    onClick={event => { if (event.target === dialogRef.current) closeRef.current(); }}
  >
    <header class={styles.dialogHeader}>
      <h2>{title}</h2>
      <Button aria-label={`Close ${title}`} variant="ghost" onClick={() => closeRef.current()}><Icon name="close" /></Button>
    </header>
    {children}
  </dialog>;
}

export function PageHeader({
  kicker,
  title,
  subtitle,
  controls,
}: {
  kicker?: string;
  title: string;
  subtitle?: string;
  controls?: preact.ComponentChildren;
}) {
  return <header class={styles.pageHeader}>
    <div>{kicker && <p class={styles.kicker}>{kicker}</p>}<h1>{title}</h1>{subtitle && <p>{subtitle}</p>}</div>
    {controls && <div class={styles.headerControls}>{controls}</div>}
  </header>;
}

export function ToastBanner({ message, onDismiss }: { message: string; onDismiss?: () => void }) {
  return <div class={styles.toast} role="status" aria-live="polite">
    <span>{message}</span>
    {onDismiss && <Button variant="ghost" onClick={onDismiss}>Dismiss</Button>}
  </div>;
}
