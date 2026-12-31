import { render } from 'preact';
import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks';
import { photos, photoStatus, setPhotoFavourite, deletePhoto, type PhotoRecord } from '../photo-client';
import type { Dashboard } from '../calendar-types';
import '../../css/views/photos.css';

const layouts = [['auto', 'Auto'], ['cover', 'Cover'], ['pair', 'Pair'], ['collage', 'Collage'], ['polaroid', 'Polaroid']] as const;
type Layout = typeof layouts[number][0];
type Slideshow = InstanceType<Dashboard['Slideshow']> & {
  next(): void;
  prev(): void;
  setLayout(layout: Layout): void;
  o: { layout: Layout; captions: boolean };
};

let app: Dashboard;

function Icon({ name, size = 24 }: { name: string; size?: number }) {
  return <svg class="i" width={size} height={size} viewBox="0 0 24 24" fill="none"
    stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"
    aria-hidden="true" dangerouslySetInnerHTML={{ __html: window.ICONS[name] || '' }} />;
}

function dateLabel(photo: PhotoRecord) {
  if (!photo.date) return 'Date not recorded';
  const date = new Date(photo.date + 'T12:00:00');
  return Number.isFinite(date.getTime()) ? app.fmt.month(date) + ' ' + date.getDate() + ', ' + date.getFullYear() : photo.date;
}

export function PhotoGalleryFloatingView({ close }: { close: () => void }) {
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [working, setWorking] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [error, setError] = useState('');
  const library = photos.value;
  const selected = library.find(photo => photo.id === selectedId) || null;
  const status = photoStatus.value;

  useEffect(() => {
    if (selectedId && !library.some(photo => photo.id === selectedId)) setSelectedId(null);
  }, [library, selectedId]);

  async function favourite() {
    if (!selected) return;
    setWorking(true); setError('');
    const result = await setPhotoFavourite(selected.id, !selected.fav);
    if (!result.ok) setError(result.error.message || 'Could not save favourite.');
    setWorking(false);
  }

  async function remove() {
    if (!selected) return;
    setWorking(true); setError('');
    const result = await deletePhoto(selected.id);
    if (result.ok) {
      app.toast('Photo removed from Gallery and slideshows');
      setSelectedId(null);
    } else setError(result.error.message || 'Could not delete photo.');
    setWorking(false);
  }

  return <section class="photo-gallery" aria-labelledby="photo-gallery-title">
      <header class="photo-gallery-head">
        <div>
          <p class="photo-gallery-kicker">Photo library</p>
          <h1 id="photo-gallery-title">Gallery</h1>
          <p>{library.length} of 50 photos · {library.filter(photo => photo.fav).length} of 10 favourites</p>
        </div>
        <div class="photo-gallery-head-actions">
          <button type="button" class="photo-gallery-upload" disabled title="Phone upload is not available yet">
            <Icon name="upload" size={22} /> Upload photo
          </button>
          <button type="button" class="photo-gallery-close" aria-label="Close Gallery" onClick={close}>
            <Icon name="x" size={26} />
          </button>
        </div>
      </header>

      {library.length ? <div class="photo-gallery-library">
        <div class="photo-gallery-grid" role="list" aria-label="Photos">
          {library.map(photo => <button key={photo.id} type="button" role="listitem"
            class={'photo-thumbnail' + (selected?.id === photo.id ? ' is-selected' : '')}
            aria-label={dateLabel(photo) + (photo.fav ? ', favourite' : '')}
            onClick={() => { setSelectedId(photo.id); setConfirmDelete(false); setError(''); }}>
            <img src={photo.thumbnailUrl} alt="" />
            {photo.fav && <span class="photo-thumbnail-fav" aria-hidden="true"><Icon name="heart" size={17} /></span>}
            <span>{dateLabel(photo)}</span>
          </button>)}
        </div>
        <aside class="photo-gallery-detail" aria-live="polite">
          {selected ? <>
            <div class="photo-gallery-preview"><img src={selected.url} alt="" /></div>
            <div class="photo-gallery-detail-copy">
              <p class="photo-gallery-kicker">Selected photo</p>
              <h2>{dateLabel(selected)}</h2>
              {selected.place && <p>{selected.place}</p>}
            </div>
            <div class="photo-gallery-actions">
              <button type="button" class="photo-gallery-action" disabled={working} onClick={() => void favourite()}>
                <Icon name="heart" size={25} /> {selected.fav ? 'Remove favourite' : 'Add favourite'}
              </button>
              {confirmDelete ? <div class="photo-gallery-confirm">
                <p>Delete this photo from Gallery and future slideshows?</p>
                <div>
                  <button type="button" onClick={() => setConfirmDelete(false)} disabled={working}>Keep photo</button>
                  <button type="button" class="photo-gallery-action--delete" onClick={() => void remove()} disabled={working}>Delete photo</button>
                </div>
              </div> : <button type="button" class="photo-gallery-action photo-gallery-action--delete"
                disabled={working} onClick={() => setConfirmDelete(true)}>
                <Icon name="trash" size={24} /> Delete photo
              </button>}
            </div>
            {error && <p class="photo-gallery-error" role="alert">{error}</p>}
          </> : <div class="photo-gallery-empty">
            <Icon name="photo" size={42} />
            <h2>Select a photo</h2>
            <p>Choose a thumbnail to manage the photo.</p>
          </div>}
        </aside>
      </div> : <div class="photo-gallery-empty photo-gallery-empty--all">
        <Icon name="photo" size={48} />
        <h2>{status.loading ? 'Loading photos…' : status.error || 'No photos yet'}</h2>
      </div>}
  </section>;
}

