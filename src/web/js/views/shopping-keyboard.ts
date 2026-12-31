import { useEffect } from 'preact/hooks';

const MIN_VISIBLE_HEIGHT = 280;
const VIEWPORT_MARGIN = 12;

type SurfaceRef = { current: HTMLElement | null };

function visibleViewport(): { height: number; top: number } {
  const viewport = window.visualViewport;
  return {
    height: Math.max(MIN_VISIBLE_HEIGHT, Math.min(window.innerHeight, viewport?.height ?? window.innerHeight)),
    top: Math.max(0, viewport?.offsetTop ?? 0),
  };
}

function fitDialogToViewport(surface: HTMLElement): void {
  const { height, top } = visibleViewport();
  surface.style.setProperty('--homehq-visible-height', `${height}px`);

  const dialog = surface.closest('dialog');
  if (!dialog) return;

  dialog.style.position = 'fixed';
  dialog.style.left = '50%';
  dialog.style.top = `${top + VIEWPORT_MARGIN}px`;
  dialog.style.bottom = 'auto';
  dialog.style.margin = '0';
  dialog.style.transform = 'translateX(-50%)';
  dialog.style.maxHeight = `${Math.max(MIN_VISIBLE_HEIGHT, height - VIEWPORT_MARGIN * 2)}px`;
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

export function useKeyboardSafeSurface(surfaceRef: SurfaceRef): void {
  useEffect(() => {
    const surface = surfaceRef.current;
    if (!surface) return;

    let frame = 0;
    const update = () => {
      frame = 0;
      fitDialogToViewport(surface);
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
  }, [surfaceRef]);
}
