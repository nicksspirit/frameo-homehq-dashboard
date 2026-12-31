import { scheduledMode, screensaverDelay } from './display-settings';
import { advanceIdle, startIdleClock, type IdleScheduler, type IdleState } from './core/idle';

// Core shell: router, demo clock, idle/ambient, toasts, sheets, helpers.
(function () {
  'use strict';
  var D = window.DATA;
  var App: import('./globals').LegacyDashboard = window.App = { state: D, views: {}, current: null, mode: 'day' } as import('./globals').LegacyDashboard;
  var runtimeNow = function () { return new Date(); };
  var runtimeScheduler: IdleScheduler | undefined;
  var stopIdleClock: (() => void) | null = null;
  var started = false;
  var idleState: IdleState = { elapsedSeconds: 0, page: 'home', displayMode: 'day', floatingViewOpen: false };
  var $ = App.$ = function <T extends HTMLElement = HTMLElement>(s: string, r: ParentNode = document) {
    var element = r.querySelector<T>(s);
    if (!element) throw new Error('Required dashboard element is missing: ' + s);
    return element;
  };
  App.$$ = function (s: string, r: ParentNode = document) { return Array.prototype.slice.call(r.querySelectorAll(s)) as HTMLElement[]; };

  // ------------------------------------------------------------ events
  var handlers: Record<string, Array<(value: unknown) => void>> = {};
  App.on = function <K extends keyof import('./globals').LegacyEventMap>(e: K, fn: (value: import('./globals').LegacyEventMap[K]) => void) {
    (handlers[e] = handlers[e] || []).push(fn as unknown as (value: unknown) => void);
  };
  App.off = function <K extends keyof import('./globals').LegacyEventMap>(e: K, fn: (value: import('./globals').LegacyEventMap[K]) => void) {
    handlers[e] = (handlers[e] || []).filter(function (handler) { return handler !== fn; });
  };
  App.emit = function (e: string, a?: unknown) { (handlers[e] || []).slice().forEach(function (fn) { try { fn(a); } catch (failure) { console.error('HomeHQ event handler failed:', e, failure); } }); };

  // ------------------------------------------------------------ time (demo clock)
  App.now = function () { return runtimeNow(); };
  App.configureRuntime = function (options: { now?: () => Date; idleScheduler?: IdleScheduler } = {}) {
    if (options.now) runtimeNow = options.now;
    if (options.idleScheduler) runtimeScheduler = options.idleScheduler;
    if (stopIdleClock) stopIdleClock();
    if (started) stopIdleClock = startIdleClock(tick, App.now, runtimeScheduler);
  };
  App.dayStart = function (d: Date) { var x = new Date(d); x.setHours(0, 0, 0, 0); return x; };
  App.addDays = function (d: Date, n: number) { var x = new Date(d); x.setDate(x.getDate() + n); return x; };
  App.sameDay = function (a: Date, b: Date) { return a.getFullYear() === b.getFullYear() && a.getMonth() === b.getMonth() && a.getDate() === b.getDate(); };
  App.isNight = function () { return scheduledMode(App.now()) === 'night'; };

  var DAYS = ['Sunday', 'Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday'];
  var MONTHS = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];
  var MON_SHORT = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'June', 'July', 'Aug', 'Sept', 'Oct', 'Nov', 'Dec'];
  App.fmt = {
    time: function (d: Date, ampm?: boolean) {
      var h = d.getHours(), m = d.getMinutes();
      var s = (h % 12 || 12) + ':' + (m < 10 ? '0' : '') + m;
      return ampm === false ? s : s + ' ' + (h >= 12 ? 'PM' : 'AM');
    },
    // "4 PM", "3:45 PM"
    hour: function (d: Date) {
      var h = d.getHours(), m = d.getMinutes();
      return (h % 12 || 12) + (m ? ':' + (m < 10 ? '0' : '') + m : '') + ' ' + (h >= 12 ? 'PM' : 'AM');
    },
    ampm: function (d: Date) { return d.getHours() >= 12 ? 'PM' : 'AM'; },
    range: function (a: Date, b: Date) {
      var same = App.fmt.ampm(a) === App.fmt.ampm(b);
      return (same ? App.fmt.time(a, false) : App.fmt.time(a)) + ' – ' + App.fmt.time(b);
    },
    day: function (d: Date) { return DAYS[d.getDay()]; },
    dayShort: function (d: Date) { return DAYS[d.getDay()].slice(0, 3); },
    month: function (d: Date) { return MONTHS[d.getMonth()]; },
    monthShort: function (d: Date) { return MON_SHORT[d.getMonth()]; },
    mins: function (m: number) {
      m = Math.max(0, Math.round(m));
      if (m < 60) return m + ' min';
      var h = Math.floor(m / 60), r = m % 60;
      return h + ' hr' + (r ? ' ' + r + ' min' : '');
    },
    rel: function (d: Date) {
      var t = App.dayStart(App.now()), x = App.dayStart(d), diff = Math.round((x.getTime() - t.getTime()) / 864e5);
      if (diff === 0) return 'Today';
      if (diff === 1) return 'Tomorrow';
      if (diff === -1) return 'Yesterday';
      return DAYS[d.getDay()];
    }
  };
  App.esc = function (s: string) { return String(s).replace(/[&<>"]/g, function (c) { return ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' } as Record<string, string>)[c] || c; }); };

  // ------------------------------------------------------------ icons + people
  App.icon = function (name: string, size?: number, cls?: string) {
    size = size || 24;
    return '<svg class="i ' + (cls || '') + '" width="' + size + '" height="' + size + '" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' + (window.ICONS[name] || '') + '</svg>';
  };
  App.person = function (id: string) {
    if (id === 'family' || id === 'any') return D.family;
    for (var i = 0; i < D.people.length; i++) if (D.people[i].id === id) return D.people[i];
    return D.family;
  };
  App.pstyle = function (p: string | import('./globals').LegacyPerson) {
    if (typeof p === 'string') p = App.person(p);
    return '--c:' + p.color + ';--c-rgb:' + p.rgb + ';--c-ink:' + p.ink;
  };
  App.avatar = function (p: string | import('./globals').LegacyPerson, size?: number, cls?: string) {
    if (typeof p === 'string') p = App.person(p);
    size = size || 48;
    return '<span class="avatar ' + (cls || '') + '" style="' + App.pstyle(p) + ';width:' + size + 'px;height:' + size + 'px;font-size:' + Math.round(size * 0.46) + 'px">' + (p.id === 'family' ? '★' : p.name[0]) + '</span>';
  };
  App.dots = function (ids: string[], size?: number) {
    return '<span class="dots">' + ids.map(function (id) { return '<i style="' + App.pstyle(id) + (size ? ';width:' + size + 'px;height:' + size + 'px' : '') + '"></i>'; }).join('') + '</span>';
  };

  // ------------------------------------------------------------ calendar helpers
  App.events = function () { return App.calendarEvents ? App.calendarEvents() : []; };

  // ------------------------------------------------------------ chores + weather helpers
  App.currentRoutine = function () {
    var h = App.now().getHours();
    for (var i = 0; i < D.routines.length; i++) if (h >= D.routines[i].from && h < D.routines[i].to) return D.routines[i];
    return D.routines[D.routines.length - 1] || { id: 'tasks', name: 'Tasks', range: 'Any time', from: 0, to: 24 };
  };
  App.weatherNow = function (now?: Date) {
    now = now || App.now();
    var W = D.weather, h = now.getHours();
    var rainAt = -1;
    for (var i = h; i < 24; i++) if (W.p[i] >= 50) { rainAt = i; break; }
    var summary, advice;
    if (rainAt === h) {
      var stop = h; while (stop < 24 && W.p[stop] >= 50) stop++;
      summary = 'Rain until ' + App.fmt.hour(new Date(2000, 0, 1, stop));
      advice = 'Umbrella weather';
    } else if (rainAt > -1) {
      summary = 'Rain from ' + App.fmt.hour(new Date(2000, 0, 1, rainAt));
      advice = 'Grab a rain jacket';
    } else {
      summary = W.t[h] < 12 ? 'Clear and cool' : 'Dry all day';
      advice = W.t[h] < 12 ? 'Jacket weather' : 'Light layers';
    }
    var labels: Record<string, string> = { sun: 'Sunny', moon: 'Clear', partly: 'Partly cloudy', cloud: 'Overcast', rain: 'Rain' };
    return { temp: W.t[h], cond: W.c[h], label: labels[W.c[h]], hi: W.hi, lo: W.lo, summary: summary, advice: advice, hour: h };
  };
  App.hourly = function (count: number) {
    var W = D.weather, h = App.now().getHours(), out = [];
    for (var i = 0; i < count; i++) {
      var x = (h + i) % 24;
      out.push({ h: x, t: W.t[x], c: W.c[x], p: W.p[x], label: i === 0 ? 'Now' : ((x % 12 || 12) + (x >= 12 ? 'p' : 'a')) });
    }
    return out;
  };

  // ------------------------------------------------------------ router
  App.register = function (name: string, view: import('./globals').LegacyView) { App.views[name] = view; };
  // Views are built once and kept laid out (hidden with content-visibility), so switching tabs
  // only has to paint. A view is rebuilt when its data changed ('data'/'time' events) or, for
  // time-sensitive views (minutely: true), when the minute has rolled over since it was built.
  function minuteKey() { return Math.floor(App.now().getTime() / 60000); }
  function build(name: string, opts: { rerender?: boolean } = {}) {
    var view = App.views[name];
    if (!view) return;
    view.show($('#view-' + name), opts || {});
    view._built = true; view._dirty = false; view._min = minuteKey();
  }
  App.go = function (name: string, opts: { rerender?: boolean } = {}) {
    if (!App.views[name]) name = 'home';
    if (App.current && App.current !== name) App.views[App.current]?.hide?.();
    App.$$('.view').forEach(function (v) { v.classList.toggle('is-active', v.dataset.view === name); });
    App.$$('.rail-item').forEach(function (b) { b.classList.toggle('is-active', b.dataset.go === name); });
    App.current = name;
    var view = App.views[name];
    if (!view._built || view._dirty || opts.rerender || (view.minutely && view._min !== minuteKey())) build(name, opts);
    else if (view.resume) view.resume($('#view-' + name));
    if (location.hash !== '#' + name) history.replaceState(null, '', '#' + name);
  };
  // Build a hidden view and lay it out now (cached by content-visibility; no paint happens).
  function prebuild(name: string) {
    var el = $('#view-' + name), view = App.views[name];
    if (!view) return;
    build(name);
    if (view.hide) view.hide();
    el.classList.add('is-warming');
    el.offsetHeight;
    el.classList.remove('is-warming');
  }
  // Pre-build (startup) and re-build (after data changes) hidden views in the background, one per
  // slot, so navigating to them never pays the rebuild cost.
  var refreshTimer: ReturnType<typeof setTimeout> | null = null;
  function refreshStale(delay: number) {
    if (refreshTimer !== null) clearTimeout(refreshTimer);
    refreshTimer = setTimeout(function next() {
      var name = Object.keys(App.views).filter(function (k) {
        var v = App.views[k];
        return k !== App.current && (!v._built || v._dirty);
      })[0];
      if (!name) return;
      prebuild(name);
      refreshTimer = setTimeout(next, 400);
    }, delay);
  }
  function markStale() {
    Object.keys(App.views).forEach(function (k) { if (k !== App.current) App.views[k]._dirty = true; });
    refreshStale(1500);
  }
  App.on('data', markStale);
  App.on('time', markStale);
  App.rerender = function () {
    if (App.current) App.views[App.current].show($('#view-' + App.current), { rerender: true });
  };

  // ------------------------------------------------------------ toasts (single, with undo)
  var toastTimer: ReturnType<typeof setTimeout> | null = null;
  App.toast = function (html: string, opts: { icon?: string; ms?: number; tone?: string; undo?: () => void } = {}) {
    var box = $('#toasts');
    box.innerHTML = '';
    if (toastTimer !== null) clearTimeout(toastTimer);
    var ms = opts.ms || 5000;
    var t = document.createElement('div');
    t.className = 'toast' + (opts.tone ? ' toast--' + opts.tone : '');
    t.style.setProperty('--ms', ms + 'ms');
    t.innerHTML = (opts.icon ? App.icon(opts.icon, 26) : '') + '<span class="toast-msg">' + html + '</span>' +
      (opts.undo ? '<button class="toast-undo">' + App.icon('undo', 22) + 'Undo</button>' : '');
    box.appendChild(t);
    t.classList.add('is-in');
    function kill() { t.remove(); }
    toastTimer = setTimeout(kill, ms);
    if (opts.undo) t.querySelector('.toast-undo')?.addEventListener('click', function () { if (toastTimer !== null) clearTimeout(toastTimer); opts.undo?.(); kill(); });
  };

  // ------------------------------------------------------------ sheets (modal cards)
  App.sheet = function (html: string, opts: { cls?: string; onClose?: () => void; onMount?: (root: HTMLElement, close: () => void) => void } = {}) {
    var layer = $('#sheetLayer');
    layer.innerHTML = '<div class="sheet-scrim"></div><div class="sheet ' + (opts.cls || '') + '">' +
      '<button class="sheet-x" data-close aria-label="Close">' + App.icon('x', 28) + '</button>' + html + '</div>';
    layer.classList.add('is-open');
    function close() {
      if (!layer.classList.contains('is-open')) return;
      layer.classList.remove('is-open');
      if (opts.onClose) opts.onClose();
      layer.innerHTML = '';
    }
    App.closeSheet = close;
    layer.querySelector('.sheet-scrim')?.addEventListener('click', close);
    App.$$('[data-close]', layer).forEach(function (b) { b.addEventListener('click', close); });
    var sheet = layer.querySelector<HTMLElement>('.sheet');
    if (opts.onMount && sheet) opts.onMount(sheet, close);
    return close;
  };
  App.closeSheet = function () {};

  // Stage-local coordinates for an element's center (stage may be scaled on desktop)
  App.centerOf = function (el: HTMLElement) {
    var stage = $('#stage').getBoundingClientRect(), r = el.getBoundingClientRect(), k = stage.height / 800;
    return { x: (r.left + r.width / 2 - stage.left) / k, y: (r.top + r.height / 2 - stage.top) / k };
  };

  // ------------------------------------------------------------ press-and-hold
  App.hold = function (el: HTMLElement, ms: number, cb: { enabled?: () => boolean; done: () => void; cancel?: () => void }) {
    var t: ReturnType<typeof setTimeout> | null = null;
    el.style.setProperty('--hold', ms + 'ms');
    el.addEventListener('pointerdown', function () {
      if (cb.enabled && !cb.enabled()) return;
      el.classList.add('is-holding');
      t = setTimeout(function () { t = null; el.classList.remove('is-holding'); cb.done(); }, ms);
    });
    function cancel(e: Event) {
      if (!t) return;
      clearTimeout(t); t = null;
      el.classList.remove('is-holding');
      if (cb.cancel && e.type === 'pointerup') cb.cancel();
    }
    el.addEventListener('pointerup', cancel);
    el.addEventListener('pointerleave', cancel);
    el.addEventListener('pointercancel', cancel);
  };

  // ------------------------------------------------------------ modes: day / ambient / night
  App.setMode = function (m: import('./globals').LegacyDashboard['mode']) {
    var stage = $('#stage');
    App.mode = m;
    stage.dataset.mode = m;
    App.emit('mode', m);
  };

  // ------------------------------------------------------------ idle
  App.idle = { home: 60 };
  function onIdleTick(now: Date) {
    idleState = {
      ...idleState,
      page: App.current || 'home',
      displayMode: App.mode,
      floatingViewOpen: $('#sheetLayer').classList.contains('is-open'),
    };
    var result = advanceIdle(idleState, now, {
      homeAfterSeconds: App.idle.home,
      screensaverAfterSeconds: screensaverDelay(),
      nightDashboardAfterSeconds: 20,
      isNight: now => scheduledMode(now) === 'night',
    });
    idleState = result.state;
    if (result.effect.dismissFloatingView) App.closeSheet();
    if (result.effect.page) App.go(result.effect.page);
    if (result.effect.displayMode) App.setMode(result.effect.displayMode);
  }
  App.resetIdle = function () { idleState = { ...idleState, elapsedSeconds: 0 }; };

  // ------------------------------------------------------------ stage scaling
  // Designed at 1280×800. Screens wider than 16:10 (e.g. 1920×1080 frames) widen the stage to their
  // aspect instead of pillarboxing; narrower screens letterbox as before.
  var STAGE_H = 800, STAGE_MIN_W = 1280;
  function fit() {
    var stage = $('#stage');
    var w = Math.max(STAGE_MIN_W, Math.round(STAGE_H * window.innerWidth / window.innerHeight));
    stage.style.setProperty('--stage-w', w + 'px');
    var s = Math.min(window.innerWidth / w, window.innerHeight / STAGE_H);
    stage.style.transform = Math.abs(s - 1) < 0.01 ? '' : 'scale(' + s + ')';
  }

  // ------------------------------------------------------------ clock tick
  var lastMin = -1;
  function tick(n: Date) {
    App.emit('second', n);
    if (n.getMinutes() !== lastMin) {
      lastMin = n.getMinutes();
      $('#railClock').innerHTML = '<b>' + App.fmt.time(n, false) + '</b><span>' + App.fmt.ampm(n) + '</span>';
      App.emit('minute', n);
    }
    onIdleTick(n);
  }

  // ------------------------------------------------------------ boot
  App.start = function () {
    if (started) return;
    started = true;
    fit();
    window.addEventListener('resize', fit);
    // Switch tabs the instant a finger lands (pointerdown), not on release. Keyboard "clicks"
    // (detail === 0) still work.
    $('#rail').addEventListener('pointerdown', function (e: PointerEvent) {
      var b = (e.target as Element).closest('[data-go]') as HTMLElement | null;
      if (b && e.button === 0) App.go(b.dataset.go || 'home');
    });
    $('#rail').addEventListener('click', function (e: MouseEvent) {
      var b = (e.target as Element).closest('[data-go]') as HTMLElement | null;
      if (b && e.detail === 0) App.go(b.dataset.go || 'home');
    });
    var railClock = $('#railClock');
    App.hold(railClock, 800, {
      done: function () {
        App.resetIdle();
        App.setMode(App.mode === 'nightdash' ? 'day' : 'nightdash');
      },
    });
    railClock.addEventListener('keydown', function (event: KeyboardEvent) {
      if (event.key !== 'Enter' && event.key !== ' ') return;
      event.preventDefault();
      App.resetIdle();
      App.setMode(App.mode === 'nightdash' ? 'day' : 'nightdash');
    });
    railClock.title = 'Long press to toggle Night dashboard mode';
    railClock.setAttribute('aria-label', 'Clock. Long press to toggle Night dashboard mode');

    document.addEventListener('pointerdown', App.resetIdle, true);
    window.addEventListener('hashchange', function () { App.go(location.hash.slice(1)); });
    App.go(location.hash.slice(1) || 'home');
    tick(App.now());
    stopIdleClock = startIdleClock(tick, App.now, runtimeScheduler);
    App.emit('ready');
    refreshStale(1500);
  };
})();
