// Shopping: categorized list (left) + quick-add with usuals (right).
import { PageTimers } from '../core/page-timers';

(function () {
  'use strict';
  var D = window.DATA;
  var timers = new PageTimers();
  var pendingCancel: Record<string, () => void> = {};
  var V: { el: HTMLElement | null; store: string; query: string; drawer: boolean; pending: Record<string, boolean>; flash: string | null } = {
    el: null, store: 'all', query: '', drawer: false, pending: {}, flash: null,
  };

  function root(): HTMLElement {
    if (!V.el) throw new Error('Shopping view is not mounted.');
    return V.el;
  }

  function open() { return D.groceries.filter(function (g) { return !g.done && (V.store === 'all' || g.store === V.store); }); }
  function done() { return D.groceries.filter(function (g) { return g.done && (V.store === 'all' || g.store === V.store); }); }
  function storeName(id: string | null) {
    var store = D.stores.find(function (s) { return s.id === id; });
    return store ? store.name : 'No store';
  }

  function categorize(name: string) {
    var n = name.toLowerCase();
    var hit = D.catalog.filter(function (c) { return c[0].toLowerCase() === n; })[0] ||
      D.catalog.filter(function (c) { var a = c[0].toLowerCase(); return a.indexOf(n) > -1 || n.indexOf(a) > -1; })[0] ||
      D.catalog.filter(function (c) { return n.split(/\s+/).some(function (w) { return w.length > 3 && c[0].toLowerCase().indexOf(w) > -1; }); })[0];
    return hit ? hit[1] : 'Other';
  }
  function find(name: string, isDone: boolean) {
    return D.groceries.find(function (g) { return !!g.done === isDone && g.name.toLowerCase() === name.toLowerCase(); });
  }

  function row(g: import('../globals').LegacyGrocery) {
    return '<div class="s-row' + (V.pending[g.id] ? ' is-checking' : '') + '" data-id="' + g.id + '">' +
      '<button class="s-hit" data-check="' + g.id + '">' +
      '<span class="s-box">' + App.icon('check', 22) + '</span>' +
      '<span class="s-name"><b>' + App.esc(g.name) + '</b>' + (g.note ? '<small>' + App.esc(g.note) + '</small>' : '') + '</span>' +
      (V.store === 'all' && g.store === 'costco' ? '<span class="s-store">' + App.esc(storeName(g.store)) + '</span>' : '') +
      '</button>' +
      '<div class="s-qty"><button data-qty="-1" data-id="' + g.id + '" aria-label="Less">' + App.icon('minus', 22) + '</button><span class="num">' + g.qty + '</span><button data-qty="1" data-id="' + g.id + '" aria-label="More">' + App.icon('plus', 22) + '</button></div>' +
      '</div>';
  }

  function listHTML() {
    var items = open(), order = (D.catOrder[V.store] || D.catOrder.all).concat(['Other']);
    var groups = order.map(function (cat) { return { cat: cat, items: items.filter(function (g) { return g.cat === cat; }) }; }).filter(function (x) { return x.items.length; });
    var d = done();
    return (items.length ? groups.map(function (gr) {
      return '<div class="s-cat" data-cat="' + gr.cat + '"><div class="s-cat-h"><span class="label">' + gr.cat + '</span><span class="label" data-cat-count>' + gr.items.length + '</span></div>' + gr.items.map(row).join('') + '</div>';
    }).join('') : '<div class="s-empty serif">All stocked up.<br><i>Nothing left to buy.</i></div>') +
      (d.length ? '<div class="s-drawer' + (V.drawer ? ' is-open' : '') + '">' +
        '<button class="s-drawer-h" data-drawer><span>' + App.icon('check', 22) + ' Got it <b class="num">(' + d.length + ')</b></span><span class="label">' + (V.drawer ? 'Hide' : 'Show') + '</span></button>' +
        (V.drawer ? '<div class="s-drawer-list">' + d.map(function (g) {
          return '<button class="s-got" data-revive="' + g.id + '">' + App.esc(g.name) + '<span class="label">Add back</span></button>';
        }).join('') + '<button class="btn btn--ghost s-clear" data-clear>Clear ' + d.length + ' checked items</button></div>' : '') +
        '</div>' : '');
  }

  function suggestHTML() {
    var q = V.query.trim().toLowerCase();
    if (q) {
      var matches = D.catalog.filter(function (c) { return c[0].toLowerCase().indexOf(q) === 0; })
        .concat(D.catalog.filter(function (c) { var i = c[0].toLowerCase().indexOf(q); return i > 0; })).slice(0, 5);
      var exact = matches.some(function (m) { return m[0].toLowerCase() === q; });
      return '<div class="label">Suggestions</div><div class="s-ac">' + matches.map(function (m) {
        var on = find(m[0], false);
        return '<button class="s-ac-row" data-add="' + App.esc(m[0]) + '"><b>' + App.esc(m[0]) + '</b><span class="label">' + (on ? 'On list · ×' + on.qty : m[1]) + '</span>' + App.icon('plus', 26) + '</button>';
      }).join('') + (exact ? '' : '<button class="s-ac-row s-ac-row--new" data-add="' + App.esc(V.query.trim()) + '"><b>Add “' + App.esc(V.query.trim()) + '”</b><span class="label">' + categorize(V.query) + '</span>' + App.icon('plus', 26) + '</button>') + '</div>';
    }
    return '<div class="label">Usuals · tap to add</div><div class="s-usuals">' + D.usuals.map(usualTile).join('') + '</div>';
  }
  function usualTile(name: string) {
    var on = find(name, false);
    return '<button class="s-tile' + (on ? ' is-on' : '') + '" data-add="' + App.esc(name) + '">' +
      '<b>' + App.esc(name) + '</b><span>' + (on ? App.icon('check', 16) + 'On list' + (on.qty > 1 ? ' ×' + on.qty : '') : categorize(name)) + '</span></button>';
  }

  // ---- granular updates (full list + usuals rebuild costs ~500ms on the wall tablet)
  function swap(old: Element, html: string) {
    var tmp = document.createElement('div');
    tmp.innerHTML = html;
    var parent = old.parentNode;
    var replacement = tmp.firstChild;
    if (parent && replacement) parent.replaceChild(replacement, old);
  }
  function refreshSuggestFor(g: import('../globals').LegacyGrocery) {
    if (V.query.trim()) return paintSuggest();
    var t = root().querySelector<HTMLElement>('.s-usuals [data-add="' + App.esc(g.name) + '"]');
    if (t) swap(t, usualTile(g.name));
  }
  function catCount(cat: string) {
    var c = root().querySelector<HTMLElement>('.s-cat[data-cat="' + cat + '"]');
    if (!c) return;
    var n = c.querySelectorAll('.s-row').length;
    if (!n) c.parentNode?.removeChild(c);
    else {
      var count = c.querySelector('[data-cat-count]');
      if (count) count.textContent = String(n);
    }
  }
  function inView(g: import('../globals').LegacyGrocery) { return !g.done && (V.store === 'all' || g.store === V.store); }
  function insertRow(g: import('../globals').LegacyGrocery) {
    var cat = root().querySelector<HTMLElement>('.s-cat[data-cat="' + g.cat + '"]');
    if (!inView(g)) return paintHead();
    if (!cat) return paintList();
    var tmp = document.createElement('div');
    tmp.innerHTML = row(g);
    if (tmp.firstChild) cat.appendChild(tmp.firstChild);
    catCount(g.cat);
    paintHead();
  }
  function removeRow(g: import('../globals').LegacyGrocery) {
    var r = root().querySelector<HTMLElement>('.s-list [data-id="' + g.id + '"]');
    var drawer = root().querySelector<HTMLElement>('.s-drawer');
    if (!r || !drawer || V.drawer || !open().length) return paintList();
    r.parentNode?.removeChild(r);
    catCount(g.cat);
    var count = drawer.querySelector('.num');
    if (count) count.textContent = '(' + done().length + ')';
    paintHead();
  }
  function flash(g: import('../globals').LegacyGrocery) {
    var r = root().querySelector<HTMLElement>('.s-list [data-id="' + g.id + '"]');
    if (!r) return;
    r.classList.add('is-flash');
    if (r.scrollIntoView) r.scrollIntoView({ block: 'nearest' });
    var rowElement = r;
    timers.schedule(function () { rowElement.classList.remove('is-flash'); }, 1200);
  }

  function paintList() { var l = root().querySelector<HTMLElement>('.s-list'); if (!l) return; var st = l.scrollTop; l.innerHTML = listHTML(); l.scrollTop = st; paintHead(); }
  function paintSuggest() { var target = root().querySelector<HTMLElement>('.s-suggest'); if (target) target.innerHTML = suggestHTML(); }
  function paintHead() {
    var all = D.groceries.filter(function (g) { return !g.done; });
    var count = root().querySelector<HTMLElement>('.s-count');
    var stores = root().querySelector<HTMLElement>('.s-stores');
    if (!count || !stores) return;
    count.innerHTML = '<span class="num">' + open().length + '</span> to get';
    stores.innerHTML = [['all', 'All']].concat(D.stores.map(function (s) { return [s.id, s.name]; })).map(function (s) {
      var n = s[0] === 'all' ? all.length : all.filter(function (g) { return g.store === s[0]; }).length;
      return '<button class="' + (V.store === s[0] ? 'is-on' : '') + '" data-store="' + s[0] + '" aria-pressed="' + (V.store === s[0]) + '">' + App.esc(s[1]) + ' <span class="num">' + n + '</span></button>';
    }).join('');
  }
  function render() {
    root().innerHTML = '<div class="shop">' +
      '<header class="s-head"><div><div class="label">Shared list</div><h1 class="serif">Groceries</h1></div><div class="s-count"></div><div class="seg s-stores" role="group" aria-label="Filter by store"></div></header>' +
      '<div class="s-list"></div>' +
      '<aside class="s-side">' +
      '  <div class="s-add">' +
      '    <label class="s-input-wrap">' + App.icon('plus', 30) + '<input class="s-input" placeholder="Add an item…" autocomplete="off" enterkeyhint="done"></label>' +
      '  </div>' +
      '  <div class="s-suggest"></div>' +
      '</aside></div>';
    var input = root().querySelector<HTMLInputElement>('.s-input');
    if (!input) return;
    const inputField = input;
    inputField.value = V.query;
    inputField.addEventListener('input', function () { V.query = inputField.value; paintSuggest(); });
    inputField.addEventListener('keydown', function (e: KeyboardEvent) { if (e.key === 'Enter' && inputField.value.trim()) { add(inputField.value); } });
    paintList(); paintSuggest();
  }

  function add(name: string) {
    name = name.trim();
    var g = find(name, false), msg;
    if (g) {
      g.qty++;
      msg = 'Already on the list · now ×' + g.qty + ' ' + g.name;
      var q = root().querySelector<HTMLElement>('.s-list [data-id="' + g.id + '"] .s-qty .num');
      if (q) q.textContent = String(g.qty);
    } else if ((g = find(name, true))) {
      g.done = false; g.qty = 1;
      msg = 'Added back ' + g.name;
      paintList();
    } else {
      var cat = D.catalog.filter(function (c) { return c[0].toLowerCase() === name.toLowerCase(); })[0];
      var defaultStore = D.stores[0];
      g = { id: D._gid(), name: cat ? cat[0] : name.charAt(0).toUpperCase() + name.slice(1), cat: categorize(name), qty: 1, store: V.store === 'all' ? (defaultStore ? defaultStore.id : null) : V.store, done: false, note: '' };
      D.groceries.push(g);
      msg = 'Added ' + g.name + ' to ' + g.cat;
      insertRow(g);
    }
    var hadQuery = !!V.query.trim();
    V.query = '';
    var input = root().querySelector<HTMLInputElement>('.s-input');
    if (input) input.value = '';
    if (hadQuery) paintSuggest(); else refreshSuggestFor(g);
    flash(g);
    App.emit('data');
    App.toast(msg, { icon: 'cart', ms: 3000 });
  }

  function check(g: import('../globals').LegacyGrocery) {
    V.pending[g.id] = true;
    var rowEl = root().querySelector<HTMLElement>('[data-id="' + g.id + '"]');
    if (!rowEl) return;
    rowEl.classList.add('is-checking');
    pendingCancel[g.id] = timers.schedule(function () {
      delete pendingCancel[g.id];
      if (!V.pending[g.id]) return;
      delete V.pending[g.id];
      g.done = true;
      removeRow(g);
      refreshSuggestFor(g);
      App.emit('data');
    }, 1200);
    App.toast(g.name + ' checked off', {
      icon: 'check',
      undo: function () {
        var wasDone = g.done;
        pendingCancel[g.id]?.();
        delete pendingCancel[g.id];
        delete V.pending[g.id];
        g.done = false;
        if (wasDone) paintList();
        else { var r = root().querySelector<HTMLElement>('.s-list [data-id="' + g.id + '"]'); if (r) r.classList.remove('is-checking'); }
        refreshSuggestFor(g);
        App.emit('data');
      }
    });
  }

  function onClick(e: MouseEvent) {
    var t: HTMLElement | null;
    var target = e.target instanceof Element ? e.target : null;
    if (!target) return;
    if ((t = target.closest<HTMLElement>('[data-check]'))) {
      var g = D.groceries.find(function (x) { return x.id === t?.dataset.check; });
      if (g && !V.pending[g.id]) check(g);
      else if (g) { delete V.pending[g.id]; (t.parentElement)?.classList.remove('is-checking'); }
      return;
    }
    if ((t = target.closest<HTMLElement>('[data-qty]'))) {
      var q = D.groceries.find(function (x) { return x.id === t?.dataset.id; });
      if (!q) return;
      q.qty = Math.max(1, q.qty + Number(t.dataset.qty || 0));
      var quantity = t.parentElement?.querySelector('.num');
      if (quantity) quantity.textContent = String(q.qty);
      refreshSuggestFor(q);
      return;
    }
    if ((t = target.closest<HTMLElement>('[data-add]'))) return add(t.dataset.add || '');
    if ((t = target.closest<HTMLElement>('[data-store]'))) {
      V.store = t.dataset.store || 'all';
      paintList();
      root().querySelector<HTMLElement>('[data-store="' + V.store + '"]')?.focus();
      return;
    }
    if ((t = target.closest<HTMLElement>('[data-drawer]'))) { V.drawer = !V.drawer; return paintList(); }
    if ((t = target.closest<HTMLElement>('[data-revive]'))) {
      var r = D.groceries.find(function (x) { return x.id === t?.dataset.revive; });
      if (!r) return;
      r.done = false; paintList(); paintSuggest(); App.emit('data');
      return App.toast('Added back ' + r.name, { icon: 'cart', ms: 2500 });
    }
    if ((t = target.closest<HTMLElement>('[data-clear]'))) {
      var gone = done();
      D.groceries = D.groceries.filter(function (x) { return gone.indexOf(x) < 0; });
      V.drawer = false;
      paintList();
      App.toast('Cleared ' + gone.length + ' items', {
        icon: 'check', undo: function () { D.groceries = D.groceries.concat(gone); paintList(); }
      });
    }
  }

  App.register('shopping', {
    show: function (el) {
      if (!V.el) { V.el = el; el.addEventListener('click', onClick); }
      if (V.store !== 'all' && !D.stores.some(function (s) { return s.id === V.store; })) V.store = 'all';
      timers.resume();
      render();
    },
    resume: function () { timers.resume(); },
    hide: function () { timers.pause(); },
  });
})();
