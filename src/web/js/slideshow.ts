import { photos } from './photo-client';
import type { LegacyDashboard, LegacyLayout, LegacyPhoto, LegacySlide, LegacySlideshow, LegacySlideshowOptions } from './globals';

(function () {
  'use strict';
  var D = window.DATA;

  function src(photo: LegacyPhoto, fullSize = false) {
    return App.esc((fullSize ? photo.url : photo.thumbnailUrl || photo.url) || '');
  }

  App.photoMeta = function (p) {
    var d = p.date ? new Date(p.date + 'T12:00:00') : null, now = App.now();
    if (!d || !Number.isFinite(d.getTime())) {
      return { date: '', monthYear: '', kicker: '', onThisDay: false, place: p.place || '' };
    }
    var years = now.getFullYear() - d.getFullYear();
    var onThisDay = years > 0 && d.getMonth() === now.getMonth() && d.getDate() === now.getDate();
    var kicker = onThisDay ? years + (years === 1 ? ' year' : ' years') + ' ago today' : (years > 0 ? years + (years === 1 ? ' year ago' : ' years ago') : '');
    return {
      date: App.fmt.month(d) + ' ' + d.getDate() + ', ' + d.getFullYear(),
      monthYear: App.fmt.month(d) + ' ' + d.getFullYear(),
      kicker: kicker, onThisDay: onThisDay, place: p.place || ''
    };
  };

  function shuffle(a: LegacyPhoto[]) {
    for (var i = a.length - 1; i > 0; i--) { var j = Math.floor(Math.random() * (i + 1)), t = a[i]; a[i] = a[j]; a[j] = t; }
    return a;
  }

  function layoutForPhotos(layout: LegacyLayout, count: number): LegacySlide['layout'] {
    if (layout === 'collage') return count >= 3 ? 'collage' : count === 2 ? 'pair' : 'cover';
    if (layout === 'pair') return count >= 2 ? 'pair' : 'cover';
    return layout === 'auto' ? 'cover' : layout;
  }

  function caption(ps: LegacyPhoto[], size = 'l') {
    var m = App.photoMeta(ps[0]);
    if (!m.date && !m.place) return '';
    const details = [m.onThisDay ? '<b>On this day</b>' : '', App.esc(m.kicker), App.esc(m.place)].filter(Boolean).join(' · ');
    return '<div class="cap cap--' + (size || 'l') + '">' +
      '<div class="cap-kicker">' + details + '</div>' +
      '<div class="cap-date serif">' + (ps.length > 1 ? m.monthYear : m.date) + '</div>' +
      '</div>';
  }
  function kb(p: LegacyPhoto, still = false) {
    var dx = (Math.random() > 0.5 ? 1 : -1) * (1 + Math.random() * 2.5) + '%';
    var dy = (Math.random() > 0.5 ? 1 : -1) * (0.5 + Math.random() * 1.5) + '%';
    return '<div class="kb' + (still ? ' kb--still' : '') + '" style="--dx:' + dx + ';--dy:' + dy + '"><img src="' + src(p, true) + '" alt=""></div>';
  }

  var BUILD: Record<Exclude<LegacyLayout, 'auto'>, (photos: LegacyPhoto[], options: LegacySlideshowOptions) => string> = {
    cover: function (ps, o) {
      var p = ps[0];
      if (p.o === 'p') {
        return '<div class="slide slide--fit"><img class="blurfill" src="' + src(p) + '" alt=""><img class="fitimg" src="' + src(p, true) + '" alt="">' + (o.captions ? caption(ps) : '') + '</div>';
      }
      return '<div class="slide slide--cover">' + kb(p) + (o.captions ? caption(ps) : '') + '</div>';
    },
    pair: function (ps, o) {
      return '<div class="slide slide--pair"><div class="pane">' + kb(ps[0], true) + '</div><div class="pane">' + kb(ps[1], true) + '</div>' + (o.captions ? caption(ps, 'm') : '') + '</div>';
    },
    collage: function (ps, o) {
      return '<div class="slide slide--collage"><div class="pane pane--a">' + kb(ps[0], true) + '</div><div class="pane pane--b">' + kb(ps[1], true) + '</div><div class="pane pane--c">' + kb(ps[2], true) + '</div>' + (o.captions ? caption(ps, 'm') : '') + '</div>';
    },
    polaroid: function (ps) {
      var p = ps[0], m = App.photoMeta(p), rot = (Math.random() * 5 - 2.5).toFixed(1);
      var title = p.title || m.place;
      return '<div class="slide slide--polaroid"><img class="blurfill" src="' + src(p) + '" alt="">' +
        '<figure class="polaroid polaroid--' + p.o + '" style="transform:rotate(' + rot + 'deg)"><div class="polaroid-img"><img src="' + src(p, true) + '" alt=""></div>' +
        '<figcaption class="serif">' + (title ? '<span>' + App.esc(title) + '</span>' : '') +
        '<time datetime="' + App.esc(p.date || '') + '">' + m.date + '</time></figcaption></figure></div>';
    }
  };

  App.Slideshow = (function (this: LegacySlideshow, el: HTMLElement, opts: LegacySlideshowOptions) {
    this.el = el;
    this.o = Object.assign({ layout: 'auto', interval: 15000, captions: true }, opts) as LegacySlideshowOptions;
    this.queue = [];
    this.history = [];
    this.count = 0;
    this.timer = null;
    this.current = null;
    this.pendingImage = null;
    this.pendingReveal = null;
    this.revealTimer = null;
  }) as unknown as LegacyDashboard['Slideshow'];
  var S = App.Slideshow.prototype;

  S.refill = function (this: LegacySlideshow) {
    var q: LegacyPhoto[] = [];
    photos.peek().forEach(function (p) { q.push(p); if (p.fav) q.push(p); });
    // On-this-day photos always come first in a fresh cycle
    shuffle(q).sort(function (a, b) { return (App.photoMeta(b).onThisDay ? 1 : 0) - (App.photoMeta(a).onThisDay ? 1 : 0); });
    this.queue = q;
  };
  S.reconcile = function (this: LegacySlideshow) {
    var available = new Map(photos.peek().map(function (photo) { return [photo.id, photo] as const; }));
    this.queue = this.queue.filter(function (photo) { return available.has(photo.id); })
      .map(function (photo) { return available.get(photo.id)!; });
    this.history = this.history.map(function (slide) {
      var currentPhotos = slide.photos.filter(function (photo) { return available.has(photo.id); })
        .map(function (photo) { return available.get(photo.id)!; });
      return { layout: layoutForPhotos(slide.layout, currentPhotos.length), photos: currentPhotos };
    }).filter(function (slide) { return slide.photos.length > 0; });
    if (!this.current) return;
    var previousCount = this.current.photos.length;
    var currentPhotos = this.current.photos.filter(function (photo) { return available.has(photo.id); })
      .map(function (photo) { return available.get(photo.id)!; });
    this.current = currentPhotos.length
      ? { layout: layoutForPhotos(this.current.layout, currentPhotos.length), photos: currentPhotos }
      : null;
    if (currentPhotos.length === previousCount) return;
    this.clearReveal(false);
    while (this.el.firstChild) this.el.removeChild(this.el.firstChild);
    if (!this.current) this.o.onChange?.({ layout: 'cover', photos: [] });
  };
  S.take = function (this: LegacySlideshow, pred?: (photo: LegacyPhoto) => boolean) {
    if (!this.queue.length) this.refill();
    for (var i = 0; i < this.queue.length; i++) if (!pred || pred(this.queue[i])) return this.queue.splice(i, 1)[0];
    return null;
  };
  S.pick = function (this: LegacySlideshow): LegacySlide | null {
    var layout = this.o.layout, n = this.count++;
    var first = this.take();
    if (!first) return null;
    var self = this;
    var library = photos.peek();
    var ps = [first];
    function sibling(pred: (photo: LegacyPhoto) => boolean) {
      return self.take(function (x) { return !ps.includes(x) && pred(x); })
        || library.find(function (x) { return !ps.includes(x) && pred(x); });
    }
    if (layout === 'auto') {
      if (first.o === 'p') layout = library.some(function (x) { return x !== first && x.o === 'p'; }) ? 'pair' : 'polaroid';
      else layout = n % 5 === 3 ? 'collage' : n % 5 === 4 ? 'polaroid' : 'cover';
    }
    if (layout === 'pair' || layout === 'collage') {
      var second = sibling(function (x) { return x.o === first?.o; }) || sibling(function () { return true; });
      if (second) ps.push(second);
      if (layout === 'collage') {
        var third = sibling(function () { return true; });
        if (third) ps.push(third);
      }
      layout = ps.length === 3 ? 'collage' : ps.length === 2 ? 'pair' : 'cover';
    }
    return { layout: layout, photos: ps };
  };

  S.render = function (this: LegacySlideshow, slide: LegacySlide) {
    if (this.pendingReveal) this.pendingReveal();
    var self = this;
    this.current = slide;
    var wrap = document.createElement('div');
    wrap.innerHTML = BUILD[slide.layout](slide.photos, this.o);
    var node = wrap.firstElementChild as HTMLElement;
    node.style.opacity = '0';
    // Fallback look if images can't load (offline)
    Array.prototype.forEach.call(node.querySelectorAll('img'), function (im) {
      im.addEventListener('error', function () { im.classList.add('is-broken'); });
    });
    var old = Array.prototype.slice.call(this.el.children);
    this.el.appendChild(node);
    var first = node.querySelector('img:not(.blurfill)') as HTMLImageElement | null;
    var shown = false;
    function show() {
      if (shown) return; shown = true;
      self.clearReveal(false);
      node.classList.add('is-in');
      node.style.opacity = '';
      old.forEach(function (o) { o.remove(); });
    }
    this.pendingImage = first;
    this.pendingReveal = show;
    if (first && !first.complete) this.armReveal();
    else show();
    if (this.o.onChange) this.o.onChange(slide);
  };

  S.armReveal = function (this: LegacySlideshow) {
    if (!this.pendingReveal || !this.pendingImage) return;
    if (this.revealTimer !== null) return;
    if (this.pendingImage.complete) return this.pendingReveal();
    this.pendingImage.addEventListener('load', this.pendingReveal);
    this.pendingImage.addEventListener('error', this.pendingReveal);
    this.revealTimer = setTimeout(this.pendingReveal, 2500);
  };

  S.clearReveal = function (this: LegacySlideshow, keepPending: boolean) {
    if (this.revealTimer !== null) clearTimeout(this.revealTimer);
    this.revealTimer = null;
    if (this.pendingImage && this.pendingReveal) {
      this.pendingImage.removeEventListener('load', this.pendingReveal);
      this.pendingImage.removeEventListener('error', this.pendingReveal);
    }
    if (!keepPending) {
      this.pendingImage = null;
      this.pendingReveal = null;
    }
  };

  S.next = function (this: LegacySlideshow) {
    var s = this.pick();
    if (!s) return;
    if (this.current) this.history.push(this.current);
    this.render(s);
    this.restart();
  };
  S.prev = function (this: LegacySlideshow) {
    if (!this.history.length) return;
    var previous = this.history.pop();
    if (previous) this.render(previous);
    this.restart();
  };
  S.setLayout = function (this: LegacySlideshow, l: LegacyLayout) { this.o.layout = l; this.next(); };
  S.restart = function (this: LegacySlideshow) {
    var self = this;
    if (this.timer !== null) clearInterval(this.timer);
    this.timer = setInterval(function () { self.next(); }, this.o.interval);
  };
  S.start = function (this: LegacySlideshow) {
    if (!this.current) this.next();
    else if (!this.el.firstElementChild) this.render(this.current);
    else if (this.pendingReveal) this.armReveal();
    if (!this.timer) this.restart();
  };
  S.stop = function (this: LegacySlideshow) {
    if (this.timer !== null) clearInterval(this.timer);
    this.timer = null;
    this.clearReveal(true);
  };
})();
