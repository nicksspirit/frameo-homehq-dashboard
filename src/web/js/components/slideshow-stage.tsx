import { useEffect, useRef, useState } from 'preact/hooks';
import type { Signal } from '@preact/signals';
import {
  advanceDeck,
  isOnThisDay,
  syncDeckLibrary,
  type SlideshowDeck,
} from '../core/slideshow-deck';
import { photos } from '../photo-client';
import type { PhotoRecord } from '../photo-client';

function photoFor(id: string, library: PhotoRecord[]) {
  return library.find(photo => photo.id === id);
}

function SlideImage({ photo, full = false, className = '' }: { photo: PhotoRecord; full?: boolean; className?: string }) {
  return <img class={className} src={full ? photo.url : photo.thumbnailUrl || photo.url} alt=""
    onError={event => event.currentTarget.classList.add('is-broken')} />;
}

function KineticPhoto({ photo, still = false }: { photo: PhotoRecord; still?: boolean }) {
  return <div class={`kb${still ? ' kb--still' : ''}`}>
    <SlideImage photo={photo} full />
  </div>;
}

function Caption({ photos: slidePhotos, layout, now }: { photos: PhotoRecord[]; layout: string; now: Date }) {
  const first = slidePhotos[0];
  if (!first) return null;
  const date = first.date ? new Date(first.date + 'T12:00:00') : null;
  const validDate = date && Number.isFinite(date.getTime()) ? date : null;
  const label = validDate ? validDate.toLocaleDateString(undefined, { month: 'long', day: 'numeric', year: 'numeric' }) : '';
  const yearDifference = validDate ? now.getFullYear() - validDate.getFullYear() : 0;
  const onThisDay = isOnThisDay(first, now);
  const captionParts = [onThisDay ? 'On this day' : '', yearDifference > 0 ? `${yearDifference} ${yearDifference === 1 ? 'year' : 'years'} ago` : '', first.place || '']
    .filter(Boolean);
  if (!label && !captionParts.length) return null;
  return <div class={`cap cap--${layout === 'pair' || layout === 'collage' ? 'm' : 'l'}`}>
    <div class="cap-kicker">{captionParts.join(' · ')}</div>
    <div class="cap-date serif">{slidePhotos.length > 1 && validDate
      ? validDate.toLocaleDateString(undefined, { month: 'long', year: 'numeric' }) : label}</div>
  </div>;
}

function Slide({ deck, library, revealed, now }: { deck: SlideshowDeck; library: PhotoRecord[]; revealed: boolean; now: Date }) {
  if (!deck.current) return null;
  const slidePhotos = deck.current.photoIds.map(id => photoFor(id, library)).filter((photo): photo is PhotoRecord => Boolean(photo));
  if (!slidePhotos.length) return null;
  const first = slidePhotos[0];
  const caption = deck.showCaptions ? <Caption photos={slidePhotos} layout={deck.current.layout} now={now} /> : null;
  const slideClass = `slide slide--${deck.current.layout}${revealed ? ' is-in' : ''}`;
  if (deck.current.layout === 'pair') return <div class={slideClass}>
    {slidePhotos.slice(0, 2).map(photo => <div class="pane" key={photo.id}><KineticPhoto photo={photo} still /></div>)}{caption}
  </div>;
  if (deck.current.layout === 'collage') return <div class={slideClass}>
    {slidePhotos.slice(0, 3).map((photo, index) => <div class={`pane pane--${['a', 'b', 'c'][index]}`} key={photo.id}>
      <KineticPhoto photo={photo} still />
    </div>)}{caption}
  </div>;
  if (deck.current.layout === 'polaroid') return <div class={slideClass}>
    <SlideImage photo={first} className="blurfill" />
    <figure class={`polaroid polaroid--${first.height > first.width ? 'p' : 'l'}`}>
      <div class="polaroid-img"><SlideImage photo={first} full /></div>
      <figcaption class="serif"><span>{first.title || first.place || ''}</span>
        <time dateTime={first.date || ''}>{first.date || ''}</time></figcaption>
    </figure>
  </div>;
  if (first.height > first.width) return <div class={slideClass}>
    <SlideImage photo={first} className="blurfill" /><SlideImage photo={first} full className="fitimg" />{caption}
  </div>;
  return <div class={slideClass}><KineticPhoto photo={first} />{caption}</div>;
}

export function SlideshowStage({
  deck,
  active,
  intervalMs,
  now,
}: {
  deck: Signal<SlideshowDeck>;
  active: boolean;
  intervalMs: number;
  now: Date;
}) {
  const library = photos.value;
  const state = deck.value;
  const root = useRef<HTMLDivElement>(null);
  const [revealedSlide, setRevealedSlide] = useState<string | null>(null);
  const currentKey = state.current?.photoIds.join(',') ?? '';

  useEffect(() => {
    const synchronized = syncDeckLibrary(deck.peek(), library);
    deck.value = synchronized.current || library.length === 0
      ? synchronized
    : advanceDeck(synchronized, library, now);
  }, [deck, library]);

  useEffect(() => {
    if (!active || !library.length) return;
    if (!deck.peek().current) deck.value = advanceDeck(deck.peek(), library, now);
    const timer = window.setInterval(() => {
      deck.value = advanceDeck(deck.peek(), photos.peek(), now);
    }, intervalMs);
    return () => window.clearInterval(timer);
  }, [active, deck, intervalMs, library.length, now]);

  useEffect(() => {
    if (!active || !currentKey) return;
    const image = root.current?.querySelector<HTMLImageElement>('.slide img:not(.blurfill)');
    if (!image) return;
    let complete = false;
    const reveal = () => {
      if (complete) return;
      complete = true;
      setRevealedSlide(currentKey);
    };
    if (image.complete) {
      reveal();
      return;
    }
    image.addEventListener('load', reveal);
    image.addEventListener('error', reveal);
    const timeout = window.setTimeout(reveal, 2500);
    return () => {
      complete = true;
      image.removeEventListener('load', reveal);
      image.removeEventListener('error', reveal);
      window.clearTimeout(timeout);
    };
  }, [active, currentKey]);

  return <div class="photo-slides" aria-label="Photo slideshow" data-active={active} ref={root}>
    <Slide deck={state} library={library} revealed={revealedSlide === currentKey && Boolean(currentKey)} now={now} />
  </div>;
}
