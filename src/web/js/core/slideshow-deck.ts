export type PhotoLayout = 'auto' | 'cover' | 'pair' | 'collage' | 'polaroid';
export type RenderedLayout = Exclude<PhotoLayout, 'auto'>;

export interface DeckPhoto {
  id: string;
  fav: boolean;
  date?: string;
  width: number;
  height: number;
  title?: string;
  place?: string;
  url: string;
  thumbnailUrl: string;
}

export interface DeckSlide {
  layout: RenderedLayout;
  photoIds: string[];
}

export interface SlideshowDeck {
  layout: PhotoLayout;
  showCaptions: boolean;
  current: DeckSlide | null;
  queue: string[];
  history: DeckSlide[];
  slideCount: number;
}

export type RandomSource = () => number;

const renderedLayouts: RenderedLayout[] = ['cover', 'pair', 'collage', 'polaroid'];

export function isOnThisDay(photo: DeckPhoto, now: Date): boolean {
  if (!photo.date) return false;
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(photo.date);
  if (!match) return false;
  const [year, month, day] = match.slice(1).map(Number);
  return year < now.getFullYear() && month === now.getMonth() + 1 && day === now.getDate();
}

function shuffled<T>(items: T[], random: RandomSource): T[] {
  const output = [...items];
  for (let index = output.length - 1; index > 0; index--) {
    const target = Math.floor(random() * (index + 1));
    [output[index], output[target]] = [output[target], output[index]];
  }
  return output;
}

function queueFor(photos: DeckPhoto[], now: Date, random: RandomSource): string[] {
  const weighted = photos.flatMap(photo => photo.fav ? [photo.id, photo.id] : [photo.id]);
  return shuffled(weighted, random).sort((left, right) => {
    const leftPhoto = photos.find(photo => photo.id === left);
    const rightPhoto = photos.find(photo => photo.id === right);
    return Number(isOnThisDay(rightPhoto!, now)) - Number(isOnThisDay(leftPhoto!, now));
  });
}

export function createSlideshowDeck(layout: PhotoLayout = 'auto', showCaptions = true): SlideshowDeck {
  return { layout, showCaptions, current: null, queue: [], history: [], slideCount: 0 };
}

function safeLayout(layout: RenderedLayout, count: number): RenderedLayout {
  if (layout === 'collage') return count >= 3 ? 'collage' : count === 2 ? 'pair' : 'cover';
  if (layout === 'pair') return count >= 2 ? 'pair' : 'cover';
  return layout;
}

function takePhoto(queue: string[], photos: DeckPhoto[], excluded: Set<string>): string | undefined {
  const found = queue.findIndex(id => !excluded.has(id) && photos.some(photo => photo.id === id));
  if (found < 0) return undefined;
  return queue.splice(found, 1)[0];
}

function takeAdditionalPhoto(
  queue: string[],
  photos: DeckPhoto[],
  preferred: DeckPhoto[],
  excluded: Set<string>,
  now: Date,
  random: RandomSource,
): string | undefined {
  const take = () => takePhoto(queue, preferred, excluded) ?? takePhoto(queue, photos, excluded);
  const selected = take();
  if (selected) return selected;
  queue.push(...queueFor(photos, now, random));
  return take();
}

function pickSlide(deck: SlideshowDeck, photos: DeckPhoto[], now: Date, random: RandomSource) {
  if (!deck.queue.some(id => photos.some(photo => photo.id === id))) deck.queue = queueFor(photos, now, random);
  const firstId = takePhoto(deck.queue, photos, new Set());
  if (!firstId) return null;
  const first = photos.find(photo => photo.id === firstId)!;
  const selected = [firstId];
  let layout = deck.layout;
  if (layout === 'auto') {
    layout = renderedLayouts[Math.floor(random() * renderedLayouts.length)];
  }
  if (layout === 'pair' || layout === 'collage') {
    const excluded = new Set(selected);
    const similar = photos.filter(photo => (photo.height > photo.width) === (first.height > first.width));
    const sibling = takeAdditionalPhoto(deck.queue, photos, similar, excluded, now, random);
    if (sibling) {
      selected.push(sibling);
      excluded.add(sibling);
    }
    if (layout === 'collage') {
      const third = takeAdditionalPhoto(deck.queue, photos, photos, excluded, now, random);
      if (third) selected.push(third);
    }
  }
  const safe = safeLayout(layout, selected.length);
  if (safe === 'cover' && selected.length > 1) selected.splice(1);
  if (safe === 'pair' && selected.length > 2) selected.splice(2);
  return { slide: { layout: safe, photoIds: selected } satisfies DeckSlide, queue: deck.queue };
}

export function advanceDeck(
  deck: SlideshowDeck,
  photos: DeckPhoto[],
  now: Date,
  random: RandomSource = Math.random,
): SlideshowDeck {
  if (!photos.length) return { ...deck, current: null, queue: [], history: [] };
  const picked = pickSlide({ ...deck, queue: [...deck.queue] }, photos, now, random);
  if (!picked) return deck;
  return {
    ...deck,
    current: picked.slide,
    queue: picked.queue,
    history: deck.current ? [...deck.history, deck.current] : deck.history,
    slideCount: deck.slideCount + 1,
  };
}

export function previousDeck(deck: SlideshowDeck, photos: DeckPhoto[]): SlideshowDeck {
  if (!deck.history.length) return deck;
  const history = [...deck.history];
  const previous = history.pop()!;
  const available = new Set(photos.map(photo => photo.id));
  const photoIds = previous.photoIds.filter(id => available.has(id));
  return {
    ...deck,
    current: photoIds.length ? { ...previous, photoIds, layout: safeLayout(previous.layout, photoIds.length) } : null,
    history,
  };
}

export function changeDeckLayout(
  deck: SlideshowDeck,
  layout: PhotoLayout,
  photos: DeckPhoto[],
  now: Date,
  random: RandomSource = Math.random,
): SlideshowDeck {
  return advanceDeck({ ...deck, layout, queue: [...deck.queue] }, photos, now, random);
}

export function toggleDeckCaptions(deck: SlideshowDeck): SlideshowDeck {
  return { ...deck, showCaptions: !deck.showCaptions };
}

export function syncDeckLibrary(deck: SlideshowDeck, photos: DeckPhoto[]): SlideshowDeck {
  const available = new Map(photos.map(photo => [photo.id, photo]));
  const updateSlide = (slide: DeckSlide): DeckSlide | null => {
    const photoIds = slide.photoIds.filter(id => available.has(id));
    return photoIds.length ? { photoIds, layout: safeLayout(slide.layout, photoIds.length) } : null;
  };
  return {
    ...deck,
    current: deck.current ? updateSlide(deck.current) : null,
    queue: deck.queue.filter(id => available.has(id)),
    history: deck.history.map(updateSlide).filter((slide): slide is DeckSlide => slide !== null),
  };
}
