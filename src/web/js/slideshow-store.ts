import { signal } from '@preact/signals';
import { createSlideshowDeck, type SlideshowDeck } from './core/slideshow-deck';

export const photosDeck = signal<SlideshowDeck>(createSlideshowDeck('auto', true));
export const ambientDeck = signal<SlideshowDeck>(createSlideshowDeck('auto', false));
