import { createPortal } from 'preact/compat';
import { useEffect, useId, useRef, useState } from 'preact/hooks';
import { Icon } from './primitives';
import styles from './select-field.module.css';

export interface SelectOption { value: string; label: string }

interface SelectFieldProps {
  id?: string;
  label: string;
  accessibleLabel?: string;
  placeholder?: string;
  value: string;
  options: readonly SelectOption[];
  onChange: (value: string) => void;
  controlClass: string;
  fieldClass: string;
}

function menuPosition(button: HTMLElement, optionCount: number) {
  const dialog = button.closest('dialog');
  const anchor = button.getBoundingClientRect();
  const parent = dialog?.getBoundingClientRect();
  const viewport = window.visualViewport;
  const top = Math.max((viewport?.offsetTop ?? 0) + 8, (parent?.top ?? 0) + 8);
  const bottom = Math.max(top, Math.min((viewport?.offsetTop ?? 0) + (viewport?.height ?? window.innerHeight), parent?.bottom ?? window.innerHeight) - 8);
  const anchorTop = Math.max(top, Math.min(anchor.top, bottom));
  const anchorBottom = Math.max(top, Math.min(anchor.bottom, bottom));
  const below = Math.max(0, bottom - anchorBottom - 5);
  const above = Math.max(0, anchorTop - top - 5);
  const upwards = below < Math.min(236, optionCount * 44) && above > below;
  const height = Math.min(upwards ? above : below, 272, optionCount * 44 + 2);
  const leftEdge = Math.max((viewport?.offsetLeft ?? 0) + 8, (parent?.left ?? 0) + 8);
  const rightEdge = Math.min((viewport?.offsetLeft ?? 0) + (viewport?.width ?? window.innerWidth), parent?.right ?? window.innerWidth) - 8;
  const width = Math.max(0, Math.min(Math.max(anchor.width, 160), rightEdge - leftEdge));
  return {
    position: dialog ? 'absolute' as const : 'fixed' as const,
    top: Math.max(top, Math.min(bottom - height, upwards ? anchorTop - height - 5 : anchorBottom + 5)) - (parent?.top ?? 0),
    left: Math.max(leftEdge, Math.min(anchor.left, rightEdge - width)) - (parent?.left ?? 0),
    width,
    maxHeight: height,
  };
}

export function SelectField({ id, label, accessibleLabel, placeholder, value, options, onChange, controlClass, fieldClass }: SelectFieldProps) {
  const generatedId = useId();
  const controlId = id ?? generatedId;
  const listId = `${controlId}-options`;
  const trigger = useRef<HTMLButtonElement>(null);
  const menu = useRef<HTMLDivElement>(null);
  const [open, setOpen] = useState(false);
  const [active, setActive] = useState(0);
  const [position, setPosition] = useState<ReturnType<typeof menuPosition>>();
  const selected = options.findIndex(option => option.value === value);

  function show(index = Math.max(0, selected)) {
    if (!trigger.current || !options.length) return;
    setPosition(menuPosition(trigger.current, options.length));
    setActive(index);
    setOpen(true);
  }

  function choose(option: SelectOption) {
    onChange(option.value);
    setOpen(false);
    trigger.current?.focus();
  }

  useEffect(() => {
    if (!open) return;
    function reposition(event?: Event) {
      if (event?.target === menu.current) return;
      if (!trigger.current?.getClientRects().length) setOpen(false);
      else setPosition(menuPosition(trigger.current, options.length));
    }
    function dismiss(event: Event) {
      if (event.target instanceof Node && !menu.current?.contains(event.target) && !trigger.current?.contains(event.target)) setOpen(false);
    }
    document.addEventListener('pointerdown', dismiss);
    document.addEventListener('focusin', dismiss);
    window.addEventListener('scroll', reposition, true);
    window.addEventListener('resize', reposition);
    const viewport = window.visualViewport;
    viewport?.addEventListener('resize', reposition);
    viewport?.addEventListener('scroll', reposition);
    const resize = new ResizeObserver(() => reposition());
    if (trigger.current) resize.observe(trigger.current);
    return () => {
      resize.disconnect();
      document.removeEventListener('pointerdown', dismiss);
      document.removeEventListener('focusin', dismiss);
      window.removeEventListener('scroll', reposition, true);
      window.removeEventListener('resize', reposition);
      viewport?.removeEventListener('resize', reposition);
      viewport?.removeEventListener('scroll', reposition);
    };
  }, [open, options.length]);

  useEffect(() => {
    const list = menu.current;
    const option = list?.children[active] as HTMLElement | undefined;
    if (!list || !option) return;
    if (option.offsetTop < list.scrollTop) list.scrollTop = option.offsetTop;
    else if (option.offsetTop + option.offsetHeight > list.scrollTop + list.clientHeight) {
      list.scrollTop = option.offsetTop + option.offsetHeight - list.clientHeight;
    }
  }, [open, active]);

  const host = trigger.current?.closest('dialog') ?? document.body;
  return <div class={fieldClass}>
    <label for={controlId}>{label}</label>
    <button ref={trigger} id={controlId} type="button" role="combobox" aria-label={accessibleLabel ?? label}
      aria-expanded={open} aria-controls={open ? listId : undefined} aria-haspopup="listbox"
      aria-activedescendant={open ? `${listId}-${active}` : undefined}
      class={`${controlClass} ${styles.trigger}`} onClick={() => open ? setOpen(false) : show()}
      onKeyDown={event => {
        const { key } = event;
        if (key === 'Tab') { setOpen(false); return; }
        if (key === 'Escape' && open) { event.preventDefault(); event.stopPropagation(); setOpen(false); return; }
        if (key === 'ArrowDown' || key === 'ArrowUp' || key === 'Home' || key === 'End') {
          event.preventDefault();
          const index = key === 'Home' ? 0 : key === 'End' ? options.length - 1
            : Math.max(0, Math.min(options.length - 1, (open ? active : Math.max(0, selected)) + (key === 'ArrowDown' ? 1 : -1)));
          if (open) setActive(index); else show(index);
        } else if (open && (key === 'Enter' || key === ' ')) {
          event.preventDefault();
          if (options[active]) choose(options[active]);
        } else if (!event.ctrlKey && !event.metaKey && /^[\p{L}\p{N}]$/u.test(key)) {
          const index = options.findIndex(option => option.label.toLocaleLowerCase().startsWith(key.toLocaleLowerCase()));
          if (index >= 0) {
            event.preventDefault();
            if (open) setActive(index); else show(index);
          }
        }
      }}>
      <span>{options[selected]?.label ?? placeholder ?? 'Select an option'}</span><Icon name="chevronDown" size={19} />
    </button>
    {open && position && createPortal(<div ref={menu} id={listId} role="listbox" aria-label={accessibleLabel ?? label} class={styles.menu} style={position}>
      {options.map((option, index) => <div id={`${listId}-${index}`} role="option" aria-selected={option.value === value}
        data-active={active === index} key={option.value} onMouseDown={event => event.preventDefault()}
        onClick={() => choose(option)}>{option.label}</div>)}
    </div>, host)}
  </div>;
}