function SlideshowStage({ layout, details, active, onLayoutChange }: {
  layout: Layout; details: boolean; active: boolean; onLayoutChange(layout: Layout): void;
}) {
  const stage = useRef<HTMLDivElement>(null);
  const show = useRef<Slideshow | null>(null);
  const [current, setCurrent] = useState<PhotoRecord[]>([]);

  useLayoutEffect(() => {
    if (!stage.current) return;
    if (!show.current && photos.value.length) show.current = new app.Slideshow(stage.current, {
      layout, captions: details, interval: 15000,
      onChange: slide => setCurrent(slide.photos),
    }) as Slideshow;
    if (!show.current) return;
    show.current.reconcile();
    if (!photos.value.length) {
      show.current.stop();
      return;
    }
    if (active) show.current.start();
    else show.current.stop();
  }, [active, photos.value]);

  useEffect(() => {
    if (show.current && show.current.o.layout !== layout) show.current.setLayout(layout);
  }, [layout]);
  useEffect(() => {
    if (show.current && show.current.o.captions !== details) {
      show.current.o.captions = details;
      show.current.next();
    }
  }, [details]);

  const photo = photos.value.find(item => item.id === current[0]?.id) || current[0];
  return <div class="photo-stage" aria-label="Photo slideshow">
    <div class="photo-slides" ref={stage} />
    {photos.value.length === 0 && <div class="photo-stage-empty">
      <Icon name="photo" size={44} />
      <h2>{photoStatus.value.loading ? 'Loading photos…' : photoStatus.value.error || 'No photos yet'}</h2>
    </div>}
    <button class="photo-zone photo-zone--prev" type="button" aria-label="Previous photo"
      onClick={() => show.current?.prev()} />
    <button class="photo-zone photo-zone--next" type="button" aria-label="Next photo"
      onClick={() => show.current?.next()} />
    <div class="photo-topbar">
      <button class="photo-gallery-trigger" type="button" onClick={() => app.openFloatingView?.({ kind: 'photo-gallery' })}>
        <Icon name="gallery" size={25} /><span>Gallery</span>
      </button>
      <div class="photo-layouts" aria-label="Photo layout">
        {layouts.map(([id, label]) => <button key={id} type="button" class={id === layout ? 'is-on' : ''}
          aria-pressed={id === layout} onClick={() => onLayoutChange(id)}>{label}</button>)}
      </div>
    </div>
    <div class="photo-actions">
      <button class="photo-action" type="button" aria-label="Previous photo" onClick={() => show.current?.prev()}>
        <Icon name="left" size={31} />
      </button>
      <button class={'photo-action photo-action--fav' + (photo?.fav ? ' is-on' : '')} type="button"
        disabled={!photo} onClick={() => photo && void setPhotoFavourite(photo.id, !photo.fav).then(result => {
          if (result.ok) app.toast(photo.fav ? 'Removed from favourites' : 'Added to favourites', { icon: 'heart', ms: 2500 });
          else app.toast(result.error.message || 'Could not save favourite.');
        })}>
        <Icon name="heart" size={29} /><span>{photo?.fav ? 'Favourited' : 'Favourite'}</span>
      </button>
      <button class="photo-action" type="button" aria-label="Next photo" onClick={() => show.current?.next()}>
        <Icon name="right" size={31} />
      </button>
    </div>
  </div>;
}

function PhotosView({ active }: { active: boolean }) {
  const [layout, setLayout] = useState<Layout>('auto');
  const [details, setDetails] = useState(true);

  return <section class="p-photos">
    <SlideshowStage layout={layout} details={details} active={active} onLayoutChange={setLayout} />
    <button class="photo-details-hotspot" type="button" aria-label="Show photo details"
      onClick={() => setDetails(value => !value)} />
  </section>;
}

export function installPhotosView(dashboard: Dashboard) {
  app = dashboard;
  const show = (root: HTMLElement) => { render(<PhotosView active />, root); };
  const hide = () => { render(<PhotosView active={false} />, app.$('#view-photos [data-page-content]')); };
  app.register('photos', { show, resume: show, hide });
}
