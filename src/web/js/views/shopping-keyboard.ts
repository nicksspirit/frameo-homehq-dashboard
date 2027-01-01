import { useEffect } from 'preact/hooks';

const VIEWPORT_MARGIN = 12;

type SurfaceRef = { current: HTMLElement | null };

function visibleViewport(): { height: number; top: number } {
  const viewport = window.visualViewport;
  return {
    height: Math.min(window.innerHeight, viewport?.height ?? window.innerHeight),
    top: Math.max(0, viewport?.offsetTop ?? 0),
  };
}

function fitSurfaceToViewport(surface: HTMLElement): void {
  const { height, top } = visibleViewport();
  surface.style.setProperty('--homehq-visible-height', `${height}px`);

  const dialog = surface.closest('dialog');
  if (!dialog) {
    surface.toggleAttribute('data-keyboard-constrained', height < 520 && surface.contains(document.activeElement));
    const bounds = surface.getBoundingClientRect();
    const scale = surface.offsetWidth ? bounds.width / surface.offsetWidth : 1;
    surface.style.setProperty('--homehq-surface-height', `${Math.max(0, (top + height - bounds.top - VIEWPORT_MARGIN) / (scale || 1))}px`);
    return;
  }

  dialog.style.position = 'fixed';
  dialog.style.left = '50%';
  dialog.style.top = `${top + VIEWPORT_MARGIN}px`;
  dialog.style.bottom = 'auto';
  dialog.style.margin = '0';
  dialog.style.transform = 'translateX(-50%)';
  dialog.style.maxHeight = `${Math.max(0, height - VIEWPORT_MARGIN * 2)}px`;
  dialog.style.overflow = 'hidden';
}

function keepFocusedControlVisible(surface: HTMLElement): void {
  const focused = document.activeElement;
  if (!(focused instanceof HTMLElement) || !surface.contains(focused)) return;

  const { height, top } = visibleViewport();
  const visibleTop = top + VIEWPORT_MARGIN;
  const visibleBottom = top + height - VIEWPORT_MARGIN;
  const bounds = focused.getBoundingClientRect();

  if (bounds.top < visibleTop || bounds.bottom > visibleBottom) {
    focused.scrollIntoView({ block: 'nearest', inline: 'nearest' });
  }
}

export function useKeyboardSafeSurface(surfaceRef: SurfaceRef, active = true): void {
  useEffect(() => {
    const surface = surfaceRef.current;
    if (!surface || !active) return;

    let frame = 0;
    const update = () => {
      frame = 0;
      fitSurfaceToViewport(surface);
      keepFocusedControlVisible(surface);
    };
    const scheduleUpdate = () => {
      if (frame) return;
      frame = requestAnimationFrame(update);
    };

    update();
    const viewport = window.visualViewport;
    viewport?.addEventListener('resize', scheduleUpdate);
    viewport?.addEventListener('scroll', scheduleUpdate);
    window.addEventListener('resize', scheduleUpdate);
    surface.addEventListener('focusin', scheduleUpdate);

    return () => {
      viewport?.removeEventListener('resize', scheduleUpdate);
      viewport?.removeEventListener('scroll', scheduleUpdate);
      window.removeEventListener('resize', scheduleUpdate);
      surface.removeEventListener('focusin', scheduleUpdate);
      if (frame) cancelAnimationFrame(frame);
      surface.style.removeProperty('--homehq-surface-height');
      surface.removeAttribute('data-keyboard-constrained');

      const dialog = surface.closest('dialog');
      if (dialog) {
        dialog.style.removeProperty('position');
        dialog.style.removeProperty('left');
        dialog.style.removeProperty('top');
        dialog.style.removeProperty('bottom');
        dialog.style.removeProperty('margin');
        dialog.style.removeProperty('transform');
        dialog.style.removeProperty('max-height');
        dialog.style.removeProperty('overflow');
      }
    };
  }, [surfaceRef, active]);
}
