import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { existsSync } from 'node:fs';
import { mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import { extname, join, normalize } from 'node:path';
import test from 'node:test';

const SESSION = 'clock-weather-ui-session';
const NOW = Date.UTC(2026, 11, 30, 15, 0, 0);
const HOUR = 3_600_000;
const PORT = 8765;
const ORIGIN = `http://127.0.0.1:${PORT}`;
const DIST = process.env.HOMEHQ_DASHBOARD_DIST;
const CHROME = process.env.CHROME_PATH;

const weatherTimes = Array.from({ length: 12 }, (_, index) => NOW + index * HOUR);
const conditionCodes = [0, 1, 2, 3, 61, 63, 80, 2, 1, 0, 3, 1];

function availableWeather(overrides = {}) {
  return {
    status: 'available',
    location: {
      label: 'Philadelphia, Pennsylvania',
      source: 'automatic',
      latitude: 39.9526,
      longitude: -75.1652,
      timezone: 'America/New_York',
    },
    current: {
      temperature: 68,
      conditionCode: 1,
      isDay: true,
      windSpeed: 8.4,
      precipitation: 0.02,
    },
    hourly: weatherTimes.map((time, index) => ({
      time,
      temperature: 68 + index,
      conditionCode: conditionCodes[index],
      precipitationProbability: index * 5,
    })),
    lastSuccess: NOW,
    failureCategory: null,
    diagnostics: null,
    temperatureUnit: 'fahrenheit',
    clock: { warning: false, category: null, lastChecked: NOW, detail: '' },
    ...overrides,
  };
}

function unavailableWeather(overrides = {}) {
  return {
    ...availableWeather(),
    status: 'unavailable',
    current: null,
    hourly: [],
    lastSuccess: NOW - 2 * HOUR,
    failureCategory: 'weather-service',
    diagnostics: 'Open-Meteo returned HTTP 503.',
    ...overrides,
  };
}

function calendarPayload(events = []) {
  return {
    configured: true,
    loading: false,
    revision: 1,
    events,
    range: '',
  };
}

function photoPayload(photos = []) {
  return { photos, loading: false };
}

function json(response, status, value) {
  const body = JSON.stringify(value);
  response.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Content-Length': Buffer.byteLength(body),
    'Cache-Control': 'no-store',
  });
  response.end(body);
}

function safeAssetPath(pathname) {
  const relative = pathname === '/' ? 'index.html' : pathname.replace(/^\/+/, '');
  const resolved = normalize(join(DIST, relative));
  return resolved.startsWith(normalize(DIST + '/')) ? resolved : null;
}

async function startFixture({ emptyLists = false } = {}) {
  const calls = [];
  let mode = 'available';
  let weather = availableWeather();
  let calendarEvents = [];
  let photoRecords = [];
  let uploadSession = null;
  let uploadSequence = 0;
  let uploadRevision = 0;
  let holdUploadStarts = false;
  const pendingUploadStarts = [];
  let holdPhotoLoad = false;
  const pendingPhotoResponses = [];
  const slowPhotoResponses = [];
  let brightness = 65;
  let placesError = null;
  let unitFailure = false;
  let holdUnitResponse = false;
  const pendingUnitResponses = [];
  let holdWeatherReads = false;
  const pendingWeatherResponses = [];
  let weatherReadsCompleted = 0;
  let listFailure = false;
  let deleteFailure = false;
  let holdTodoReads = false;
  const pendingTodoReads = [];
  let holdTodoMutations = false;
  const pendingTodoMutations = [];
  let holdShoppingReads = false;
  const pendingShoppingReads = [];
  let nextTodoId = 3;
  let nextCatalogId = 5;
  let nextStoreId = 3;
  let nextUsualId = 3;
  let todoTasks = [
    { id: 'todo-overdue', title: 'Bring in the bins', date: '2026-12-28', createdDate: '2026-12-28', createdAt: Date.UTC(2026, 11, 28, 8), completedDate: null, completedAt: null },
    { id: 'todo-today', title: 'Call the dentist', date: '2026-12-30', createdDate: '2026-12-30', createdAt: Date.UTC(2026, 11, 30, 9), completedDate: null, completedAt: null },
    { id: 'todo-completed', title: 'Water the herbs', date: '2026-12-29', createdDate: '2026-12-29', createdAt: Date.UTC(2026, 11, 29, 8), completedDate: '2026-12-30', completedAt: Date.UTC(2026, 11, 30, 10) },
  ];
  let shoppingStores = [
    { id: 'store-grocer', name: 'FreshCo' },
    { id: 'store-whole-foods', name: 'Whole Foods' },
  ];
  let shoppingCatalog = [
    { id: 'catalog-bananas', name: 'Bananas', category: 'Produce' },
    { id: 'catalog-milk', name: 'Milk', category: 'Dairy & Eggs' },
    { id: 'catalog-croissants', name: 'Croissants', category: 'Bakery' },
    { id: 'catalog-eggs', name: 'Eggs', category: 'Dairy & Eggs' },
  ];
  let shoppingItems = [
    { id: 'catalog-bananas', name: 'Bananas', category: 'Produce', quantity: 2, storeId: 'store-grocer' },
    { id: 'catalog-milk', name: 'Milk', category: 'Dairy & Eggs', quantity: 1, storeId: null },
  ];
  let shoppingUsuals = [
    { id: 'usual-eggs', name: 'Eggs', category: 'Dairy & Eggs', preferredStoreId: 'store-grocer' },
    { id: 'usual-milk', name: 'Milk', category: 'Dairy & Eggs', preferredStoreId: null },
  ];
  if (emptyLists) {
    todoTasks = [];
    shoppingStores = [];
    shoppingCatalog = [];
    shoppingItems = [];
    shoppingUsuals = [];
  }

  function shoppingSnapshot() {
    const active = new Set(shoppingItems.map(item => item.id));
    return structuredClone({
      items: shoppingItems,
      recyclable: shoppingCatalog.filter(item => !active.has(item.id)),
      stores: shoppingStores,
      usuals: shoppingUsuals,
    });
  }

  function todoChecklist(selectedDate, today) {
    const visible = todoTasks.filter(task => task.date <= selectedDate);
    const active = visible.filter(task => !task.completedDate).map(task => ({
      ...task,
      overdue: task.date < today,
      overdueDays: task.date < today ? Math.floor((Date.parse(`${today}T00:00:00Z`) - Date.parse(`${task.date}T00:00:00Z`)) / 86400000) : 0,
    }));
    const completed = visible.filter(task => task.completedDate && task.completedDate <= today
      && task.completedDate.slice(0, 7) === today.slice(0, 7)).map(task => ({ ...task, overdue: false, overdueDays: 0 }));
    return { selectedDate, active, completed };
  }

  function listJson(response, status, body) { json(response, status, body); }

  const server = createServer(async (request, response) => {
    const url = new URL(request.url, ORIGIN);
    if (request.method === 'GET' && url.pathname === '/__clock_weather_fixture__') {
      response.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
      response.end('<!doctype html><html><body>Fixture route is reserved.</body></html>');
      return;
    }
    if (request.method === 'GET' && url.pathname === '/slow.svg') {
      slowPhotoResponses.push(() => {
        const body = '<svg xmlns="http://www.w3.org/2000/svg" width="160" height="90"><rect width="160" height="90" fill="#345446"/></svg>';
        response.writeHead(200, { 'Content-Type': 'image/svg+xml', 'Content-Length': Buffer.byteLength(body) });
        response.end(body);
      });
      return;
    }
    if (url.pathname.startsWith('/api/')) {
      assert.equal(request.headers['x-home-hq-session'], SESSION);
      calls.push({
        method: request.method,
        path: url.pathname,
        search: url.search,
        session: request.headers['x-home-hq-session'],
      });
      if (url.pathname.startsWith('/api/todo')) {
        if (listFailure) { listJson(response, 503, { error: 'storage_failure' }); return; }
        if (url.pathname === '/api/todo' && request.method === 'GET') {
          const date = url.searchParams.get('date');
          const today = url.searchParams.get('today');
          const send = () => listJson(response, 200, todoChecklist(date, today));
          if (holdTodoReads) pendingTodoReads.push({ date, send });
          else send();
          return;
        }
        if (url.pathname === '/api/todo' && request.method === 'POST') {
          const title = url.searchParams.get('title')?.trim() ?? '';
          if (!title || title.length > 200) { listJson(response, 400, { error: 'invalid_title' }); return; }
          const send = () => {
            const task = {
              id: `todo-${nextTodoId++}`, title,
              date: url.searchParams.get('date'), createdDate: url.searchParams.get('createdDate'),
              createdAt: Number(url.searchParams.get('createdAt')), completedDate: null, completedAt: null,
            };
            todoTasks.push(task);
            listJson(response, 200, { task });
          };
          if (holdTodoMutations) pendingTodoMutations.push(send);
          else send();
          return;
        }
        if (url.pathname === '/api/todo/complete' && request.method === 'POST') {
          const task = todoTasks.find(item => item.id === url.searchParams.get('id'));
          if (!task) { listJson(response, 404, { error: 'not_found' }); return; }
          if (task.completedDate) { listJson(response, 409, { error: 'already_completed' }); return; }
          task.completedDate = url.searchParams.get('completedDate');
          task.completedAt = Number(url.searchParams.get('completedAt'));
          listJson(response, 200, { task });
          return;
        }
        if (url.pathname === '/api/todo/delete' && request.method === 'POST') {
          if (deleteFailure) { listJson(response, 503, { error: 'storage_failure' }); return; }
          const index = todoTasks.findIndex(item => item.id === url.searchParams.get('id'));
          if (index < 0) { listJson(response, 404, { error: 'not_found' }); return; }
          const [task] = todoTasks.splice(index, 1);
          listJson(response, 200, { deleted: true, id: task.id });
          return;
        }
      }
      if (url.pathname.startsWith('/api/shopping')) {
        if (listFailure) { listJson(response, 503, { error: 'storage_failure' }); return; }
        const path = url.pathname;
        const id = url.searchParams.get('id');
        const name = url.searchParams.get('name')?.trim();
        const category = url.searchParams.get('category')?.trim();
        const storeId = url.searchParams.get('storeId') || null;
        if (path === '/api/shopping' && request.method === 'GET') {
          const snapshot = shoppingSnapshot();
          if (holdShoppingReads) pendingShoppingReads.push(() => listJson(response, 200, snapshot));
          else listJson(response, 200, snapshot);
          return;
        }
        if (path === '/api/shopping/items' && request.method === 'POST') {
          const quantity = Number(url.searchParams.get('quantity') || 1);
          if (!name || !category || quantity < 1 || quantity > 999) { listJson(response, 400, { error: 'invalid_quantity' }); return; }
          if (storeId && !shoppingStores.some(store => store.id === storeId)) { listJson(response, 404, { error: 'store_not_found' }); return; }
          let catalogItem = shoppingCatalog.find(item => item.name.toLocaleLowerCase() === name.toLocaleLowerCase() && item.category === category);
          if (!catalogItem) {
            catalogItem = { id: `catalog-${nextCatalogId++}`, name, category };
            shoppingCatalog.push(catalogItem);
          }
          const current = shoppingItems.find(item => item.id === catalogItem.id);
          if (current) {
            if (current.quantity + quantity > 999) { listJson(response, 400, { error: 'invalid_quantity' }); return; }
            current.quantity += quantity;
          } else shoppingItems.push({ ...catalogItem, quantity, storeId });
          listJson(response, 200, shoppingSnapshot()); return;
        }
        if (path === '/api/shopping/items/catalog' && request.method === 'POST') {
          const catalogItem = shoppingCatalog.find(item => item.id === id);
          if (!catalogItem) { listJson(response, 404, { error: 'not_found' }); return; }
          const current = shoppingItems.find(item => item.id === id);
          const quantity = Number(url.searchParams.get('quantity') || 1);
          if (current) current.quantity = Math.min(999, current.quantity + quantity);
          else shoppingItems.push({ ...catalogItem, quantity, storeId });
          listJson(response, 200, shoppingSnapshot()); return;
        }
        if (path === '/api/shopping/items/quantity' && request.method === 'POST') {
          const item = shoppingItems.find(value => value.id === id);
          const quantity = Number(url.searchParams.get('quantity'));
          if (!item) { listJson(response, 404, { error: 'not_found' }); return; }
          if (quantity < 1 || quantity > 999) { listJson(response, 400, { error: 'invalid_quantity' }); return; }
          item.quantity = quantity;
          listJson(response, 200, shoppingSnapshot()); return;
        }
        if (path === '/api/shopping/items/check' && request.method === 'POST') {
          const index = shoppingItems.findIndex(item => item.id === id);
          if (index < 0) { listJson(response, 404, { error: 'not_found' }); return; }
          shoppingItems.splice(index, 1);
          listJson(response, 200, shoppingSnapshot()); return;
        }
        if (path === '/api/shopping/clear' && request.method === 'POST') { shoppingItems = []; listJson(response, 200, shoppingSnapshot()); return; }
        if (path === '/api/shopping/stores' && request.method === 'POST') {
          if (!name) { listJson(response, 400, { error: 'invalid_name' }); return; }
          const store = { id: `store-${nextStoreId++}`, name };
          shoppingStores.push(store); listJson(response, 200, shoppingSnapshot()); return;
        }
        if (path === '/api/shopping/stores/rename' && request.method === 'POST') {
          const store = shoppingStores.find(value => value.id === id);
          if (!store) { listJson(response, 404, { error: 'not_found' }); return; }
          store.name = name; listJson(response, 200, shoppingSnapshot()); return;
        }
        if (path === '/api/shopping/stores/remove' && request.method === 'POST') {
          if (!shoppingStores.some(value => value.id === id)) { listJson(response, 404, { error: 'not_found' }); return; }
          shoppingStores = shoppingStores.filter(value => value.id !== id);
          shoppingItems = shoppingItems.map(item => item.storeId === id ? { ...item, storeId: null } : item);
          shoppingUsuals = shoppingUsuals.map(usual => usual.preferredStoreId === id ? { ...usual, preferredStoreId: null } : usual);
          listJson(response, 200, shoppingSnapshot()); return;
        }
        if (path === '/api/shopping/usuals' && request.method === 'POST') {
          if (!name || !category) { listJson(response, 400, { error: 'invalid_name' }); return; }
          const usual = { id: `usual-${nextUsualId++}`, name, category, preferredStoreId: url.searchParams.get('preferredStoreId') || null };
          shoppingUsuals.push(usual); listJson(response, 200, shoppingSnapshot()); return;
        }
        if (path === '/api/shopping/usuals/update' && request.method === 'POST') {
          const usual = shoppingUsuals.find(value => value.id === id);
          if (!usual) { listJson(response, 404, { error: 'not_found' }); return; }
          Object.assign(usual, { name, category, preferredStoreId: url.searchParams.get('preferredStoreId') || null });
          listJson(response, 200, shoppingSnapshot()); return;
        }
        if (path === '/api/shopping/usuals/remove' && request.method === 'POST') {
          if (!shoppingUsuals.some(value => value.id === id)) { listJson(response, 404, { error: 'not_found' }); return; }
          shoppingUsuals = shoppingUsuals.filter(value => value.id !== id); listJson(response, 200, shoppingSnapshot()); return;
        }
        if (path === '/api/shopping/usuals/add' && request.method === 'POST') {
          const usual = shoppingUsuals.find(value => value.id === id);
          if (!usual) { listJson(response, 404, { error: 'not_found' }); return; }
          const current = shoppingItems.find(value => value.name.toLocaleLowerCase() === usual.name.toLocaleLowerCase());
          if (current) current.quantity += 1;
          else {
            let catalogItem = shoppingCatalog.find(item => item.name.toLocaleLowerCase() === usual.name.toLocaleLowerCase());
            if (!catalogItem) { catalogItem = { id: `catalog-${nextCatalogId++}`, name: usual.name, category: usual.category }; shoppingCatalog.push(catalogItem); }
            shoppingItems.push({ ...catalogItem, quantity: 1, storeId: usual.preferredStoreId });
          }
          listJson(response, 200, shoppingSnapshot()); return;
        }
      }
      if (url.pathname === '/api/calendar' && request.method === 'GET') {
        json(response, 200, calendarPayload(calendarEvents));
        return;
      }
      if (url.pathname === '/api/photos/upload-session') {
        const complete = () => {
          if (request.method === 'POST') {
            const sessionId = `upload-${++uploadSequence}`;
            uploadSession = { sessionId, url: `http://192.168.1.10:8766/upload?token=${sessionId}` };
          } else if (request.method === 'DELETE' && url.searchParams.get('sessionId') === uploadSession?.sessionId) {
            uploadSession = null;
          }
          json(response, 200, { active: Boolean(uploadSession), ...uploadSession, remainingSeconds: uploadSession ? 600 : 0, revision: uploadRevision });
        };
        if (request.method === 'POST' && holdUploadStarts) pendingUploadStarts.push(complete);
        else complete();
        return;
      }
      if (url.pathname === '/api/photos' && request.method === 'GET') {
        if (holdPhotoLoad) {
          pendingPhotoResponses.push(() => json(response, 200, photoPayload(photoRecords)));
          return;
        }
        json(response, 200, photoPayload(photoRecords));
        return;
      }
      if (url.pathname === '/api/photos/delete' && request.method === 'POST') {
        const index = photoRecords.findIndex(photo => photo.id === url.searchParams.get('id'));
        if (index < 0) json(response, 200, { actionError: 'Photo not found.' });
        else {
          photoRecords.splice(index, 1);
          json(response, 200, photoPayload(photoRecords));
        }
        return;
      }
      if (url.pathname === '/api/photos/favourite' && request.method === 'POST') {
        const photo = photoRecords.find(record => record.id === url.searchParams.get('id'));
        if (!photo) json(response, 200, { actionError: 'Photo not found.' });
        else {
          photo.fav = url.searchParams.get('value') === '1';
          json(response, 200, photoPayload(photoRecords));
        }
        return;
      }
      if (url.pathname === '/api/settings/brightness' && request.method === 'GET') {
        json(response, 200, { brightness });
        return;
      }
      if (url.pathname === '/api/settings/action' && request.method === 'POST') {
        if (url.searchParams.get('action') === 'brightness') brightness = Number(url.searchParams.get('level'));
        json(response, 200, {});
        return;
      }
      if (url.pathname === '/api/weather' && request.method === 'GET') {
        const status = mode === 'error' ? 503 : 200;
        const payload = mode === 'error' ? { error: 'Weather unavailable' } : structuredClone(weather);
        if (holdWeatherReads) pendingWeatherResponses.push(() => {
          response.once('finish', () => { weatherReadsCompleted++; });
          json(response, status, payload);
        });
        else json(response, status, payload);
        return;
      }
      if (url.pathname === '/api/weather/refresh' && request.method === 'POST') {
        json(response, mode === 'error' ? 503 : 200, mode === 'error' ? { error: 'Weather unavailable' } : weather);
        return;
      }
      if (url.pathname === '/api/weather/unit' && request.method === 'POST') {
        if (unitFailure) {
          json(response, 503, { error: 'Temperature Unit could not be saved.' });
          return;
        }
        const saveUnit = () => {
          const unit = url.searchParams.get('value');
          const convert = value => unit === 'celsius' ? (value - 32) * 5 / 9 : value;
          weather = {
            ...weather,
            temperatureUnit: unit,
            current: weather.current ? { ...weather.current, temperature: convert(weather.current.temperature) } : null,
            hourly: weather.hourly.map(hour => ({ ...hour, temperature: convert(hour.temperature) })),
          };
          json(response, 200, weather);
        };
        if (holdUnitResponse) pendingUnitResponses.push(saveUnit);
        else saveUnit();
        return;
      }
      if (url.pathname === '/api/weather/location/automatic' && request.method === 'POST') {
        weather = availableWeather({ location: { ...availableWeather().location, label: 'Automatic location' } });
        json(response, 200, weather);
        return;
      }
      if (url.pathname === '/api/weather/places' && request.method === 'GET') {
        json(response, 200, placesError
          ? { places: [], error: placesError }
          : [{ id: 'place-1', label: 'Portland, Oregon', detail: 'United States' }]);
        return;
      }
      if (url.pathname === '/api/weather/location/select' && request.method === 'POST') {
        weather = availableWeather({ location: { ...availableWeather().location, label: 'Portland, Oregon', source: 'manual' } });
        json(response, 200, weather);
        return;
      }
      json(response, 404, { error: 'Unknown fixture API' });
      return;
    }
    if (request.method !== 'GET') {
      response.writeHead(405);
      response.end();
      return;
    }
    const path = safeAssetPath(url.pathname);
    if (!path || !existsSync(path)) {
      response.writeHead(404);
      response.end();
      return;
    }
    const body = await readFile(path);
    const mime = {
      '.html': 'text/html; charset=utf-8',
      '.js': 'text/javascript; charset=utf-8',
      '.css': 'text/css; charset=utf-8',
      '.json': 'application/json; charset=utf-8',
      '.webmanifest': 'application/manifest+json; charset=utf-8',
      '.png': 'image/png',
      '.woff2': 'font/woff2',
    }[extname(path)] || 'application/octet-stream';
    response.writeHead(200, { 'Content-Type': mime, 'Content-Length': body.length });
    response.end(body);
  });

  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(0, '127.0.0.1', resolve);
  });

  return {
    port: server.address().port,
    calls,
    setListFailure(value) { listFailure = value; },
    holdTodoReads(value) { holdTodoReads = value; },
    releaseTodoReads(date) {
      for (let index = pendingTodoReads.length - 1; index >= 0; index--) {
        if (pendingTodoReads[index].date !== date) continue;
        pendingTodoReads.splice(index, 1)[0].send();
      }
    },
    holdTodoMutations(value) { holdTodoMutations = value; },
    releaseTodoMutations() {
      holdTodoMutations = false;
      while (pendingTodoMutations.length) pendingTodoMutations.shift()();
    },
    setDeleteFailure(value) { deleteFailure = value; },
    holdShoppingReads(value) { holdShoppingReads = value; },
    releaseShoppingReads() {
      holdShoppingReads = false;
      while (pendingShoppingReads.length) pendingShoppingReads.shift()();
    },
    listState() { return structuredClone({ todoTasks, shopping: shoppingSnapshot() }); },
    setListState({ tasks, items, stores: nextStores = shoppingStores, catalog: nextCatalog = shoppingCatalog, usuals: nextUsuals = shoppingUsuals }) {
      if (tasks) todoTasks = structuredClone(tasks);
      if (items) shoppingItems = structuredClone(items);
      shoppingStores = structuredClone(nextStores);
      shoppingCatalog = structuredClone(nextCatalog);
      shoppingUsuals = structuredClone(nextUsuals);
    },
    setMode(value) { mode = value; },
    setUnitFailure(value) { unitFailure = value; },
    holdUnitResponse(value) { holdUnitResponse = value; },
    releaseUnitResponse() { holdUnitResponse = false; while (pendingUnitResponses.length) pendingUnitResponses.shift()(); },
    setPlacesError(value) { placesError = value; },
    setWeather(value) { weather = value; },
    holdWeatherReads(value) { holdWeatherReads = value; },
    releaseWeatherReads() { holdWeatherReads = false; while (pendingWeatherResponses.length) pendingWeatherResponses.shift()(); },
    get weatherReadsCompleted() { return weatherReadsCompleted; },
    setCalendarEvents(value) { calendarEvents = value; },
    setPhotos(value) { photoRecords = value; },
    setUploadRevision(value) { uploadRevision = value; },
    holdUploadStarts(value) { holdUploadStarts = value; },
    releaseUploadStarts() {
      holdUploadStarts = false;
      while (pendingUploadStarts.length) pendingUploadStarts.shift()();
    },
    holdPhotoLoad(value) { holdPhotoLoad = value; },
    releasePhotoLoad() { holdPhotoLoad = false; while (pendingPhotoResponses.length) pendingPhotoResponses.shift()(); },
    get slowPhotoCount() { return slowPhotoResponses.length; },
    releaseSlowPhotos() { while (slowPhotoResponses.length) slowPhotoResponses.shift()(); },
    async stop() {
      await new Promise(resolve => { server.close(resolve); server.closeAllConnections?.(); });
    },
  };
}

async function waitForFixtureCall(fixture, predicate, timeout = 8000) {
  const deadline = Date.now() + timeout;
  while (Date.now() < deadline) {
    const call = fixture.calls.find(predicate);
    if (call) return call;
    await new Promise(resolve => setTimeout(resolve, 40));
  }
  throw new Error('Timed out waiting for the expected fixture request.');
}

async function waitForFixtureCondition(check, timeout = 8000) {
  const deadline = Date.now() + timeout;
  while (Date.now() < deadline) {
    if (check()) return;
    await new Promise(resolve => setTimeout(resolve, 20));
  }
  throw new Error('Timed out waiting for the fixture state.');
}

function bootScript({ autoSession = true } = {}) {
  return `
    window.homeHQFixtureAutoSession = ${JSON.stringify(autoSession)};
    if (window.homeHQFixtureAutoSession) {
      window.homeHQCalendarSession = ${JSON.stringify(SESSION)};
      window.addEventListener('load', () => {
        window.dispatchEvent(new Event('homehq-calendar-ready'));
      });
    }
    window.homeHQDocumentStarted = (window.homeHQDocumentStarted || 0) + 1;
  `;
}

class Browser {
  static async launch(fixturePort) {
    assert.ok(DIST, 'HOMEHQ_DASHBOARD_DIST must point to a built dashboard');
    assert.ok(CHROME, 'CHROME_PATH must point to Chrome or Chromium');
    const profile = await mkdtemp(join(tmpdir(), 'homehq-weather-ui-'));
    const child = spawn(CHROME, [
      '--headless=new',
      '--no-sandbox',
      '--disable-background-networking',
      '--disable-component-update',
      '--disable-default-apps',
      '--disable-dev-shm-usage',
      '--disable-gpu',
      '--disable-sync',
      `--host-resolver-rules=MAP 127.0.0.1:${PORT} 127.0.0.1:${fixturePort}`,
      '--no-first-run',
      '--no-default-browser-check',
      '--remote-debugging-port=0',
      `--user-data-dir=${profile}`,
      'about:blank',
    ], { stdio: ['ignore', 'ignore', 'pipe'] });
    try {
      const endpoint = await readDebugEndpoint(child, profile);
      return new Browser(child, profile, endpoint);
    } catch (failure) {
      child.kill('SIGKILL');
      await rm(profile, { recursive: true, force: true, maxRetries: 10, retryDelay: 200 });
      throw failure;
    }
  }

  constructor(child, profile, endpoint) {
    this.child = child;
    this.profile = profile;
    this.endpoint = endpoint;
    this.socket = null;
    this.nextId = 0;
    this.pending = new Map();
    this.problems = [];
  }

  async open(url = ORIGIN + '/', options = {}) {
    const target = await (await fetch(`${this.endpoint}/json/new?${encodeURIComponent('about:blank')}`, { method: 'PUT' })).json();
    this.socket = new WebSocket(target.webSocketDebuggerUrl);
    await new Promise((resolve, reject) => {
      this.socket.onopen = resolve;
      this.socket.onerror = reject;
    });
    this.socket.onmessage = message => this.receive(JSON.parse(message.data));
    await this.send('Runtime.enable');
    await this.send('Page.enable');
    const script = await this.send('Page.addScriptToEvaluateOnNewDocument', { source: bootScript(options) });
    this.bootScriptId = script.result?.identifier;
    await this.send('Emulation.setDeviceMetricsOverride', {
      width: 1280, height: 800, deviceScaleFactor: 1, mobile: false,
    });
    const reply = await this.send('Page.navigate', { url });
    if (reply.error || reply.result?.errorText) throw new Error('Dashboard navigation failed');
    if (url.endsWith('/tests/primitives-test.html')) {
      await this.waitFor("document.readyState === 'complete' && Boolean(document.querySelector('[data-testid=selected-view]'))", 15000);
    } else {
      await this.waitFor("document.readyState === 'complete' && Boolean(document.querySelector('#stage'))", 15000);
    }
  }

  receive(message) {
    if (message.id && this.pending.has(message.id)) {
      const callback = this.pending.get(message.id);
      this.pending.delete(message.id);
      callback(message);
      return;
    }
    if (message.method === 'Runtime.exceptionThrown') {
      this.problems.push(message.params.exceptionDetails.exception?.description || message.params.exceptionDetails.text);
    }
    if (message.method === 'Runtime.consoleAPICalled' && message.params.type === 'error') {
      this.problems.push(message.params.args.map(arg => arg.value || arg.description || '').join(' '));
    }
  }

  send(method, params = {}) {
    return new Promise((resolve, reject) => {
      const id = ++this.nextId;
      const timer = setTimeout(() => {
        this.pending.delete(id);
        reject(new Error(`Chrome did not answer ${method}`));
      }, 10000);
      this.pending.set(id, message => {
        clearTimeout(timer);
        resolve(message);
      });
      this.socket.send(JSON.stringify({ id, method, params }));
    });
  }

  async evaluate(expression) {
    const reply = await this.send('Runtime.evaluate', {
      expression,
      awaitPromise: true,
      returnByValue: true,
    });
    const details = reply.result?.exceptionDetails;
    if (details) throw new Error(details.exception?.description || details.text);
    return reply.result?.result?.value;
  }

  async waitFor(expression, timeout = 8000) {
    const deadline = Date.now() + timeout;
    while (Date.now() < deadline) {
      if (await this.evaluate(`Boolean(${expression})`)) return;
      await new Promise(resolve => setTimeout(resolve, 40));
    }
    throw new Error(`Timed out waiting for ${expression}`);
  }

  async clickText(text, selector = 'document') {
    const result = await this.evaluate(`(() => {
      const root = document.querySelector(${JSON.stringify(selector)});
      if (!root) return false;
      const element = [...root.querySelectorAll('button, [role="button"], a')]
        .find(node => node.textContent.trim().toLowerCase().includes(${JSON.stringify(text.toLowerCase())}));
      if (!element) return false;
      element.click();
      return true;
    })()`);
    assert.equal(result, true, `Missing clickable text: ${text}`);
  }

  async screenshot(path) {
    const reply = await this.send('Page.captureScreenshot', { format: 'png', fromSurface: true });
    await writeFile(path, Buffer.from(reply.result.data, 'base64'));
  }

  async touchSwipe(start, end) {
    await this.send('Emulation.setTouchEmulationEnabled', { enabled: true, maxTouchPoints: 1 });
    try {
      await this.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ ...start, id: 1 }] });
      for (let step = 1; step <= 8; step++) {
        const progress = step / 8;
        await this.send('Input.dispatchTouchEvent', {
          type: 'touchMove',
          touchPoints: [{
            id: 1,
            x: start.x + (end.x - start.x) * progress,
            y: start.y + (end.y - start.y) * progress,
          }],
        });
      }
      await this.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] });
    } finally {
      await this.send('Emulation.setTouchEmulationEnabled', { enabled: false, maxTouchPoints: 0 });
    }
  }

  async close() {
    if (this.child.exitCode == null && this.child.signalCode == null) {
      const exited = new Promise(resolve => this.child.once('exit', resolve));
      try { this.socket?.send(JSON.stringify({ id: ++this.nextId, method: 'Browser.close' })); } catch {}
      let timer;
      await Promise.race([exited, new Promise(resolve => { timer = setTimeout(resolve, 3000); })]);
      clearTimeout(timer);
      if (this.child.exitCode == null && this.child.signalCode == null) {
        this.child.kill('SIGKILL');
        await Promise.race([exited, new Promise(resolve => { timer = setTimeout(resolve, 2000); })]);
        clearTimeout(timer);
      }
    }
    try { this.socket?.close(); } catch {}
    await rm(this.profile, { recursive: true, force: true, maxRetries: 10, retryDelay: 200 });
    assert.deepEqual(this.problems, [], 'Dashboard emitted browser errors');
  }
}

async function readDebugEndpoint(child, profile) {
  const deadline = Date.now() + 10000;
  let stderr = '';
  child.stderr.on('data', chunk => { stderr += chunk.toString(); });
  while (Date.now() < deadline) {
    if (child.exitCode != null) throw new Error(`Chrome exited before startup: ${stderr}`);
    const active = await readFile(join(profile, 'DevToolsActivePort'), 'utf8').catch(() => '');
    const [port] = active.trim().split(/\s+/);
    if (port) return `http://127.0.0.1:${port}`;
    await new Promise(resolve => setTimeout(resolve, 50));
  }
  throw new Error(`Chrome did not open the debug port: ${stderr}`);
}

async function withFixtureDashboard(fixture, check, url = ORIGIN + '/') {
  const browser = await Browser.launch(fixture.port);
  try {
    await browser.open(url);
    await check(browser);
  } finally {
    try {
      await browser.close();
    } finally {
      await fixture.stop();
    }
  }
}

async function enterAmbientThenScheduledNight(browser, onAmbient) {
  await browser.clickText('Settings', 'nav');
  await browser.evaluate(`(() => {
    for (const [id, value] of [['ambient-start', '20:00'], ['night-start', '21:00']]) {
      const input = document.querySelector('#' + id);
      input.value = value;
      input.dispatchEvent(new Event('input', { bubbles: true }));
    }
  })()`);
  await browser.clickText('Save display', '#view-settings');
  await browser.evaluate(`(() => {
    window.homeHQTestNow = new Date(2026, 11, 30, 20, 59, 0);
    window.homeHQTestIdleTick = () => window.dispatchEvent(new CustomEvent('homehq-test-clock', { detail: window.homeHQTestNow }));
    window.homeHQTestIdleTick();
  })()`);
  await browser.clickText('Today', 'nav');
  await browser.evaluate("document.querySelector('#view-home [data-testid=today-clock]').click()");
  await browser.waitFor("document.querySelector('#ambient')");
  const ambient = await browser.evaluate("document.querySelector('#ambient').textContent");
  await onAmbient?.();
  await browser.evaluate(`(() => {
    window.homeHQTestNow = new Date(2026, 11, 30, 21, 1, 0);
    window.homeHQTestIdleTick();
  })()`);
  await browser.waitFor("document.querySelector('#night')");
  return {
    ambient,
    night: await browser.evaluate("document.querySelector('#night').textContent"),
  };
}

test('shared primitives expose keyboard-safe controls and frameApi session requests', async () => {
  const fixture = await startFixture();
  const browser = await Browser.launch(fixture.port);
  try {
    await browser.open(ORIGIN + '/tests/primitives-test.html');
    await browser.waitFor("document.querySelector('[data-testid=selected-view]')?.textContent === 'today'");
    const initial = await browser.evaluate(`(() => ({
      heading: document.querySelector('h1')?.textContent,
      statusRole: document.querySelector('[role=status]')?.getAttribute('aria-live'),
      buttonHeight: getComputedStyle(document.querySelector('button')).minHeight,
    }))()`);
    assert.equal(initial.heading, 'Primitive checks');
    assert.equal(initial.statusRole, 'polite');
    assert.equal(initial.buttonHeight, '44px');
    const variantHeights = await browser.evaluate(`JSON.stringify([...document.querySelectorAll('[data-testid=button-variants] button')].map(button => getComputedStyle(button).minHeight))`);
    assert.deepEqual(JSON.parse(variantHeights), ['44px', '44px', '44px', '44px', '44px']);

    await browser.clickText('Calendar', 'main');
    await browser.waitFor("document.querySelector('[data-testid=selected-view]')?.textContent === 'calendar'");
    assert.equal(await browser.evaluate("document.querySelector('[aria-label=\\\"Choose page\\\"] button[aria-pressed=true]')?.textContent.trim()"), 'Calendar');

    await browser.evaluate(`(() => {
      const trigger = [...document.querySelectorAll('main button')].find(button => button.textContent.includes('Open details'));
      trigger.focus();
      trigger.click();
    })()`);
    await browser.waitFor("document.querySelector('dialog')?.open");
    assert.equal(await browser.evaluate("document.querySelector('dialog')?.getAttribute('aria-label')"), 'Details');
    await browser.send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
    await browser.send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
    await browser.waitFor("!document.querySelector('dialog')?.open");
    assert.equal(await browser.evaluate("document.activeElement?.textContent.trim()"), 'Open details');

    await browser.clickText('Run frame request', 'main');
    await browser.waitFor("document.querySelector('[data-testid=request-state]')?.textContent === 'available'");
    const request = fixture.calls.find(call => call.path === '/api/weather');
    assert.ok(request);
    assert.equal(request.session, SESSION);
    await browser.clickText('Delete missing photo', 'main');
    await browser.waitFor("document.querySelector('[data-testid=photo-action-error]')?.textContent === 'Photo not found.'");
  } finally {
    try { await browser.close(); }
    finally { await fixture.stop(); }
  }
});

test('retained shell uses the injected idle scheduler and clock', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.evaluate(`(() => {
      window.homeHQTestNow = new Date(${NOW});
      window.homeHQTestIdleTick = () => window.dispatchEvent(new CustomEvent('homehq-test-clock', { detail: window.homeHQTestNow }));
    })()`);
    await browser.clickText('Calendar', 'nav');
    await browser.evaluate(`for (let second = 0; second < 60; second++) window.homeHQTestIdleTick()`);
    assert.equal(await browser.evaluate("!document.querySelector('#view-home').hidden"), true);
    assert.equal(await browser.evaluate("document.querySelector('#stage').dataset.mode"), 'day');
  });
});

test('Ambient wake stays on Today through the old deadline and restarts the scheduled idle period', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('Settings', 'nav');
    await browser.evaluate(`(() => {
      for (const [id, value] of [['ambient-start', '20:00'], ['night-start', '21:00']]) {
        const input = document.querySelector('#' + id);
        input.value = value;
        input.dispatchEvent(new Event('input', { bubbles: true }));
      }
    })()`);
    await browser.clickText('Save display', '#view-settings');
    await browser.evaluate(`(() => {
      window.homeHQTestNow = new Date(2026, 11, 30, 20, 59, 0);
      window.homeHQTestIdleTick = () => window.dispatchEvent(new CustomEvent('homehq-test-clock', { detail: window.homeHQTestNow }));
      for (let second = 0; second < 120; second++) window.homeHQTestIdleTick();
    })()`);
    await browser.waitFor("document.querySelector('#stage').dataset.mode === 'ambient'");

    await browser.evaluate("window.homeHQTestNow = new Date(2026, 11, 30, 21, 1, 0); document.querySelector('#ambient').click()");
    await browser.waitFor("document.querySelector('#stage').dataset.mode === 'day' && !document.querySelector('#view-home').hidden");
    await browser.evaluate('window.homeHQTestIdleTick()');
    assert.equal(await browser.evaluate("document.querySelector('#stage').dataset.mode"), 'day');

    await browser.evaluate(`for (let second = 0; second < 118; second++) window.homeHQTestIdleTick()`);
    assert.equal(await browser.evaluate("document.querySelector('#stage').dataset.mode"), 'day');
    await browser.evaluate('window.homeHQTestIdleTick()');
    assert.equal(await browser.evaluate("document.querySelector('#stage').dataset.mode"), 'night');
  });
});

test('empty household state has no chore-era or seeded shopping content', async () => {
  const fixture = await startFixture({ emptyLists: true });
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('To-do', 'nav');
    await browser.waitFor("document.querySelector('#view-tasks')?.textContent.includes('Nothing due on this date.')");
    assert.equal(await browser.evaluate("document.querySelector('#view-tasks [data-ch]') === null"), true);
    const tasks = await browser.evaluate("document.querySelector('#view-tasks').textContent");
    await browser.clickText('Shopping', 'nav');
    await browser.waitFor("document.querySelector('#view-shopping')?.textContent.includes('Your shopping list is clear.')");
    const shopping = await browser.evaluate("document.querySelector('#view-shopping').textContent");
    assert.doesNotMatch(tasks, /Make bed|Feed Biscuit|Wes|Claudia|Morning|After school/);
    assert.doesNotMatch(shopping, /Bananas|FreshCo|Costco|Coffee beans|Got it/);
  });
});

test('Today loads both list previews after a delayed session and refreshes at the local date change', async () => {
  const fixture = await startFixture();
  const browser = await Browser.launch(fixture.port);
  try {
    await browser.open(ORIGIN + '/', { autoSession: false });
    await browser.waitFor("document.querySelector('#view-home [data-testid=today-clock]')");
    await browser.evaluate("window.dispatchEvent(new CustomEvent('homehq-test-clock', { detail: new Date(2026, 11, 30, 15, 0) }))");
    assert.equal(fixture.calls.some(call => call.path === '/api/todo' || call.path === '/api/shopping'), false);

    await browser.evaluate(`(() => {
      window.homeHQCalendarSession = ${JSON.stringify(SESSION)};
      window.dispatchEvent(new Event('homehq-calendar-ready'));
    })()`);
    await waitForFixtureCall(fixture, call => call.path === '/api/todo' && call.search.includes('date=2026-12-30'));
    await waitForFixtureCall(fixture, call => call.path === '/api/shopping' && call.method === 'GET');
    await browser.waitFor("document.querySelector('#view-home').textContent.includes('Call the dentist') && document.querySelector('#view-home').textContent.includes('Bananas')");

    await browser.evaluate("window.dispatchEvent(new CustomEvent('homehq-test-clock', { detail: new Date(2027, 0, 1, 0, 1) }))");
    await waitForFixtureCall(fixture, call => call.path === '/api/todo' && call.search.includes('date=2027-01-01'));
    assert.ok(fixture.calls.filter(call => call.path === '/api/shopping' && call.method === 'GET').length >= 2);
  } finally {
    try { await browser.close(); }
    finally { await fixture.stop(); }
  }
});

test('Settings loads brightness after the host session becomes ready', async () => {
  const fixture = await startFixture();
  const browser = await Browser.launch(fixture.port);
  try {
    await browser.open(ORIGIN + '/', { autoSession: false });
    await browser.waitFor("document.querySelector('#view-home [data-testid=today-clock]')");
    await browser.clickText('Settings', 'nav');
    await browser.waitFor("!document.querySelector('#view-settings').hidden");
    assert.equal(fixture.calls.some(call => call.path === '/api/settings/brightness'), false);

    await browser.evaluate(`(() => {
      window.homeHQCalendarSession = ${JSON.stringify(SESSION)};
      window.dispatchEvent(new Event('homehq-calendar-ready'));
    })()`);
    await waitForFixtureCall(fixture, call => call.path === '/api/settings/brightness' && call.method === 'GET');
    await browser.waitFor("document.querySelector('#homehq-brightness:enabled')");
  } finally {
    try { await browser.close(); }
    finally { await fixture.stop(); }
  }
});

test('native navigation routes through the typed interface and survives reload', async () => {
  const fixture = await startFixture();
  const browser = await Browser.launch(fixture.port);
  try {
    await browser.open(ORIGIN + '/', { autoSession: true });
    const initialCalendar = await waitForFixtureCall(fixture, call => call.path === '/api/calendar');
    assert.equal(initialCalendar.session, SESSION);
    const settings = await browser.evaluate("window.homeHQNavigation.navigate('settings')");
    assert.deepEqual(settings, { ok: true });
    assert.equal(await browser.evaluate('location.hash'), '#settings');

    const today = await browser.evaluate("window.homeHQNavigation.navigate('home')");
    assert.deepEqual(today, { ok: true });
    assert.equal(await browser.evaluate('location.hash'), '#home');
    const calendarBeforeReload = fixture.calls.filter(call => call.path === '/api/calendar').length;
    await browser.send('Page.removeScriptToEvaluateOnNewDocument', { identifier: browser.bootScriptId });
    await browser.send('Page.addScriptToEvaluateOnNewDocument', { source: bootScript({ autoSession: false }) });

    await browser.send('Page.reload');
    await browser.waitFor("window.homeHQDocumentStarted === 1 && document.readyState === 'complete' && Boolean(window.homeHQNavigation)");
    assert.equal(await browser.evaluate("window.homeHQCalendarSession"), undefined);
    assert.equal(fixture.calls.filter(call => call.path === '/api/calendar').length, calendarBeforeReload);
    await browser.evaluate(`(() => {
      window.homeHQCalendarSession = ${JSON.stringify(SESSION)};
      window.dispatchEvent(new Event('homehq-calendar-ready'));
    })()`);
    const reloadedCalendar = await waitForFixtureCall(fixture, (call, index) =>
      call.path === '/api/calendar' && index >= calendarBeforeReload);
    assert.equal(reloadedCalendar.session, SESSION);

    const calendarBeforeSourceChange = fixture.calls.filter(call => call.path === '/api/calendar').length;
    await browser.evaluate("window.dispatchEvent(new Event('homehq-calendar-source-changed'))");
    const sourceChangedCalendar = await waitForFixtureCall(fixture, (call, index) =>
      call.path === '/api/calendar' && index >= calendarBeforeSourceChange);
    assert.equal(sourceChangedCalendar.session, SESSION);

    const afterReload = await browser.evaluate("window.homeHQNavigation.navigate('settings')");
    assert.deepEqual(afterReload, { ok: true });
    assert.equal(await browser.evaluate('location.hash'), '#settings');
  } finally {
    try { await browser.close(); }
    finally { await fixture.stop(); }
  }
});

test('invalid page hashes fall back to Today and the skip link targets the visible page host', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.open(ORIGIN + '/#not-a-page');
    await browser.waitFor("document.querySelector('#stage').dataset.pageView === 'home'");
    assert.equal(await browser.evaluate('location.hash'), '#home');
    const skipTarget = await browser.evaluate(`(() => {
      const skip = document.querySelector('.skip-link, a[href="#page-host"]');
      skip.click();
      return { href: skip.getAttribute('href'), targetHidden: document.querySelector('#page-host').hidden };
    })()`);
    assert.deepEqual(skipTarget, { href: '#page-host', targetHidden: false });
    await browser.clickText('Calendar', 'nav');
    await browser.waitFor("document.querySelector('#stage').dataset.pageView === 'calendar'");
    await browser.evaluate(`document.querySelector('a[href="#page-host"]').click()`);
    await new Promise(resolve => setTimeout(resolve, 50));
    assert.equal(await browser.evaluate("document.querySelector('#stage').dataset.pageView"), 'calendar');
    assert.equal(await browser.evaluate('location.hash'), '#page-host');
    assert.deepEqual(await browser.evaluate("window.homeHQNavigation.navigate('unknown-page')"), { ok: false, error: 'page-not-ready' });
  });
});

test('rail navigation retains page state and the FloatingView host uses one dialog', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('Calendar', 'nav');
    await browser.waitFor("document.querySelector('#view-calendar:not([hidden])')");
    await browser.clickText('Week', '#view-calendar');
    await browser.clickText('Settings', 'nav');
    await browser.clickText('Calendar', 'nav');
    assert.equal(await browser.evaluate("document.querySelector('#view-calendar [aria-pressed=true]')?.textContent"), 'Week');

    await browser.clickText('Photos', 'nav');
    await browser.evaluate("document.querySelector('#view-photos [data-testid=gallery-trigger]').focus()");
    await browser.clickText('Gallery', '#view-photos');
    await browser.waitFor("document.querySelector('#floating-dialog')?.open");
    const dialog = await browser.evaluate(`(() => ({
      count: document.querySelectorAll('dialog').length,
      title: document.querySelector('#floating-dialog').textContent,
    }))()`);
    assert.equal(dialog.count, 1);
    assert.match(dialog.title, /Photo library/);

    await browser.send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
    await browser.send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
    await browser.waitFor("!document.querySelector('#floating-dialog').open");
    assert.equal(await browser.evaluate("document.activeElement.matches('[data-testid=gallery-trigger]')"), true);

    await browser.clickText('Gallery', '#view-photos');
    await browser.waitFor("document.querySelector('#floating-dialog')?.open");
    await browser.send('Input.dispatchMouseEvent', { type: 'mousePressed', x: 10, y: 10, button: 'left', clickCount: 1 });
    await browser.send('Input.dispatchMouseEvent', { type: 'mouseReleased', x: 10, y: 10, button: 'left', clickCount: 1 });
    await browser.waitFor("!document.querySelector('#floating-dialog').open");
    assert.equal(await browser.evaluate("document.activeElement.matches('[data-testid=gallery-trigger]')"), true);
  });
});

test('rail clock double tap opens the Screensaver and long press toggles Night dashboard', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.evaluate("window.dispatchEvent(new CustomEvent('homehq-test-clock', { detail: new Date(2026, 11, 30, 16, 11) }))");
    const point = await browser.evaluate(`(() => {
      const rect = document.querySelector('#railClock').getBoundingClientRect();
      return { x: rect.x + rect.width / 2, y: rect.y + rect.height / 2 };
    })()`);
    await browser.send('Input.dispatchMouseEvent', { type: 'mousePressed', ...point, button: 'left', clickCount: 1 });
    await browser.send('Input.dispatchMouseEvent', { type: 'mouseReleased', ...point, button: 'left', clickCount: 1 });
    await browser.send('Input.dispatchMouseEvent', { type: 'mousePressed', ...point, button: 'left', clickCount: 1 });
    await browser.send('Input.dispatchMouseEvent', { type: 'mouseMoved', x: point.x + 200, y: point.y + 100, buttons: 1 });
    await browser.send('Input.dispatchMouseEvent', { type: 'mouseReleased', x: point.x + 200, y: point.y + 100, button: 'left', clickCount: 1 });
    await browser.send('Input.dispatchMouseEvent', { type: 'mousePressed', ...point, button: 'left', clickCount: 1 });
    await browser.send('Input.dispatchMouseEvent', { type: 'mouseReleased', ...point, button: 'left', clickCount: 1 });
    await new Promise(resolve => setTimeout(resolve, 450));
    assert.equal(await browser.evaluate("document.querySelector('#stage').dataset.mode"), 'day');

    await browser.send('Input.dispatchMouseEvent', { type: 'mousePressed', ...point, button: 'left', clickCount: 1 });
    await browser.send('Input.dispatchMouseEvent', { type: 'mouseReleased', ...point, button: 'left', clickCount: 1 });
    await new Promise(resolve => setTimeout(resolve, 80));
    await browser.send('Input.dispatchMouseEvent', { type: 'mousePressed', ...point, button: 'left', clickCount: 2 });
    await browser.send('Input.dispatchMouseEvent', { type: 'mouseReleased', ...point, button: 'left', clickCount: 2 });
    await browser.waitFor("document.querySelector('#stage').dataset.mode === 'ambient'");
    const scheduledPoint = await browser.evaluate(`(() => {
      const rect = document.querySelector('#ambient').getBoundingClientRect();
      return { x: rect.x + rect.width / 2, y: rect.y + rect.height / 2 };
    })()`);
    await browser.send('Input.dispatchMouseEvent', { type: 'mousePressed', ...scheduledPoint, button: 'left', clickCount: 1 });
    await browser.send('Input.dispatchMouseEvent', { type: 'mouseReleased', ...scheduledPoint, button: 'left', clickCount: 1 });
    await browser.waitFor("document.querySelector('#stage').dataset.mode === 'day'");

    await browser.send('Input.dispatchMouseEvent', { type: 'mousePressed', ...point, button: 'left', clickCount: 1 });
    await new Promise(resolve => setTimeout(resolve, 900));
    await browser.send('Input.dispatchMouseEvent', { type: 'mouseReleased', ...point, button: 'left', clickCount: 1 });
    await browser.waitFor("document.querySelector('#stage').dataset.mode === 'nightdash'");
    await browser.evaluate("document.querySelector('#railClock').focus()");
    for (let tap = 0; tap < 2; tap++) {
      await browser.send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13 });
      await browser.send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13 });
      if (tap === 0) await new Promise(resolve => setTimeout(resolve, 80));
    }
    await browser.waitFor("document.querySelector('#stage').dataset.mode === 'ambient'");
  });
});

test('calendar fills and scrolls its final all-day rows at 1280 by 800', async () => {
  const fixture = await startFixture();
  fixture.setCalendarEvents(Array.from({ length: 24 }, (_, index) => ({
    id: `all-day-${index}`,
    title: `All day event ${index + 1}`,
    start: '2026-12-30',
    end: '2026-12-31',
    allDay: true,
  })));
  await withFixtureDashboard(fixture, async browser => {
    await browser.evaluate("window.dispatchEvent(new CustomEvent('homehq-test-clock', { detail: new Date(2026, 11, 30, 15, 0) }))");
    await browser.clickText('Calendar', 'nav');
    await browser.waitFor("document.querySelector('#view-calendar [data-testid=calendar-all-day] button')?.textContent.includes('All day event')");
    const metrics = await browser.evaluate(`(() => {
      const columns = [...document.querySelectorAll('#view-calendar [data-testid=calendar-all-day] > div')];
      const column = columns.find(node => node.querySelectorAll('button').length === 24);
      if (!column) return null;
      const content = document.querySelector('#view-calendar [data-page-content]');
      column.scrollTop = column.scrollHeight;
      const last = column.lastElementChild.getBoundingClientRect();
      const clip = column.getBoundingClientRect();
      return {
        context: document.querySelector('#stage').hasAttribute('data-calendar-v1'),
        contentHeight: content.clientHeight,
        calendarHeight: document.querySelector('#view-calendar [data-testid=calendar-page]').clientHeight,
        scrollHeight: column.scrollHeight,
        clientHeight: column.clientHeight,
        atBottom: column.scrollTop + column.clientHeight >= column.scrollHeight,
        finalRowVisible: last.bottom <= clip.bottom && last.top >= clip.top,
      };
    })()`);
    assert.ok(metrics);
    assert.equal(metrics.context, true);
    assert.ok(metrics.contentHeight >= 700);
    assert.ok(metrics.calendarHeight > 0);
    assert.ok(metrics.scrollHeight > metrics.clientHeight, JSON.stringify(metrics));
    assert.equal(metrics.atBottom, true);
    assert.equal(metrics.finalRowVisible, true);
  });
});

test('Calendar opens event details and selects an event from the overlap FloatingView', async () => {
  const fixture = await startFixture();
  const day = new Date(2026, 11, 30);
  const at = (hour, minute = 0) => new Date(2026, 11, 30, hour, minute).getTime();
  fixture.setCalendarEvents([
    { id: 'visit', title: 'Library visit', start: at(9), end: at(10), allDay: false,
      location: 'West Branch', notes: 'Return the history books.' },
    { id: 'overlap-one', title: 'Garden delivery', start: at(11), end: at(12), allDay: false },
    { id: 'overlap-two', title: 'School call', start: at(11, 15), end: at(12, 15), allDay: false },
    { id: 'overlap-three', title: 'Repair estimate', start: at(11, 30), end: at(12, 30), allDay: false },
  ]);
  await withFixtureDashboard(fixture, async browser => {
    await browser.send('Emulation.setDeviceMetricsOverride', {
      width: 900, height: 800, deviceScaleFactor: 1, mobile: false,
    });
    await browser.evaluate("window.dispatchEvent(new CustomEvent('homehq-test-clock', { detail: new Date(2026, 11, 30, 8, 0) }))");
    await browser.clickText('Calendar', 'nav');
    await browser.waitFor("document.querySelector('#view-calendar [aria-label^=\"Library visit\"]')");
    await browser.evaluate("document.querySelector('#view-calendar [aria-label^=\"Library visit\"]').click()");
    await browser.waitFor("document.querySelector('#floating-dialog')?.open");
    const detail = await browser.evaluate("document.querySelector('#floating-dialog').textContent");
    assert.match(detail, /Library visit/);
    assert.match(detail, /West Branch/);
    assert.match(detail, /Return the history books/);
    await browser.clickText('Close', '#floating-dialog');

    await browser.clickText('Week', '#view-calendar');
    await browser.waitFor("document.querySelector('#view-calendar [data-testid=calendar-track][data-column-width]')");
    const track = await browser.evaluate(`(() => {
      const column = document.querySelector('#view-calendar [data-testid=calendar-track]');
      return { actual: column.offsetWidth, measured: Number(column.dataset.columnWidth) };
    })()`);
    assert.equal(track.measured, track.actual);
    assert.ok(track.measured < 150, JSON.stringify(track));
    await browser.waitFor("document.querySelector('#view-calendar [aria-label=\"Show 3 overlapping events\"]')");
    await browser.evaluate("document.querySelector('#view-calendar [aria-label=\"Show 3 overlapping events\"]').click()");
    await browser.waitFor("document.querySelector('#floating-dialog h2')?.textContent === 'Overlapping events'");
    assert.match(await browser.evaluate("document.querySelector('#floating-dialog').textContent"), /Garden delivery/);
    await browser.clickText('School call', '#floating-dialog');
    await browser.waitFor("document.querySelector('#floating-dialog h2')?.textContent === 'School call'");
  });
});

test('Hidden Photos reconciles a late library response without advancing an empty deck', async () => {
  const fixture = await startFixture();
  fixture.holdPhotoLoad(true);
  fixture.setPhotos(photoSet('late-library', 3));
  await withFixtureDashboard(fixture, async browser => {
    await waitForFixtureCall(fixture, call => call.path === '/api/photos');
    await browser.clickText('Photos', 'nav');
    await browser.waitFor("document.querySelector('#view-photos [data-testid=slideshow-stage][data-active=true]')");
    await browser.clickText('Calendar', 'nav');
    fixture.releasePhotoLoad();
    await browser.waitFor("!document.querySelector('#view-photos').textContent.includes('Loading photos…')");
    assert.equal(await browser.evaluate("document.querySelector('#view-photos [data-testid=slideshow-slide]') === null"), true);

    await browser.clickText('Photos', 'nav');
    await browser.waitFor("document.querySelector('#view-photos [data-testid=slideshow-slide] img[data-primary-image=true]')");
    assert.equal(await browser.evaluate("document.querySelector('#view-photos [data-primary-image=true]').naturalWidth"), 160);
  });
});

test('Portrait Cover photos fit within the slideshow without cropping', async () => {
  const fixture = await startFixture();
  const photo = {
    id: 'portrait-cover', title: 'Portrait photo', fav: false, width: 600, height: 900,
    url: "data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='600' height='900'%3E%3Crect width='600' height='900' fill='%23345446'/%3E%3C/svg%3E",
    thumbnailUrl: "data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='80' height='120'%3E%3Crect width='80' height='120' fill='%23345446'/%3E%3C/svg%3E",
  };
  fixture.setPhotos([photo]);
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('Photos', 'nav');
    await browser.clickText('Cover', '#view-photos [aria-label="Photo layout"]');
    await browser.waitFor("document.querySelector('#view-photos [data-testid=slideshow-slide][data-layout=cover] img[data-primary-image=true]')?.naturalWidth === 600");
    const image = await browser.evaluate(`(() => {
      const element = document.querySelector('#view-photos [data-primary-image=true]');
      const bounds = element.getBoundingClientRect();
      return { fit: getComputedStyle(element).objectFit, ratio: bounds.width / bounds.height };
    })()`);
    assert.equal(image.fit, 'contain');
    assert.ok(Math.abs(image.ratio - 2 / 3) < 0.02, JSON.stringify(image));
  });
});

test('a failed slideshow image becomes visible after returning to its source', async () => {
  const fixture = await startFixture();
  fixture.setPhotos(['failed-source', 'working-source'].map((id, index) => ({
    id,
    url: `data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='160' height='90'%3E%3Crect width='160' height='90' fill='%23${index ? '365b89' : '345446'}'/%3E%3C/svg%3E`,
    thumbnailUrl: `data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='80' height='45'%3E%3Crect width='80' height='45' fill='%23${index ? '365b89' : '345446'}'/%3E%3C/svg%3E`,
    width: 160,
    height: 90,
    fav: false,
  })));
  await withFixtureDashboard(fixture, async browser => {
    await browser.evaluate("Math.random = () => 0");
    await browser.clickText('Photos', 'nav');
    await browser.clickText('Cover', '#view-photos [aria-label="Photo layout"]');
    await browser.waitFor("(() => { const image = document.querySelector('#view-photos [data-primary-image=true]'); return image?.complete && image.naturalWidth === 160 && image.currentSrc === image.src; })()");
    const firstSource = await browser.evaluate("document.querySelector('#view-photos [data-primary-image=true]').getAttribute('src')");
    await browser.evaluate("document.querySelector('#view-photos [data-primary-image=true]').dispatchEvent(new Event('error'))");
    await browser.waitFor("getComputedStyle(document.querySelector('#view-photos [data-primary-image=true]')).visibility === 'hidden'");
    await browser.evaluate("document.querySelector('#view-photos button[aria-label=\\\"Next photo\\\"]').click()");
    await browser.waitFor(`(() => { const slide = document.querySelector('#view-photos [data-testid=slideshow-slide]'); const image = slide?.querySelector('[data-primary-image=true]'); return slide?.dataset.layout === 'cover' && image?.getAttribute('src') !== ${JSON.stringify(firstSource)} && image?.complete && image.naturalWidth === 160 && image.currentSrc === image.src; })()`);
    await browser.waitFor("getComputedStyle(document.querySelector('#view-photos [data-primary-image=true]')).visibility !== 'hidden'");
    assert.equal(await browser.evaluate("getComputedStyle(document.querySelector('#view-photos [data-primary-image=true]')).visibility !== 'hidden'"), true);

    await browser.evaluate("document.querySelector('#view-photos button[aria-label=\\\"Previous photo\\\"]').click()");
    await browser.waitFor(`(() => { const image = document.querySelector('#view-photos [data-primary-image=true]'); return image?.getAttribute('src') === ${JSON.stringify(firstSource)} && image.complete && image.naturalWidth === 160 && image.currentSrc === image.src; })()`);
    assert.equal(await browser.evaluate("getComputedStyle(document.querySelector('#view-photos [data-primary-image=true]')).visibility !== 'hidden'"), true);
    assert.equal(await browser.evaluate("document.querySelector('#view-photos [data-primary-image=true]').classList.contains('is-broken')"), false);
  });
});

test('active Calendar follows the minute clock while hidden Today refreshes only on resume', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.evaluate("window.dispatchEvent(new CustomEvent('homehq-test-clock', { detail: new Date(2026, 11, 30, 15, 0) }))");
    await browser.clickText('Calendar', 'nav');
    await browser.waitFor("document.querySelector('#view-calendar [data-calendar-today=true]')");
    await browser.evaluate("window.dispatchEvent(new CustomEvent('homehq-test-clock', { detail: new Date(2026, 11, 31, 16, 1) }))");
    await browser.waitFor("document.querySelector('#view-calendar [data-calendar-today=true]')?.textContent.includes('31')");
    await browser.clickText('Today', 'nav');
    await browser.waitFor("document.querySelector('#view-home [data-testid=today-clock]')?.textContent.includes('4:01')");
    await browser.clickText('Calendar', 'nav');
    const hiddenClock = await browser.evaluate("document.querySelector('#view-home [data-testid=today-clock]').textContent");
    await browser.evaluate("window.dispatchEvent(new CustomEvent('homehq-test-clock', { detail: new Date(2027, 0, 1, 17, 2) }))");
    assert.equal(await browser.evaluate("document.querySelector('#view-home [data-testid=today-clock]').textContent"), hiddenClock);
    await browser.clickText('Today', 'nav');
    await browser.waitFor("document.querySelector('#view-home [data-testid=today-clock]')?.textContent.includes('5:02')");
    await browser.clickText('Settings', 'nav');
    await browser.evaluate("window.dispatchEvent(new CustomEvent('homehq-test-clock', { detail: new Date(2027, 0, 2, 18, 3) }))");
    await browser.clickText('Calendar', 'nav');
    await browser.waitFor("document.querySelector('#view-calendar [data-calendar-today=true]')?.textContent.includes('2')");
    assert.equal(await browser.evaluate("document.querySelector('#view-calendar [data-calendar-today=true]')?.textContent.includes('2')"), true);
  });
});

test('To-do loads general date tasks and persists add, completion, and hard deletion', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.evaluate("window.dispatchEvent(new CustomEvent('homehq-test-clock', { detail: new Date(2026, 11, 30, 15, 0) }))");
    await browser.clickText('To-do', 'nav');
    await browser.evaluate(`(() => { const input = document.querySelector('#view-tasks input[type=date]'); input.value = '2026-12-30'; input.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await browser.waitFor("document.querySelector('#view-tasks [data-task-id=todo-overdue]')");
    assert.match(await browser.evaluate("document.querySelector('#view-tasks [data-task-id=todo-overdue]').textContent"), /Overdue 2 days/);
    assert.equal(await browser.evaluate("document.querySelector('#view-tasks [data-task-id=todo-completed]') !== null"), true);
    assert.equal(fixture.calls.some(call => call.path === '/api/todo' && call.search.includes('date=2026-12-30')), true);

    await browser.evaluate(`(() => { const input = document.querySelector('#todo-title'); input.value = 'Buy milk'; input.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await browser.clickText('Add task', '#view-tasks');
    await browser.waitFor("document.querySelector('#view-tasks').textContent.includes('Buy milk')");
    const taskId = await browser.evaluate("[...document.querySelectorAll('#view-tasks [data-task-id]')].find(row => row.textContent.includes('Buy milk')).dataset.taskId");
    const addRequest = fixture.calls.find(call => call.method === 'POST' && call.path === '/api/todo' && call.search.includes('title=Buy%20milk'));
    assert.ok(addRequest, 'To-do query values must use percent encoding, not form-style plus encoding');
    assert.equal(addRequest.search.includes('title=Buy+milk'), false);
    await browser.clickText('Today', 'nav');
    await browser.waitFor("document.querySelector('#view-home').textContent.includes('Buy milk')");
    await browser.clickText('To-do', 'nav');
    await browser.waitFor(`document.querySelector('#view-tasks [data-task-id="${taskId}"]')`);
    await browser.clickText('Complete', `#view-tasks [data-task-id="${taskId}"]`);
    await browser.waitFor(`document.querySelector('#view-tasks [data-task-id="${taskId}"][data-task-state="done"]')`);
    assert.equal(fixture.calls.some(call => call.path === '/api/todo/complete' && call.search.includes(`id=${taskId}`)), true);

    await browser.clickText('Delete', `#view-tasks [data-task-id="${taskId}"]`);
    await browser.waitFor(`document.querySelector('#view-tasks [data-task-id="${taskId}"] [role=group]')`);
    assert.equal(fixture.calls.some(call => call.path === '/api/todo/delete'), false);
    await browser.clickText('Delete task', `#view-tasks [data-task-id="${taskId}"]`);
    await browser.waitFor(`!document.querySelector('#view-tasks [data-task-id="${taskId}"]')`);
    assert.equal(fixture.calls.some(call => call.path === '/api/todo/delete' && call.search.includes(`id=${taskId}`)), true);

    await browser.clickText('Delete', '#view-tasks [data-task-id=todo-completed]');
    await browser.waitFor("document.querySelector('#view-tasks [data-task-id=todo-completed] [role=group]')");
    await browser.clickText('Delete task', '#view-tasks [data-task-id=todo-completed]');
    await browser.waitFor("!document.querySelector('#view-tasks [data-task-id=todo-completed]')");
    assert.equal(fixture.calls.some(call => call.path === '/api/todo/delete' && call.search.includes('id=todo-completed')), true);

    await browser.clickText('Calendar', 'nav');
    await browser.clickText('To-do', 'nav');
    assert.equal(await browser.evaluate("document.querySelector('#view-tasks input[type=date]').value"), '2026-12-30');
    await browser.send('Page.reload', { ignoreCache: true });
    await browser.waitFor("document.querySelector('#view-home [data-testid=today-clock]')");
    await browser.evaluate("window.dispatchEvent(new CustomEvent('homehq-test-clock', { detail: new Date(2026, 11, 30, 15, 0) }))");
    await browser.clickText('To-do', 'nav');
    await browser.evaluate(`(() => { const input = document.querySelector('#view-tasks input[type=date]'); input.value = '2026-12-30'; input.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await browser.waitFor(`!document.querySelector('#view-tasks [data-task-id="${taskId}"]')`);
  });
});

test('To-do ignores an older checklist response after the selected date changes', async () => {
  const fixture = await startFixture();
  fixture.holdTodoReads(true);
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('To-do', 'nav');
    await browser.waitFor("document.querySelector('#view-tasks input[type=date]')");
    const initialCall = await waitForFixtureCall(fixture, call => call.path === '/api/todo' && call.method === 'GET');
    const oldDate = new URLSearchParams(initialCall.search).get('date');
    await browser.evaluate(`(() => { const input = document.querySelector('#view-tasks input[type=date]'); input.value = '2026-12-29'; input.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await waitForFixtureCall(fixture, call => call.path === '/api/todo' && call.method === 'GET' && call.search.includes('date=2026-12-29'));

    fixture.releaseTodoReads('2026-12-29');
    await browser.waitFor("document.querySelector('#view-tasks [data-task-id=todo-overdue]')");
    fixture.releaseTodoReads(oldDate);
    await new Promise(resolve => setTimeout(resolve, 100));

    assert.equal(await browser.evaluate("document.querySelector('#view-tasks input[type=date]').value"), '2026-12-29');
    assert.equal(await browser.evaluate("document.querySelector('#view-tasks [data-task-id=todo-today]') === null"), true);
  });
});

test('Shopping keeps a successful mutation when an older snapshot read completes later', async () => {
  const fixture = await startFixture();
  fixture.holdShoppingReads(true);
  await withFixtureDashboard(fixture, async browser => {
    await waitForFixtureCall(fixture, call => call.path === '/api/shopping' && call.method === 'GET');

    await browser.evaluate(`(() => {
      const input = document.querySelector('#shopping-entry');
      input.value = 'Ordering check';
      input.dispatchEvent(new Event('input', { bubbles: true }));
    })()`);
    await browser.clickText('Add to list', '#view-shopping');
    await browser.waitFor("[...document.querySelectorAll('#view-shopping [data-item-id]')].some(row => row.textContent.includes('Ordering check'))");
    const itemId = await browser.evaluate("[...document.querySelectorAll('#view-shopping [data-item-id]')].find(row => row.textContent.includes('Ordering check')).dataset.itemId");
    await waitForFixtureCall(fixture, call => call.path === '/api/shopping/items' && call.method === 'POST');

    fixture.releaseShoppingReads();
    await browser.waitFor(`!document.querySelector('#view-shopping [data-item-id="${itemId}"] [aria-label="Increase Ordering check quantity"]')?.disabled`);
    assert.equal(await browser.evaluate(`document.querySelector('#view-shopping [data-item-id="${itemId}"] .num').textContent`), '1');
    assert.equal(fixture.listState().shopping.items.some(item => item.id === itemId), true);
  });
});

test('To-do refresh after a delayed mutation uses the latest selected date', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.evaluate("window.dispatchEvent(new CustomEvent('homehq-test-clock', { detail: new Date(2026, 11, 30, 15, 0) }))");
    await browser.clickText('To-do', 'nav');
    await browser.waitFor("document.querySelector('#view-tasks [data-task-id=todo-today]')");
    fixture.holdTodoMutations(true);
    await browser.evaluate(`(() => { const input = document.querySelector('#todo-title'); input.value = 'Buy milk'; input.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await browser.clickText('Add task', '#view-tasks');
    await waitForFixtureCall(fixture, call => call.path === '/api/todo' && call.method === 'POST' && call.search.includes('title=Buy%20milk'));

    await browser.evaluate(`(() => { const input = document.querySelector('#view-tasks input[type=date]'); input.value = '2026-12-29'; input.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await browser.waitFor("document.querySelector('#view-tasks [data-task-id=todo-overdue]')");
    fixture.releaseTodoMutations();
    await browser.waitFor("document.querySelector('#view-tasks [data-task-id=todo-overdue]') && !document.querySelector('#view-tasks [data-task-id=todo-today]')");
    assert.equal(await browser.evaluate("document.querySelector('#view-tasks input[type=date]').value"), '2026-12-29');
  });
});

test('To-do keeps the task visible when hard deletion fails', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('To-do', 'nav');
    await browser.waitFor("document.querySelector('#view-tasks [data-task-id=todo-today]')");
    fixture.setDeleteFailure(true);
    await browser.clickText('Delete', '#view-tasks [data-task-id=todo-today]');
    await browser.waitFor("document.querySelector('#view-tasks [data-task-id=todo-today] [role=group]')");
    await browser.clickText('Delete task', '#view-tasks [data-task-id=todo-today]');
    await browser.waitFor("document.querySelector('#view-tasks [role=alert]')");
    assert.equal(await browser.evaluate("document.querySelector('#view-tasks [data-task-id=todo-today]') !== null"), true);
    assert.match(await browser.evaluate("document.querySelector('#view-tasks [role=alert]').textContent"), /could not be updated/i);
  });
});

test('To-do surfaces API failures and retries without losing the selected date', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('To-do', 'nav');
    await browser.waitFor("document.querySelector('#view-tasks input[type=date]')");
    fixture.setListFailure(true);
    await browser.evaluate(`(() => { const input = document.querySelector('#todo-title'); input.value = 'Failure case'; input.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await browser.clickText('Add task', '#view-tasks');
    await browser.waitFor("document.querySelector('#view-tasks [role=alert]')");
    assert.equal(fixture.listState().todoTasks.some(task => task.title === 'Failure case'), false);
    fixture.setListFailure(false);
    await browser.clickText('Try again', '#view-tasks');
    await browser.waitFor("document.querySelector('#view-tasks [data-task-id=todo-today]')");
  });
});

async function selectShoppingOption(browser, selector, label) {
  await browser.waitFor(`document.querySelector(${JSON.stringify(selector)})`);
  await browser.evaluate(`document.querySelector(${JSON.stringify(selector)}).click()`);
  await browser.waitFor(`[...document.querySelectorAll('[role="listbox"] [role="option"]')].some(option => option.textContent.trim() === ${JSON.stringify(label)})`);
  await browser.evaluate(`[...document.querySelectorAll('[role="listbox"] [role="option"]')].find(option => option.textContent.trim() === ${JSON.stringify(label)}).click()`);
}

test('Shopping supports Stores, quantities, persisted check-off, Undo, and recyclable clear', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('Shopping', 'nav');
    await browser.waitFor("document.querySelector('#view-shopping [data-item-id=catalog-bananas]')");
    await browser.evaluate(`(() => { const input = document.querySelector('#shopping-entry'); input.value = 'Croissants'; input.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await selectShoppingOption(browser, '#view-shopping [aria-label="Category"]', 'Bakery');
    await selectShoppingOption(browser, '#view-shopping [aria-label="Store"]', 'Whole Foods');
    await browser.clickText('Add to list', '#view-shopping');
    await browser.waitFor("[...document.querySelectorAll('#view-shopping [data-item-id]')].some(row => row.textContent.includes('Croissants'))");
    const croissantId = await browser.evaluate("[...document.querySelectorAll('#view-shopping [data-item-id]')].find(row => row.textContent.includes('Croissants')).dataset.itemId");
    assert.equal(fixture.listState().shopping.items.find(item => item.id === croissantId).storeId, 'store-whole-foods');

    await browser.evaluate(`document.querySelector('#view-shopping [data-item-id="${croissantId}"] [aria-label="Increase Croissants quantity"]').click()`);
    await browser.waitFor(`document.querySelector('#view-shopping [data-item-id="${croissantId}"] .num')?.textContent === '2'`);
    await browser.waitFor(`document.querySelector('#view-shopping [data-item-id="${croissantId}"] [data-check]:enabled')`);
    await browser.evaluate(`document.querySelector('#view-shopping [data-item-id="${croissantId}"] [data-check]').click()`);
    await waitForFixtureCall(fixture, call => call.path === '/api/shopping/items/check' && call.search.includes(croissantId));
    await browser.waitFor(`!document.querySelector('#view-shopping [data-item-id="${croissantId}"]')`);
    await browser.waitFor("document.querySelector('#toasts button')?.textContent.trim() === 'Undo'");
    await browser.clickText('Undo', '#stage');
    await browser.waitFor(`document.querySelector('#view-shopping [data-item-id="${croissantId}"]')`);
    assert.equal(await browser.evaluate(`document.querySelector('#view-shopping [data-item-id="${croissantId}"] .num').textContent`), '2');
    assert.equal(await browser.evaluate(`getComputedStyle(document.querySelector('#view-shopping [data-item-id="${croissantId}"] [aria-label="Decrease Croissants quantity"]')).width`), '44px');

    await browser.clickText('Manage Stores', '#view-shopping');
    await browser.evaluate(`(() => { const input = document.querySelector('#new-store'); input.value = 'Market Basket'; input.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await browser.clickText('Add', '#floating-dialog');
    await browser.waitFor("document.querySelector('#floating-dialog').textContent.includes('Market Basket')");
    await browser.evaluate(`(() => [...document.querySelectorAll('#floating-dialog li')].find(row => row.textContent.includes('Market Basket'))?.querySelector('button')?.click())()`);
    await browser.waitFor("document.querySelector('#floating-dialog input[aria-label=\"Rename Market Basket\"]')");
    await browser.evaluate(`(() => { const input = document.querySelector('#floating-dialog input[aria-label="Rename Market Basket"]'); input.value = 'Neighborhood Market'; input.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await browser.clickText('Save', '#floating-dialog');
    await browser.waitFor("document.querySelector('#floating-dialog').textContent.includes('Neighborhood Market')");
    await browser.evaluate(`(() => {
      const row = [...document.querySelectorAll('#floating-dialog li')].find(item => item.querySelector('b')?.textContent.trim() === 'Neighborhood Market');
      [...(row?.querySelectorAll('button') ?? [])].find(button => button.textContent.trim() === 'Remove')?.click();
    })()`);
    await browser.waitFor("document.querySelector('#floating-dialog [role=group][aria-label*=\"Remove Neighborhood Market\"]')");
    await browser.clickText('Remove Store', '#floating-dialog');
    await waitForFixtureCondition(() => !fixture.listState().shopping.stores.some(store => store.name === 'Neighborhood Market'));
    assert.equal(fixture.listState().shopping.stores.some(store => store.name === 'Neighborhood Market'), false);
    await browser.clickText('Done', '#floating-dialog');

    await browser.waitFor("[...document.querySelectorAll('#view-shopping button:enabled')].some(button => button.textContent.trim() === 'Clear list')");
    await browser.clickText('Clear list', '#view-shopping');
    await browser.waitFor("document.querySelector('#view-shopping [role=group][aria-label=\"Confirm clear shopping list\"]')");
    await browser.clickText('Clear all', '#view-shopping');
    await browser.waitFor("document.querySelector('#view-shopping').textContent.includes('Your shopping list is clear')");
    assert.equal(fixture.listState().shopping.items.length, 0);
    await browser.evaluate(`(() => { const input = document.querySelector('#shopping-entry'); input.value = 'Croissants'; input.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await selectShoppingOption(browser, '#view-shopping [aria-label="Saved matches"]', 'Croissants');
    await browser.waitFor("[...document.querySelectorAll('#view-shopping [data-item-id]')].some(row => row.textContent.includes('Croissants'))");
  });
});

test('Shopping keeps both panels static while Usual items and open dropdowns scroll', async () => {
  const fixture = await startFixture();
  const stores = Array.from({ length: 40 }, (_, index) => ({ id: `store-${index}`, name: `Market ${index + 1}` }));
  const items = Array.from({ length: 20 }, (_, index) => ({ id: `item-${index}`, name: `Produce item ${index + 1}`,
    category: 'Produce', quantity: 1, storeId: stores[0].id }));
  const usuals = Array.from({ length: 32 }, (_, index) => ({ id: `usual-${index}`, name: `Usual item ${index + 1}`,
    category: 'Produce', preferredStoreId: null }));
  fixture.setListState({ items, stores, usuals });
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('Shopping', 'nav');
    await browser.waitFor("document.querySelector('#view-shopping [aria-label=\"Usual items\"]')?.scrollHeight > 500");
    const surface = await browser.evaluate(`(() => {
      const grid = document.querySelector('#view-shopping [aria-label="Usual items"]');
      const aside = grid.closest('aside');
      const list = document.querySelector('[aria-label="Active Shopping items"]');
      const formTop = document.querySelector('#shopping-entry').getBoundingClientRect().top;
      grid.scrollTop = grid.scrollHeight;
      aside.scrollTop = 100;
      list.scrollTop = 100;
      return { usualsMoved: grid.scrollTop > 0, static: aside.scrollTop === 0 && list.scrollTop === 0,
        formStill: formTop === document.querySelector('#shopping-entry').getBoundingClientRect().top };
    })()`);
    assert.deepEqual(surface, { usualsMoved: true, static: true, formStill: true });
    await browser.clickText('Next', '[aria-label="Shopping list pages"]');
    assert.equal(await browser.evaluate(`document.querySelector('#view-shopping [data-item-id="item-0"]') === null`), true);

    await browser.evaluate(`document.querySelector('#view-shopping [aria-label="Store"]').click()`);
    await browser.waitFor("document.querySelector('[role=listbox][aria-label=Store]')");
    const menu = await browser.evaluate(`(() => {
      const trigger = document.querySelector('#view-shopping [aria-label="Store"]');
      const popup = document.querySelector('[role=listbox][aria-label=Store]');
      const bounds = popup.getBoundingClientRect();
      const chevron = trigger.querySelector('svg').getBoundingClientRect();
      return { fit: bounds.top >= 0 && bounds.bottom <= innerHeight && bounds.right <= innerWidth,
        scroll: popup.scrollHeight > popup.clientHeight,
        gap: chevron.left - trigger.querySelector('span').getBoundingClientRect().right };
    })()`);
    assert.deepEqual(menu, { fit: true, scroll: true, gap: 8 });
    await browser.evaluate(`document.querySelector('#view-shopping [aria-label="Store"]').dispatchEvent(new KeyboardEvent('keydown', { key: 'End', bubbles: true }))`);
    await browser.waitFor("document.querySelector('[role=listbox][aria-label=Store]').scrollTop > 0");
    await browser.evaluate(`document.querySelector('#view-shopping [aria-label="Store"]').dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))`);
    await browser.waitFor("document.querySelector('#view-shopping [aria-label=Store]').textContent.trim() === 'Market 40'");

    await browser.clickText('Manage Usuals', '#view-shopping');
    await selectShoppingOption(browser, '#usual-store', 'Market 40');
    await browser.waitFor("document.querySelector('#usual-store').textContent.trim() === 'Market 40'");
  });
});

test('Shopping form controls remain reachable above the on-screen keyboard', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('Shopping', 'nav');
    await browser.evaluate(`(() => {
      Object.defineProperty(visualViewport, 'height', { configurable: true, value: 360 });
      document.querySelector('#shopping-entry').focus();
      visualViewport.dispatchEvent(new Event('resize'));
    })()`);
    await browser.waitFor(`(() => {
      const input = document.querySelector('#shopping-entry');
      const surface = input.closest('aside').getBoundingClientRect();
      return document.activeElement === input && input.getBoundingClientRect().bottom <= surface.bottom && surface.bottom <= 360;
    })()`);
    assert.equal(await browser.evaluate(`(() => {
      const button = document.querySelector('#shopping-entry').form.querySelector('[type="submit"]');
      button.scrollIntoView({ block: 'nearest' });
      return button.getBoundingClientRect().bottom < visualViewport.height;
    })()`), true);

    await browser.evaluate(`delete visualViewport.height; visualViewport.dispatchEvent(new Event('resize'))`);
    await browser.waitFor("!document.querySelector('#view-shopping aside').hasAttribute('data-keyboard-constrained')");
    await browser.clickText('Manage Usuals', '#view-shopping');
    await browser.evaluate(`Object.defineProperty(visualViewport, 'height', { configurable: true, value: 360 });
      document.querySelector('#usual-name').focus(); visualViewport.dispatchEvent(new Event('resize'));`);
    await browser.waitFor(`(() => {
      const input = document.querySelector('#usual-name');
      const dialog = document.querySelector('#floating-dialog');
      return dialog.open && dialog.getBoundingClientRect().bottom <= 360 && document.activeElement === input;
    })()`);
    const buttons = await browser.evaluate(`(() => {
      const dialog = document.querySelector('#floating-dialog');
      return ['Done', 'Add Usual'].map(text => [...dialog.querySelectorAll('button')]
        .find(button => button.textContent.trim() === text).getBoundingClientRect().bottom);
    })()`);
    assert.ok(buttons.every(bottom => bottom < 360));
    await browser.clickText('Done', '#floating-dialog');
    await browser.waitFor("!document.querySelector('#floating-dialog').open");
  });
});

test('Shopping manages Usuals, preserves its filter and input, and shares data with Today after reload', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('Shopping', 'nav');
    await browser.clickText('Manage Usuals', '#view-shopping');
    await browser.evaluate(`(() => { const input = document.querySelector('#usual-name'); input.value = 'Oat milk'; input.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await selectShoppingOption(browser, '#usual-store', 'Whole Foods');
    await browser.clickText('Add Usual', '#floating-dialog');
    await browser.waitFor("document.querySelector('#floating-dialog').textContent.includes('Oat milk')");
    const usual = fixture.listState().shopping.usuals.find(item => item.name === 'Oat milk');
    assert.equal(usual.preferredStoreId, 'store-whole-foods', JSON.stringify(fixture.calls.filter(call => call.path === '/api/shopping/usuals')));
    await browser.evaluate(`(() => [...document.querySelectorAll('#floating-dialog li')].find(row => row.textContent.includes('Oat milk'))?.querySelector('button')?.click())()`);
    await browser.evaluate(`(() => { const input = document.querySelector('#floating-dialog input[aria-label="Usual name"]'); input.value = 'Oat drink'; input.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await browser.clickText('Save', '#floating-dialog');
    await browser.waitFor("document.querySelector('#floating-dialog').textContent.includes('Oat drink')");
    await browser.evaluate(`(() => {
      const row = [...document.querySelectorAll('#floating-dialog li')].find(item => item.querySelector('b')?.textContent.trim() === 'Oat drink');
      [...(row?.querySelectorAll('button') ?? [])].find(button => button.textContent.trim() === 'Remove')?.click();
    })()`);
    await browser.waitFor("document.querySelector('#floating-dialog [role=group][aria-label*=\"Remove Oat drink\"]')");
    await browser.clickText('Remove Usual', '#floating-dialog');
    await waitForFixtureCondition(() => !fixture.listState().shopping.usuals.some(usual => usual.name === 'Oat drink'));
    await browser.waitFor("!document.querySelector('#floating-dialog [role=group][aria-label*=\"Remove Oat drink\"]')");
    await browser.evaluate(`(() => { const input = document.querySelector('#usual-name'); input.value = 'Oat milk'; input.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await selectShoppingOption(browser, '#usual-store', 'Whole Foods');
    await browser.waitFor("document.querySelector('#usual-name').form.querySelector('button[type=submit]:enabled')");
    await browser.clickText('Add Usual', '#floating-dialog');
    await browser.waitFor("document.querySelector('#floating-dialog').textContent.includes('Oat milk')");
    const persistedUsual = fixture.listState().shopping.usuals.find(item => item.name === 'Oat milk');
    assert.equal(persistedUsual.preferredStoreId, 'store-whole-foods');
    await browser.clickText('Done', '#floating-dialog');
    await browser.clickText('Oat milk', '#view-shopping');
    await browser.waitFor("[...document.querySelectorAll('#view-shopping [data-item-id]')].some(row => row.textContent.includes('Oat milk'))");

    await browser.clickText('Whole Foods', '#view-shopping');
    await browser.evaluate(`(() => { const input = document.querySelector('#shopping-entry'); input.value = 'Olive oil'; input.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await browser.clickText('Calendar', 'nav');
    await browser.clickText('Shopping', 'nav');
    assert.equal(await browser.evaluate("document.querySelector('#shopping-entry').value"), 'Olive oil');
    assert.equal(await browser.evaluate("document.querySelector('#view-shopping [aria-label=\"Filter by store\"] button[aria-pressed=true]').textContent.trim().startsWith('Whole Foods')"), true);

    await browser.send('Page.reload', { ignoreCache: true });
    await browser.waitFor("document.querySelector('#view-home [data-testid=today-clock]')");
    await browser.clickText('Today', 'nav');
    await browser.waitFor("document.querySelector('#view-home').textContent.includes('Oat milk')");
    assert.equal(fixture.listState().shopping.items.some(item => item.name === 'Oat milk'), true);
    assert.equal(fixture.calls.some(call => call.path === '/api/shopping' && call.method === 'GET'), true);
  });
});

test('Shopping Usual quick adds use a selected Store, a preferred Store, or require a Store choice', async () => {
  const fixture = await startFixture();
  const initial = fixture.listState().shopping;
  fixture.setListState({
    items: initial.items.map(item => item.name === 'Milk' ? { ...item, storeId: 'store-grocer' } : item),
    stores: initial.stores,
    catalog: [...initial.recyclable, ...initial.items.map(({ id, name, category }) => ({ id, name, category }))],
    usuals: [...initial.usuals,
      { id: 'usual-bread', name: 'Bread', category: 'Bakery', preferredStoreId: null },
      { id: 'usual-oat-milk', name: 'Oat milk', category: 'Dairy & Eggs', preferredStoreId: null }],
  });

  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('Shopping', 'nav');
    await browser.waitFor("document.querySelector('#view-shopping #usuals-title')?.closest('section')?.textContent.includes('Eggs')");
    await browser.clickText('Eggs', '#view-shopping');
    await waitForFixtureCondition(() => fixture.listState().shopping.items.some(item => item.name === 'Eggs'));
    assert.equal(fixture.listState().shopping.items.find(item => item.name === 'Eggs').storeId, 'store-grocer');

    await browser.clickText('Whole Foods', '#view-shopping');
    await browser.clickText('Bread', '#view-shopping');
    await waitForFixtureCondition(() => fixture.listState().shopping.items.some(item => item.name === 'Bread'));
    assert.equal(fixture.listState().shopping.items.find(item => item.name === 'Bread').storeId, 'store-whole-foods');

    await browser.clickText('All', '#view-shopping');
    await browser.waitFor("Boolean(document.querySelector('#usuals-title')?.closest('section')?.querySelector('button b'))");
    await browser.evaluate(`(() => {
      const section = document.querySelector('#usuals-title')?.closest('section');
      const usual = [...section.querySelectorAll('button')].find(button => button.querySelector('b')?.textContent.trim() === 'Milk');
      usual?.click();
    })()`);
    await waitForFixtureCondition(() => fixture.listState().shopping.items.find(item => item.name === 'Milk')?.quantity === 2);
    assert.equal(fixture.listState().shopping.items.find(item => item.name === 'Milk').storeId, 'store-grocer');
    assert.equal(await browser.evaluate("document.querySelector('#view-shopping [aria-label=\"Choose a Store for Milk\"]') === null"), true);

    await browser.clickText('Oat milk', '#view-shopping');
    await browser.waitFor("document.querySelector('#view-shopping [role=group]')?.getAttribute('aria-label') === 'Choose a Store for Oat milk'");
    await browser.screenshot(join(tmpdir(), 'homehq-usability-shopping-store-choice.png'));
    assert.equal(fixture.listState().shopping.items.some(item => item.name === 'Oat milk'), false);

    await selectShoppingOption(browser, '#usual-quick-add-store', 'FreshCo');
    await browser.clickText('Add to Store', '#view-shopping');
    await waitForFixtureCondition(() => fixture.listState().shopping.items.some(item => item.name === 'Oat milk'));
    assert.equal(fixture.listState().shopping.items.find(item => item.name === 'Oat milk').storeId, 'store-grocer');
    assert.equal(fixture.calls.filter(call => call.path === '/api/shopping/items' && call.method === 'POST').length, 4);
  });
});

test('Shopping check-off persists in the Store list after leaving and reloading', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('Shopping', 'nav');
    await browser.waitFor("document.querySelector('#view-shopping [data-item-id=catalog-bananas]')");
    await browser.clickText('FreshCo', '#view-shopping nav');
    await browser.evaluate("document.querySelector('#view-shopping [data-item-id=catalog-bananas] [data-check]').click()");
    await browser.clickText('Calendar', 'nav');
    await waitForFixtureCall(fixture, call => call.path === '/api/shopping/items/check' && call.search.includes('catalog-bananas'));
    await waitForFixtureCondition(() => !fixture.listState().shopping.items.some(item => item.id === 'catalog-bananas'));
    await browser.send('Page.reload', { ignoreCache: true });
    await browser.waitFor("document.querySelector('nav [data-go=shopping]')");
    await browser.clickText('Shopping', 'nav');
    await browser.waitFor("document.querySelector('#view-shopping [aria-label=\"Filter by store\"]').textContent.includes('FreshCo')");
    await browser.clickText('FreshCo', '#view-shopping nav');
    await browser.waitFor("document.querySelector('#view-shopping').textContent.includes('Your shopping list is clear')");
    assert.equal(await browser.evaluate("Boolean(document.querySelector('#view-shopping [data-item-id=catalog-bananas]'))"), false);
  });
});

test('brightness debounce pauses while Settings is hidden and saves once on resume', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('Settings', 'nav');
    await browser.waitFor("document.querySelector('#homehq-brightness:enabled')");
    await browser.evaluate(`(() => {
      const slider = document.querySelector('#homehq-brightness');
      slider.value = '72';
      slider.dispatchEvent(new Event('input', { bubbles: true }));
    })()`);
    await browser.clickText('Calendar', 'nav');
    await browser.evaluate('window.homeHQHiddenUntil = Date.now() + 250');
    await browser.waitFor('Date.now() >= window.homeHQHiddenUntil');
    assert.equal(fixture.calls.filter(call => call.path === '/api/settings/action').length, 0);
    assert.equal(await browser.evaluate("document.querySelector('#homehq-brightness').value"), '72');

    await browser.clickText('Settings', 'nav');
    await waitForFixtureCondition(() => fixture.calls.some(call => call.path === '/api/settings/action' && call.search.includes('level=72')));
    assert.equal(fixture.calls.filter(call => call.path === '/api/settings/action').length, 1);
  });
});

test('Photos keep the same deck history when the page is hidden and resumed', async () => {
  const fixture = await startFixture();
  fixture.setPhotos(['one', 'two', 'three'].map((id, index) => ({
    id,
    url: `data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='160' height='90'%3E%3Crect width='160' height='90' fill='%23${['345446', '9a4c38', '365b89'][index]}'/%3E%3C/svg%3E`,
    thumbnailUrl: `data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='80' height='45'%3E%3Crect width='80' height='45' fill='%23${['345446', '9a4c38', '365b89'][index]}'/%3E%3C/svg%3E`,
    width: 160,
    height: 90,
    fav: false,
  })));
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('Photos', 'nav');
    await browser.waitFor("document.querySelector('#view-photos [data-testid=slideshow-slide] img[data-primary-image=true]')");
    const first = await browser.evaluate("document.querySelector('#view-photos [data-testid=slideshow-slide] img[data-primary-image=true]').getAttribute('src')");
    await browser.evaluate("document.querySelector('#view-photos button[aria-label=\"Next photo\"]').click()");
    await browser.waitFor("(() => { const image = document.querySelector('#view-photos [data-testid=slideshow-slide] img[data-primary-image=true]'); return image?.complete && image.naturalWidth > 0 && image.currentSrc === image.src; })()");
    const second = await browser.evaluate("document.querySelector('#view-photos [data-testid=slideshow-slide] img[data-primary-image=true]').getAttribute('src')");
    await browser.clickText('Calendar', 'nav');
    await browser.clickText('Photos', 'nav');
    assert.equal(await browser.evaluate("document.querySelector('#view-photos [data-testid=slideshow-slide] img[data-primary-image=true]').getAttribute('src')"), second);
    await browser.evaluate("document.querySelector('#view-photos button[aria-label=\"Previous photo\"]').click()");
    await browser.waitFor(`(() => { const image = document.querySelector('#view-photos [data-testid=slideshow-slide] img[data-primary-image=true]'); return image?.getAttribute('src') === ${JSON.stringify(first)} && image.complete && image.naturalWidth > 0 && image.currentSrc === image.src; })()`);
    assert.equal(await browser.evaluate("document.querySelector('#view-photos [data-testid=slideshow-slide] img[data-primary-image=true]').getAttribute('src')"), first);
  });
});

test('Photo upload serializes a delayed start across closing and reopening', async () => {
  const fixture = await startFixture();
  fixture.holdUploadStarts(true);
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('Photos', 'nav');
    await browser.clickText('Upload photo', '#view-photos');
    await waitForFixtureCall(fixture, call => call.path === '/api/photos/upload-session' && call.method === 'POST');
    await browser.evaluate(`document.querySelector('#floating-dialog [aria-label="Close upload"]').click()`);
    await browser.clickText('Upload photo', '#view-photos');
    await new Promise(resolve => setTimeout(resolve, 200));
    assert.equal(fixture.calls.filter(call => call.path === '/api/photos/upload-session' && call.method === 'POST').length, 1);
    fixture.releaseUploadStarts();
    await browser.waitFor("document.querySelector('#floating-dialog svg[aria-label=\"Scan to open photo upload\"]')");
    const commands = fixture.calls.filter(call => call.path === '/api/photos/upload-session' && call.method !== 'GET');
    assert.deepEqual(commands.map(call => call.method), ['POST', 'DELETE', 'POST']);
    assert.equal(new URLSearchParams(commands[1].search).get('sessionId'), 'upload-1');
    await browser.evaluate(`document.querySelector('#floating-dialog [aria-label="Close upload"]').click()`);
    await waitForFixtureCondition(() => fixture.calls.some(call => call.method === 'DELETE' && call.search.includes('upload-2')));
  });
});

test('Photo upload shows a code, replaces the session, and refreshes Gallery after a commit', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('Photos', 'nav');
    await browser.clickText('Gallery', '#view-photos');
    const closeAppearance = label => browser.evaluate(`(() => {
      const button = document.querySelector('#floating-dialog [aria-label="' + ${JSON.stringify(label)} + '"]');
      const style = getComputedStyle(button);
      return [button.textContent.trim(), style.width, style.height, style.borderRadius, style.backgroundColor];
    })()`);
    const galleryClose = await closeAppearance('Close Gallery');
    await browser.clickText('Upload photo', '#floating-dialog');
    await browser.waitFor("document.querySelector('#floating-dialog svg[aria-label=\"Scan to open photo upload\"]')");
    assert.deepEqual(await closeAppearance('Close upload'), galleryClose);
    const panel = await browser.evaluate(`(() => {
      const dialog = document.querySelector('#floating-dialog');
      const surface = dialog.querySelector('section');
      const bounds = dialog.getBoundingClientRect();
      const wifi = dialog.querySelector('ol li:first-child');
      const qr = dialog.querySelector('[aria-label="Scan to open photo upload"]');
      const wifiText = document.createRange();
      wifiText.selectNodeContents(wifi.firstElementChild);
      return {
        steps: Array.from(dialog.querySelectorAll('ol li'), item => item.textContent),
        text: dialog.textContent,
        links: dialog.querySelectorAll('a').length,
        paper: getComputedStyle(surface).backgroundColor,
        accent: getComputedStyle(dialog.querySelector('[role="timer"]')).backgroundColor,
        fits: bounds.top >= 0 && bounds.bottom <= innerHeight && dialog.scrollHeight <= dialog.clientHeight,
        wifiLines: wifiText.getClientRects().length,
        wifiAboveCode: wifi.getBoundingClientRect().bottom <= qr.getBoundingClientRect().top,
        wifiBackground: getComputedStyle(wifi).backgroundColor,
        receipt: dialog.textContent.includes('Upload received'),
      };
    })()`);
    assert.deepEqual(panel.steps, ['Connect your phone to the same Wi-Fi as the frame', 'Scan the QR code with your camera', 'Choose photos', 'Send to frame']);
    assert.match(panel.text, /192\.168\.1\.10:8766/);
    assert.match(panel.text, /remaining/);
    assert.equal(panel.links, 0);
    assert.equal(panel.paper, 'rgb(251, 249, 244)');
    assert.equal(panel.accent, 'rgb(255, 196, 92)');
    assert.equal(panel.fits, true);
    assert.equal(panel.wifiLines, 1);
    assert.equal(panel.wifiAboveCode, true);
    assert.equal(panel.wifiBackground, 'rgb(17, 17, 17)');
    assert.equal(panel.receipt, false);
    if (process.env.HOMEHQ_LAYOUT_SCREENSHOT_DIR) {
      await mkdir(process.env.HOMEHQ_LAYOUT_SCREENSHOT_DIR, { recursive: true });
      await browser.screenshot(join(process.env.HOMEHQ_LAYOUT_SCREENSHOT_DIR, 'frame-photo-upload.png'));
    }
    const allStepsFit = () => browser.evaluate(`(() => {
      const dialog = document.querySelector('#floating-dialog');
      return dialog.scrollWidth === dialog.clientWidth && Array.from(dialog.querySelectorAll('ol li')).every(step => {
        const row = step.getBoundingClientRect();
        const text = document.createRange();
        text.selectNodeContents(step);
        return getComputedStyle(step).listStylePosition === 'inside' &&
          Array.from(text.getClientRects()).every(rect => rect.left >= row.left && rect.right <= row.right);
      });
    })()`);
    assert.equal(await allStepsFit(), true);
    await browser.send('Emulation.setDeviceMetricsOverride', { width: 480, height: 800, deviceScaleFactor: 1, mobile: false });
    assert.equal(await allStepsFit(), true);
    assert.equal(await browser.evaluate(`(() => {
      const dialog = document.querySelector('#floating-dialog');
      return dialog.scrollHeight <= dialog.clientHeight;
    })()`), true);
    if (process.env.HOMEHQ_LAYOUT_SCREENSHOT_DIR) {
      await browser.screenshot(join(process.env.HOMEHQ_LAYOUT_SCREENSHOT_DIR, 'frame-photo-upload-narrow.png'));
    }
    await browser.send('Emulation.setDeviceMetricsOverride', { width: 1280, height: 800, deviceScaleFactor: 1, mobile: false });
    await browser.evaluate(`(() => {
      const time = new Date(2026, 11, 30, 15, 0);
      for (let second = 0; second < 130; second++) {
        window.dispatchEvent(new CustomEvent('homehq-test-clock', { detail: time }));
      }
    })()`);
    assert.equal(await browser.evaluate("document.querySelector('#floating-dialog')?.open"), true);
    assert.equal(await browser.evaluate('location.hash'), '#photos');
    await browser.clickText('New code', '#floating-dialog');
    await waitForFixtureCondition(() => fixture.calls.filter(call => call.path === '/api/photos/upload-session' && call.method === 'POST').length === 2);
    fixture.setPhotos(photoSet('uploaded', 1));
    fixture.setUploadRevision(1);
    await browser.waitFor("[...document.querySelectorAll('#floating-dialog [role=status]')].some(status => status.textContent.includes('Upload received'))");
    assert.equal(await browser.evaluate("Boolean(document.querySelector('#floating-dialog svg[aria-label=\"Scan to open photo upload\"]'))"), true);
    await browser.waitFor("document.querySelector('#view-photos [data-testid=slideshow-slide] img[data-primary-image=true]')");
    await browser.evaluate(`document.querySelector('#floating-dialog [aria-label="Close upload"]').click()`);
    const close = await waitForFixtureCall(fixture, call => call.path === '/api/photos/upload-session' && call.method === 'DELETE');
    assert.equal(new URLSearchParams(close.search).get('sessionId'), 'upload-2');
    await browser.clickText('Gallery', '#view-photos');
    await browser.waitFor("document.querySelectorAll('#floating-dialog [data-testid=photo-thumbnail]').length === 1");
  });
});

test('Gallery favourite actions work and Ambient keeps an independent Auto deck', async () => {
  const fixture = await startFixture();
  const records = photoSet('independent', 4).map((photo, index) => ({
    ...photo,
    date: `2024-12-${String(26 + index).padStart(2, '0')}`,
  }));
  fixture.setPhotos(records);
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('Photos', 'nav');
    await browser.waitFor("document.querySelector('#view-photos [data-testid=slideshow-slide][data-layout] img[data-primary-image=true]')");
    await browser.clickText('Polaroid', '#view-photos [aria-label="Photo layout"]');
    await browser.waitFor("document.querySelector('#view-photos [data-testid=slideshow-slide][data-layout=polaroid]')");
    const photosSource = await browser.evaluate("document.querySelector('#view-photos [data-primary-image=true]').getAttribute('src')");

    await browser.clickText('Gallery', '#view-photos');
    await browser.waitFor("document.querySelector('#floating-dialog')?.open");
    const gallery = await browser.evaluate(`(() => ({
      photoCount: document.querySelectorAll('#floating-dialog [data-testid=photo-thumbnail]').length,
    }))()`);
    assert.equal(gallery.photoCount, records.length);
    assert.equal(await browser.evaluate("document.querySelector('#floating-dialog').textContent.includes('Upload photo')"), true);
    await browser.evaluate(`document.querySelector('#floating-dialog [data-testid=photo-thumbnail]').click()`);
    await browser.clickText('Add favourite', '#floating-dialog');
    await browser.waitFor("document.querySelector('#floating-dialog').textContent.includes('Remove favourite')");
    await browser.evaluate("document.querySelector('#floating-dialog [data-testid=gallery-close]').click()");

    await browser.clickText('Today', 'nav');
    await browser.evaluate("window.dispatchEvent(new CustomEvent('homehq-test-clock', { detail: new Date(2026, 11, 30, 16, 11) }))");
    await browser.evaluate(`(() => {
      const nativeSetInterval = window.setInterval.bind(window);
      const nativeClearInterval = window.clearInterval.bind(window);
      const activePixelShifts = new Map();
      window.setInterval = (callback, delay, ...args) => {
        const id = nativeSetInterval(callback, delay, ...args);
        if (delay === 60000) activePixelShifts.set(id, callback);
        return id;
      };
      window.clearInterval = id => {
        activePixelShifts.delete(id);
        nativeClearInterval(id);
      };
      window.homeHQActivePixelShifts = activePixelShifts;
    })()`);
    const point = await browser.evaluate(`(() => {
      const rect = document.querySelector('#view-home [data-testid=today-clock]').getBoundingClientRect();
      return { x: rect.x + rect.width / 2, y: rect.y + rect.height / 2 };
    })()`);
    await browser.send('Input.dispatchMouseEvent', { type: 'mousePressed', ...point, button: 'left', clickCount: 1 });
    await browser.send('Input.dispatchMouseEvent', { type: 'mouseReleased', ...point, button: 'left', clickCount: 1 });
    await browser.send('Input.dispatchMouseEvent', { type: 'mousePressed', ...point, button: 'left', clickCount: 2 });
    await browser.send('Input.dispatchMouseEvent', { type: 'mouseReleased', ...point, button: 'left', clickCount: 2 });
    await browser.waitFor("document.querySelector('#ambient [data-testid=slideshow-slide][data-layout] img[data-primary-image=true]')");
    const ambient = await browser.evaluate(`(() => ({
      layout: document.querySelector('#ambient [data-testid=slideshow-slide]').dataset.layout,
      source: document.querySelector('#ambient [data-primary-image=true]').getAttribute('src'),
    }))()`);
    assert.ok(['cover', 'pair', 'collage', 'polaroid'].includes(ambient.layout));
    await browser.waitFor('window.homeHQActivePixelShifts.size === 1');
    const initialTransform = await browser.evaluate("document.querySelector('#ambient [data-testid=ambient-pixel-shift]').style.transform");
    await browser.evaluate('[...window.homeHQActivePixelShifts.values()][0]()');
    assert.notEqual(await browser.evaluate("document.querySelector('#ambient [data-testid=ambient-pixel-shift]').style.transform"), initialTransform);

    await browser.evaluate("document.querySelector('#ambient').click()");
    await browser.waitFor('window.homeHQActivePixelShifts.size === 0');
    await browser.clickText('Photos', 'nav');
    assert.equal(await browser.evaluate("document.querySelector('#view-photos [data-testid=slideshow-slide]').dataset.layout"), 'polaroid');
    assert.equal(await browser.evaluate("document.querySelector('#view-photos [data-primary-image=true]').getAttribute('src')"), photosSource);

    await browser.clickText('Today', 'nav');
    const secondPoint = await browser.evaluate(`(() => {
      const rect = document.querySelector('#view-home [data-testid=today-clock]').getBoundingClientRect();
      return { x: rect.x + rect.width / 2, y: rect.y + rect.height / 2 };
    })()`);
    await browser.send('Input.dispatchMouseEvent', { type: 'mousePressed', ...secondPoint, button: 'left', clickCount: 1 });
    await browser.send('Input.dispatchMouseEvent', { type: 'mouseReleased', ...secondPoint, button: 'left', clickCount: 1 });
    await browser.send('Input.dispatchMouseEvent', { type: 'mousePressed', ...secondPoint, button: 'left', clickCount: 2 });
    await browser.send('Input.dispatchMouseEvent', { type: 'mouseReleased', ...secondPoint, button: 'left', clickCount: 2 });
    await browser.waitFor("document.querySelector('#ambient [data-testid=slideshow-slide][data-layout] img[data-primary-image=true]')");
    await browser.waitFor('window.homeHQActivePixelShifts.size === 1');
    assert.equal(await browser.evaluate("document.querySelector('#ambient [data-primary-image=true]').getAttribute('src')"), ambient.source);
  });
});

test('Photos remove deleted photos from current, queue, and history before resume', async () => {
  const fixture = await startFixture();
  const records = ['removed', 'kept-one', 'kept-two'].map((id, index) => {
    const color = ['345446', '9a4c38', '365b89'][index];
    const image = size => `data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='${size}' height='${Math.round(size * 9 / 16)}'%3E%3Crect width='100%25' height='100%25' fill='%23${color}'/%3E%3C/svg%3E`;
    return { id, url: image(160), thumbnailUrl: image(80), width: 160, height: 90, fav: false, date: `2026-12-${30 - index}` };
  });
  fixture.setPhotos(records);
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('Photos', 'nav');
    await browser.waitFor("document.querySelector('#view-photos [data-testid=slideshow-slide] img[data-primary-image=true]')");
    const historySource = await browser.evaluate("document.querySelector('#view-photos [data-testid=slideshow-slide] img[data-primary-image=true]').getAttribute('src')");
    const removed = records.find(photo => photo.url === historySource);
    assert.ok(removed);
    await browser.evaluate("document.querySelector('#view-photos button[aria-label=\"Next photo\"]').click()");
    await browser.waitFor("(() => { const image = document.querySelector('#view-photos [data-testid=slideshow-slide] img[data-primary-image=true]'); return image?.complete && image.naturalWidth > 0 && image.currentSrc === image.src; })()");

    await browser.clickText('Gallery', '#view-photos');
    await browser.waitFor("document.querySelector('#floating-dialog')?.open");
    await browser.evaluate(`document.querySelectorAll('#floating-dialog [data-testid=photo-thumbnail]')[${records.indexOf(removed)}].click()`);
    await browser.clickText('Delete photo', '#floating-dialog');
    await browser.clickText('Delete photo', '#floating-dialog');
    await browser.waitFor("document.querySelectorAll('#floating-dialog [data-testid=photo-thumbnail]').length === 2");
    await browser.evaluate("document.querySelector('#floating-dialog [data-testid=gallery-close]').click()");
    await browser.waitFor(`!([...document.querySelectorAll('#view-photos img')].some(image => image.getAttribute('src') === ${JSON.stringify(removed.url)}))`);
    await browser.clickText('Calendar', 'nav');
    await browser.clickText('Photos', 'nav');
    await browser.waitFor("document.querySelector('#view-photos [data-testid=slideshow-slide] img[data-primary-image=true]')");
    assert.equal(await browser.evaluate(`[...document.querySelectorAll('#view-photos img')].some(image => image.getAttribute('src') === ${JSON.stringify(removed.url)})`), false);

      await browser.evaluate("document.querySelector('#view-photos button[aria-label=\"Previous photo\"]').click()");
    assert.equal(await browser.evaluate(`[...document.querySelectorAll('#view-photos img')].some(image => image.getAttribute('src') === ${JSON.stringify(removed.url)})`), false);
    for (let index = 0; index < 6; index++) {
      await browser.evaluate("document.querySelector('#view-photos button[aria-label=\"Next photo\"]').click()");
      assert.equal(await browser.evaluate(`[...document.querySelectorAll('#view-photos img')].some(image => image.getAttribute('src') === ${JSON.stringify(removed.url)})`), false);
    }
  });
});

async function deletePhotoFromGallery(browser, photo) {
  await browser.clickText('Gallery', '#view-photos');
  await browser.waitFor("document.querySelector('#floating-dialog')?.open");
  await browser.evaluate(`(() => {
    const thumbnail = [...document.querySelectorAll('#floating-dialog [data-testid=photo-thumbnail]')]
      .find(button => button.querySelector('img')?.getAttribute('src') === ${JSON.stringify(photo.thumbnailUrl)});
    thumbnail?.click();
  })()`);
  await browser.clickText('Delete photo', '#floating-dialog');
  await browser.clickText('Delete photo', '#floating-dialog');
  await browser.waitFor(`document.querySelectorAll('#floating-dialog [data-testid=photo-thumbnail]').length === ${photo._remainingCount}`);
  await browser.evaluate("document.querySelector('#floating-dialog [data-testid=gallery-close]').click()");
}

function photoSet(prefix, count) {
  return Array.from({ length: count }, (_, index) => {
    const color = ['345446', '9a4c38', '365b89', '93733c'][index];
    const image = size => `data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='${size}' height='${Math.round(size * 9 / 16)}'%3E%3Crect width='100%25' height='100%25' fill='%23${color}'/%3E%3C/svg%3E`;
    return { id: `${prefix}-${index}`, url: image(160), thumbnailUrl: image(80), width: 160, height: 90, fav: false };
  });
}

test('Pair history falls back to Cover after one photo is deleted', async () => {
  const fixture = await startFixture();
  const records = photoSet('pair', 4);
  fixture.setPhotos(records);
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('Photos', 'nav');
    await browser.clickText('Pair', '#view-photos [aria-label="Photo layout"]');
    await browser.waitFor("document.querySelector('#view-photos [data-testid=slideshow-slide][data-layout=pair]')");
    const historicalSource = (await browser.evaluate(`([...document.querySelectorAll('#view-photos [data-testid=slideshow-slide] img[data-primary-image=true]')]
      .map(image => image.getAttribute('src')))`))[0];
    const removed = records.find(photo => photo.url === historicalSource);
    assert.ok(removed);
    await browser.evaluate("document.querySelector('#view-photos button[aria-label=\"Next photo\"]').click()");
    await browser.waitFor("document.querySelectorAll('#view-photos [data-testid=slideshow-slide][data-layout=pair]').length > 0");

    await deletePhotoFromGallery(browser, { ...removed, _remainingCount: records.length - 1 });
    await browser.clickText('Calendar', 'nav');
    await browser.clickText('Photos', 'nav');
    await browser.evaluate("document.querySelector('#view-photos button[aria-label=\"Previous photo\"]').click()");
    await browser.waitFor("(() => { const slide = document.querySelector('#view-photos [data-testid=slideshow-slide][data-layout=cover]'); const image = slide?.querySelector('img[data-primary-image=true]'); return image?.complete && image.naturalWidth > 0 && image.currentSrc === image.src; })()");
    assert.equal(await browser.evaluate("document.querySelector('#view-photos [data-testid=slideshow-slide] img[data-primary-image=true]')?.getAttribute('src') !== null"), true);
  });
});

test('Collage current and history recalculate to Pair after a shared photo is deleted', async () => {
  const fixture = await startFixture();
  const records = photoSet('collage', 4);
  fixture.setPhotos(records);
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('Photos', 'nav');
    await browser.clickText('Collage', '#view-photos [aria-label="Photo layout"]');
    await browser.waitFor("document.querySelector('#view-photos [data-testid=slideshow-slide][data-layout=collage]')");
    const historySources = await browser.evaluate(`([...document.querySelectorAll('#view-photos [data-testid=slideshow-slide] img[data-primary-image=true]')]
      .map(image => image.getAttribute('src')))`);
    await browser.evaluate("document.querySelector('#view-photos button[aria-label=\"Next photo\"]').click()");
    await browser.waitFor("document.querySelector('#view-photos [data-testid=slideshow-slide]')?.dataset.layout === 'collage'");
    const currentSources = await browser.evaluate(`([...document.querySelectorAll('#view-photos [data-testid=slideshow-slide] img[data-primary-image=true]')]
      .map(image => image.getAttribute('src')))`);
    const sharedSource = historySources.find(source => currentSources.includes(source));
    assert.ok(sharedSource, JSON.stringify({ historySources, currentSources }));
    const removed = records.find(photo => photo.url === sharedSource);
    assert.ok(removed);

    await deletePhotoFromGallery(browser, { ...removed, _remainingCount: records.length - 1 });
    await browser.waitFor("document.querySelector('#view-photos [data-testid=slideshow-slide]')?.dataset.layout === 'pair'");
    await browser.clickText('Calendar', 'nav');
    await browser.clickText('Photos', 'nav');
    await browser.waitFor("document.querySelector('#view-photos [data-testid=slideshow-slide]')?.dataset.layout === 'pair'");
    await browser.evaluate("document.querySelector('#view-photos button[aria-label=\"Previous photo\"]').click()");
    await browser.waitFor("document.querySelector('#view-photos [data-testid=slideshow-slide]')?.dataset.layout === 'pair'");
    assert.equal(await browser.evaluate("document.querySelectorAll('#view-photos [data-testid=slideshow-slide] img[data-primary-image=true]').length"), 2);
  });
});

test('Photos cancel hidden image callbacks and fallback timers, then reveal on resume', async () => {
  const fixture = await startFixture();
  fixture.setPhotos([{
    id: 'slow-photo',
    url: '/slow.svg',
    thumbnailUrl: 'data:image/svg+xml,%3Csvg xmlns="http://www.w3.org/2000/svg" width="80" height="45"/%3E',
    width: 160,
    height: 90,
    fav: false,
  }]);
  await withFixtureDashboard(fixture, async browser => {
    await browser.evaluate(`(() => {
      window.homeHQRevealTimers = { created: [], cleared: [] };
      const set = window.setTimeout.bind(window);
      const clear = window.clearTimeout.bind(window);
      window.setTimeout = (callback, delay, ...args) => {
        const handle = set(callback, delay, ...args);
        if (delay === 2500) window.homeHQRevealTimers.created.push(handle);
        return handle;
      };
      window.clearTimeout = handle => {
        window.homeHQRevealTimers.cleared.push(handle);
        clear(handle);
      };
    })()`);
    await browser.clickText('Photos', 'nav');
    await browser.waitFor("document.querySelector('#view-photos [data-testid=slideshow-slide] img[data-primary-image=true]')?.getAttribute('src') === '/slow.svg'");
    await waitForFixtureCondition(() => fixture.slowPhotoCount > 0);
    await browser.clickText('Calendar', 'nav');
    await browser.evaluate('window.homeHQHiddenUntil = Date.now() + 2600');
    await browser.waitFor('Date.now() >= window.homeHQHiddenUntil');
    const hiddenReveal = await browser.evaluate(`(() => ({
      visible: document.querySelector('#view-photos [data-testid=slideshow-slide]')?.dataset.revealed === 'true',
      timers: window.homeHQRevealTimers,
      hidden: document.querySelector('#view-photos').hidden,
    }))()`);
    assert.equal(hiddenReveal.visible, false, JSON.stringify(hiddenReveal));
    fixture.releaseSlowPhotos();
    await browser.waitFor("document.querySelector('#view-photos [data-testid=slideshow-slide] img[data-primary-image=true]').complete");
    assert.equal(await browser.evaluate("document.querySelector('#view-photos [data-testid=slideshow-slide]')?.dataset.revealed === 'true'"), false);
    await browser.clickText('Photos', 'nav');
    await browser.waitFor("document.querySelector('#view-photos [data-testid=slideshow-slide]')?.dataset.revealed === 'true'");
    assert.equal(await browser.evaluate("document.querySelector('#view-photos [data-testid=slideshow-slide] img[data-primary-image=true]').naturalWidth"), 160);
  });
});

test('Night dashboard returns to the scheduled screensaver at 4:11 PM', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.evaluate("window.dispatchEvent(new CustomEvent('homehq-test-clock', { detail: new Date(2026, 11, 30, 16, 11) }))");
    const point = await browser.evaluate(`(() => {
      const rect = document.querySelector('#railClock').getBoundingClientRect();
      return { x: rect.x + rect.width / 2, y: rect.y + rect.height / 2 };
    })()`);
    await browser.send('Input.dispatchMouseEvent', { type: 'mousePressed', ...point, button: 'left', clickCount: 1 });
    await new Promise(resolve => setTimeout(resolve, 900));
    await browser.send('Input.dispatchMouseEvent', { type: 'mouseReleased', ...point, button: 'left', clickCount: 1 });
    await browser.waitFor("document.querySelector('#stage').dataset.mode === 'nightdash'");
    await browser.evaluate(`for (let second = 0; second < 20; second++) {
      window.dispatchEvent(new CustomEvent('homehq-test-clock', { detail: new Date(2026, 11, 30, 16, 11) }));
    }`);
    await browser.waitFor("document.querySelector('#stage').dataset.mode === 'ambient'");
  });
});

test('Today auto-return keeps the full 120 second idle countdown', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('Settings', 'nav');
    await browser.evaluate(`(() => {
      const delay = document.querySelector('#screensaver-delay');
      delay.value = '2';
      delay.dispatchEvent(new Event('input', { bubbles: true }));
      document.querySelector('#ambient-start').value = '06:00';
      document.querySelector('#ambient-start').dispatchEvent(new Event('input', { bubbles: true }));
      document.querySelector('#night-start').value = '22:00';
      document.querySelector('#night-start').dispatchEvent(new Event('input', { bubbles: true }));
    })()`);
    await browser.clickText('Save display', '#view-settings');
    await browser.evaluate(`(() => {
      window.homeHQTestNow = new Date(2026, 11, 30, 8, 0, 0);
      window.homeHQTestIdleTick = () => window.dispatchEvent(new CustomEvent('homehq-test-clock', { detail: window.homeHQTestNow }));
    })()`);
    await browser.clickText('Calendar', 'nav');
    await browser.evaluate(`for (let second = 0; second < 60; second++) window.homeHQTestIdleTick()`);
    await browser.waitFor("!document.querySelector('#view-home').hidden");
    assert.equal(await browser.evaluate("document.querySelector('#stage').dataset.mode"), 'day');
    await browser.evaluate(`for (let second = 0; second < 59; second++) window.homeHQTestIdleTick()`);
    assert.equal(await browser.evaluate("document.querySelector('#stage').dataset.mode"), 'day');
    await browser.evaluate('window.homeHQTestIdleTick()');
    await browser.waitFor("document.querySelector('#stage').dataset.mode === 'ambient'");
    assert.equal(await browser.evaluate("document.querySelector('#stage').dataset.pageView"), 'home');
  });
});

test('screensaver hides covered controls and restores focus to a visible rail control', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.evaluate("window.dispatchEvent(new CustomEvent('homehq-test-clock', { detail: new Date(2026, 11, 30, 16, 11) }))");
    await browser.clickText('Calendar', 'nav');
    await browser.clickText('Today', 'nav');
    await browser.evaluate("document.querySelector('#view-home [data-testid=today-clock]').click()");
    await browser.waitFor("document.activeElement?.id === 'ambient'");
    const state = await browser.evaluate(`(() => {
      const skip = document.querySelector('a[href="#page-host"]');
      skip.focus();
      return {
      mainInert: document.querySelector('#page-host').inert,
      mainHidden: document.querySelector('#page-host').getAttribute('aria-hidden'),
      railInert: document.querySelector('#rail').inert,
      railHidden: document.querySelector('#rail').getAttribute('aria-hidden'),
      skipInert: skip.inert,
      skipHidden: skip.getAttribute('aria-hidden'),
      skipFocused: document.activeElement === skip,
      skipZ: Number(getComputedStyle(skip).zIndex),
      saverZ: Number(getComputedStyle(document.querySelector('#ambient')).zIndex),
    }; })()`);
    assert.deepEqual({ mainInert: state.mainInert, mainHidden: state.mainHidden, railInert: state.railInert, railHidden: state.railHidden },
      { mainInert: true, mainHidden: 'true', railInert: true, railHidden: 'true' });
    assert.equal(state.skipInert, true);
    assert.equal(state.skipHidden, 'true');
    assert.equal(state.skipFocused, false);
    assert.ok(state.skipZ < state.saverZ, JSON.stringify(state));
    await browser.send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Tab', code: 'Tab', windowsVirtualKeyCode: 9 });
    await browser.send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Tab', code: 'Tab', windowsVirtualKeyCode: 9 });
    assert.equal(await browser.evaluate("document.activeElement?.getAttribute('href') === '#page-host'"), false);
    await browser.evaluate("document.querySelector('#ambient').click()");
    await browser.waitFor("document.activeElement?.matches('#rail [aria-current=page], #railClock')");
    assert.equal(await browser.evaluate("document.activeElement.closest('#rail') !== null"), true);
  });
});

test('Night keyboard wake resets idle and returns to Night after a full 20 seconds', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    const screens = await enterAmbientThenScheduledNight(browser);
    assert.ok(screens.night.length > 0);
    const skip = await browser.evaluate(`(() => {
      const link = document.querySelector('a[href="#page-host"]');
      link.focus();
      return {
        inert: link.inert,
        hidden: link.getAttribute('aria-hidden'),
        focused: document.activeElement === link,
        z: Number(getComputedStyle(link).zIndex),
        saverZ: Number(getComputedStyle(document.querySelector('#night')).zIndex),
      };
    })()`);
    assert.deepEqual({ inert: skip.inert, hidden: skip.hidden, focused: skip.focused }, { inert: true, hidden: 'true', focused: false });
    assert.ok(skip.z < skip.saverZ, JSON.stringify(skip));

    await browser.evaluate("document.querySelector('#night').focus()");
    await browser.send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Tab', code: 'Tab', windowsVirtualKeyCode: 9 });
    await browser.send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Tab', code: 'Tab', windowsVirtualKeyCode: 9 });
    assert.equal(await browser.evaluate("document.activeElement?.getAttribute('href') === '#page-host'"), false);
    await browser.evaluate("document.querySelector('#night').focus()");
    await browser.send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13 });
    await browser.send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13 });
    await browser.waitFor("document.querySelector('#stage').dataset.mode === 'nightdash'");
    const beforeReturn = await browser.evaluate(`(() => {
      for (let second = 0; second < 19; second++) window.homeHQTestIdleTick();
      return document.querySelector('#stage').dataset.mode;
    })()`);
    assert.equal(beforeReturn, 'nightdash');
    await browser.evaluate('window.homeHQTestIdleTick()');
    await browser.waitFor("document.querySelector('#stage').dataset.mode === 'night'");
    assert.equal(await browser.evaluate("document.querySelector('#stage').dataset.mode"), 'night');
  });
});

test('toast markup is displayed as text and cannot create elements', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    const result = await browser.evaluate(`(() => {
      const message = '<img src=x onerror=alert(1)> & hello';
      window.dispatchEvent(new CustomEvent('homehq-test-toast', { detail: message }));
      return message;
    })()`);
    await browser.waitFor("document.querySelector('#toasts').textContent.includes('<img src=x onerror=alert(1)> & hello')");
    const toast = await browser.evaluate(`(() => ({
        text: document.querySelector('#toasts').textContent.trim(),
        images: document.querySelectorAll('#toasts img').length,
      }))()`);
    assert.equal(result, '<img src=x onerror=alert(1)> & hello');
    assert.deepEqual(toast, { text: result, images: 0 });
  });
});

test('Today clock opens the scheduled Screensaver in daytime and at night', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.evaluate(`(() => {
      window.homeHQTestClock = (day, hour, minute) => window.dispatchEvent(new CustomEvent('homehq-test-clock', {
        detail: new Date(2026, 11, day, hour, minute),
      }));
      window.homeHQTestClock(30, 16, 11);
    })()`);
    const point = await browser.evaluate(`(() => {
      const rect = document.querySelector('#view-home [data-testid=today-clock]').getBoundingClientRect();
      return { x: rect.x + rect.width / 2, y: rect.y + rect.height / 2 };
    })()`);
    await browser.send('Emulation.setTouchEmulationEnabled', { enabled: true, maxTouchPoints: 1 });
    try {
      for (let tap = 0; tap < 2; tap++) {
        await browser.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ ...point, id: 1 }] });
        await browser.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] });
      }
    } finally {
      await browser.send('Emulation.setTouchEmulationEnabled', { enabled: false, maxTouchPoints: 0 });
    }
    await browser.waitFor("document.querySelector('#stage').dataset.mode === 'ambient'");
    await browser.evaluate('window.homeHQTestClock(30, 21, 59)');
    assert.equal(await browser.evaluate("document.querySelector('#stage').dataset.mode"), 'ambient');
    await browser.evaluate("document.querySelector('#ambient').click()");
    await browser.waitFor("document.querySelector('#stage').dataset.mode === 'day'");
    assert.equal(await browser.evaluate("document.querySelector('#view-home').hidden"), false);

    await browser.evaluate(`(() => {
      window.homeHQTestClock(30, 22, 0);
      document.querySelector('#view-home [data-testid=today-clock]').click();
    })()`);
    await browser.waitFor("document.querySelector('#stage').dataset.mode === 'night'");
    await browser.evaluate('window.homeHQTestClock(31, 5, 59)');
    assert.equal(await browser.evaluate("document.querySelector('#stage').dataset.mode"), 'night');
    await browser.evaluate('window.homeHQTestClock(31, 6, 0)');
    await browser.waitFor("document.querySelector('#stage').dataset.mode === 'ambient'");
  });
});

test('Night photos use the saved duration and return to the schedule or wake to Today', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('Settings', 'nav');
    assert.equal(await browser.evaluate("document.querySelector('#manual-ambient-minutes').value"), '30');
    for (const invalid of ['0', '121']) {
      assert.equal(await browser.evaluate(`(() => {
        const field = document.querySelector('#manual-ambient-minutes');
        field.value = '${invalid}';
        field.dispatchEvent(new Event('input', { bubbles: true }));
        return field.checkValidity();
      })()`), false);
    }
    await browser.evaluate(`(() => {
      const field = document.querySelector('#manual-ambient-minutes');
      field.value = '1';
      field.dispatchEvent(new Event('input', { bubbles: true }));
    })()`);
    await browser.clickText('Save display', '#view-settings');
    assert.equal(await browser.evaluate("JSON.parse(localStorage.getItem('homehq-display-schedule')).manualAmbientMinutes"), 1);
    await browser.evaluate(`(() => {
      window.setClock = (minute, second) => window.dispatchEvent(new CustomEvent('homehq-test-clock', {
        detail: new Date(2026, 11, 30, 23, minute, second),
      }));
      window.setClock(0, 0);
      document.querySelector('[data-go=home]').click();
      document.querySelector('[data-testid=today-clock]').click();
    })()`);
    await browser.waitFor("document.querySelector('#night')");
    await browser.clickText('Show photos', '#stage');
    await browser.waitFor("document.querySelector('#ambient')");
    await browser.evaluate('window.setClock(0, 59)');
    assert.equal(await browser.evaluate("document.querySelector('#stage').dataset.mode"), 'ambient');
    await browser.evaluate('window.setClock(1, 0)');
    await browser.waitFor("document.querySelector('#night')");
    await browser.clickText('Show photos', '#stage');
    await browser.waitFor("document.querySelector('#ambient')");
    await browser.evaluate("document.querySelector('#ambient').click(); window.setClock(1, 1)");
    await browser.waitFor("document.querySelector('#stage').dataset.mode === 'day' && !document.querySelector('#view-home').hidden");
  });
});

test('Today clock accepts double clicks and keyboard while rejecting incomplete gestures', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    const point = await browser.evaluate(`(() => {
      const rect = document.querySelector('#view-home [data-testid=today-clock]').getBoundingClientRect();
      return { x: rect.x + rect.width / 2, y: rect.y + rect.height / 2 };
    })()`);
    const mouse = (type, clickCount = 1) => browser.send('Input.dispatchMouseEvent', { type, ...point, button: 'left', clickCount });
    const click = async () => { await mouse('mousePressed'); await mouse('mouseReleased'); };
    await click();
    await new Promise(resolve => setTimeout(resolve, 450));
    await click();
    assert.equal(await browser.evaluate("document.querySelector('#stage').dataset.mode"), 'day');
    await mouse('mousePressed');
    await new Promise(resolve => setTimeout(resolve, 850));
    await mouse('mouseReleased');
    await click();
    assert.equal(await browser.evaluate("document.querySelector('#stage').dataset.mode"), 'day');
    await browser.evaluate("document.querySelector('[data-testid=today-clock]').dispatchEvent(new PointerEvent('pointercancel', { bubbles: true }))");
    await click();
    assert.equal(await browser.evaluate("document.querySelector('#stage').dataset.mode"), 'day');
    await mouse('mousePressed', 2);
    await mouse('mouseReleased', 2);
    await browser.waitFor("document.querySelector('#stage').dataset.mode !== 'day'");
    await browser.evaluate("document.querySelector('#ambient, #night').click()");
    await browser.waitFor("document.querySelector('#stage').dataset.mode === 'day' || document.querySelector('#stage').dataset.mode === 'nightdash'");
    await browser.evaluate("document.querySelector('[data-testid=today-clock]').focus()");
    await browser.send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13 });
    await browser.send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13 });
    await browser.waitFor("document.querySelector('#stage').dataset.mode === 'ambient' || document.querySelector('#stage').dataset.mode === 'night'");
  });
});

test('system brightness cancels a pending slider save', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('Settings', 'nav');
    await browser.waitFor("document.querySelector('#homehq-brightness:enabled')");
    await browser.evaluate(`(() => {
      const slider = document.querySelector('[data-testid=brightness-slider]');
      slider.value = '73';
      slider.dispatchEvent(new Event('input', { bubbles: true }));
      [...document.querySelectorAll('#view-settings button')]
        .find(button => button.textContent.includes('Use system brightness')).click();
    })()`);
    await waitForFixtureCall(fixture, call => call.path === '/api/settings/action' && call.search === '?action=brightness&level=0');
    await browser.waitFor("document.querySelector('[data-testid=brightness-field][aria-busy=false] [data-testid=brightness-output]')?.textContent === 'System'");
    const writes = fixture.calls.filter(call => call.path === '/api/settings/action');
    assert.deepEqual(writes.map(call => call.search), ['?action=brightness&level=0']);
  });
});

test('Settings scrolls with vertical touch and applies horizontal brightness slider input', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    const originalBrightness = await browser.evaluate(`fetch('/api/settings/brightness', { headers: { 'X-Home-HQ-Session': window.homeHQCalendarSession } })
      .then(response => response.json()).then(value => value.brightness)`);
    try {
      await browser.clickText('Settings', 'nav');
      await browser.waitFor("document.querySelector('#homehq-brightness:enabled')");
      const scroll = await browser.evaluate(`(() => {
        const page = document.querySelector('#view-settings');
        return { top: page.scrollTop, height: page.clientHeight, content: page.scrollHeight,
          overflow: getComputedStyle(page).overflowY, touchAction: getComputedStyle(page).touchAction };
      })()`);
      assert.ok(scroll.content > scroll.height, JSON.stringify(scroll));
      assert.equal(scroll.overflow, 'auto');
      assert.equal(scroll.touchAction, 'pan-y');

      await browser.touchSwipe({ x: 1260, y: 700 }, { x: 1260, y: 250 });
      await browser.waitFor("document.querySelector('#view-settings').scrollTop > 40");
      await browser.screenshot(join(tmpdir(), 'homehq-usability-settings-scroll.png'));
      await browser.touchSwipe({ x: 1260, y: 250 }, { x: 1260, y: 700 });
      await browser.waitFor("document.querySelector('#view-settings').scrollTop === 0");

      const slider = await browser.evaluate(`(() => {
        const input = document.querySelector('[data-testid=brightness-slider]');
        const rect = input.getBoundingClientRect();
        return { x: rect.x, y: rect.y + rect.height / 2, width: rect.width, value: Number(input.value) };
      })()`);
      await browser.touchSwipe(
        { x: slider.x + slider.width * 0.68, y: slider.y },
        { x: slider.x + slider.width * 0.32, y: slider.y },
      );
      await browser.waitFor(`Number(document.querySelector('[data-testid=brightness-slider]').value) < ${slider.value - 10}`);
      await waitForFixtureCondition(() => fixture.calls.some(call => call.path === '/api/settings/action'
        && Number(new URLSearchParams(call.search).get('level')) < originalBrightness - 10));
    } finally {
      await browser.evaluate(`(() => {
        const input = document.querySelector('[data-testid=brightness-slider]');
        if (!input) return;
        input.value = ${originalBrightness};
        input.dispatchEvent(new Event('input', { bubbles: true }));
        input.dispatchEvent(new Event('change', { bubbles: true }));
      })()`);
      await waitForFixtureCondition(() => fixture.calls.some(call => call.path === '/api/settings/action'
        && Number(new URLSearchParams(call.search).get('level')) === originalBrightness));
    }
  });
});

test('brightness applies without saving the display schedule', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('Settings', 'nav');
    await browser.waitFor("document.querySelector('#homehq-brightness:enabled')");

    await browser.evaluate(`document.querySelector('#homehq-brightness').focus()`);
    await browser.send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Home', code: 'Home', windowsVirtualKeyCode: 36 });
    await browser.send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Home', code: 'Home', windowsVirtualKeyCode: 36 });
    await browser.waitFor("document.querySelector('[data-testid=brightness-field][aria-busy=false] [data-testid=brightness-output]')?.textContent === '5%'", 8000)
      .catch(async failure => {
        const state = await browser.evaluate(`(() => ({ value: document.querySelector('#homehq-brightness')?.value,
          output: document.querySelector('[data-testid=brightness-output]')?.textContent,
          busy: document.querySelector('[data-testid=brightness-field]')?.getAttribute('aria-busy') }))()`);
        throw new Error(`${failure.message}; brightness state: ${JSON.stringify(state)}`);
      });
    const readBrightness = () => browser.evaluate(`
      fetch('/api/settings/brightness', { headers: { 'X-Home-HQ-Session': window.homeHQCalendarSession } })
        .then(response => response.json()).then(settings => settings.brightness)
    `);
    assert.equal(await readBrightness(), 5);

    await browser.clickText('Use system brightness', '#view-settings');
    await browser.waitFor("document.querySelector('[data-testid=brightness-field][aria-busy=false] [data-testid=brightness-output]')?.textContent === 'System'");
    assert.equal(await readBrightness(), 0);
    assert.equal(await browser.evaluate(`localStorage.getItem('homehq-display-schedule')`), null);
  });
});

test('Noticeboard greeting follows local time and keeps saved names, start times and visibility', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    const greeting = "document.querySelector('[data-testid=noticeboard-greeting]')";
    const form = 'form[aria-labelledby=noticeboard-greeting-title]';
    const switchInput = `document.querySelector('${form} [role=switch]')`;
    const expectGreeting = text => browser.waitFor(`${greeting}?.textContent.trim() === ${JSON.stringify(text)}`);
    const setTime = (hour, minute) => browser.evaluate(`window.dispatchEvent(new CustomEvent('homehq-test-clock', {
      detail: new Date(2026, 11, 30, ${hour}, ${minute})
    }))`);
    const fill = (labelText, value) => browser.evaluate(`(() => {
      const label = [...document.querySelectorAll('${form} label')]
        .find(label => label.textContent.trim() === ${JSON.stringify(labelText)});
      const input = label.querySelector('input');
      input.value = ${JSON.stringify(value)};
      input.dispatchEvent(new Event('input', { bubbles: true }));
    })()`);

    await setTime(5, 59);
    await expectGreeting('Good evening, Papa and Georgette');
    await setTime(6, 0);
    await expectGreeting('Good morning, Papa and Georgette');
    await setTime(12, 0);
    await expectGreeting('Good afternoon, Papa and Georgette');
    await setTime(18, 0);
    await expectGreeting('Good evening, Papa and Georgette');
    assert.equal(await browser.evaluate("document.fonts.load('36px Allura').then(faces => faces[0]?.status)"), 'loaded');
    await browser.waitFor("document.querySelectorAll('[data-testid=weather-preview-hour]').length === 4");
    assert.ok(await browser.evaluate(`(() => {
      const board = document.querySelector('#view-home');
      const forecast = [...board.querySelectorAll('[data-testid=weather-preview-hour]')].at(-1);
      return forecast.getBoundingClientRect().bottom <= board.getBoundingClientRect().bottom;
    })()`), 'the greeting and forecast fit together at 1280×800');

    await browser.clickText('Settings', 'nav');
    await fill('First name', '');
    await fill('Second name', 'Amélie');
    await fill('Morning starts', '07:15');
    await fill('Afternoon starts', '13:30');
    await fill('Evening starts', '13:30');
    await browser.clickText('Save greeting', form);
    await browser.waitFor(`document.querySelector('${form} [role=alert]')?.textContent.includes('start times in order')`);
    await fill('Evening starts', '20:30');
    await browser.clickText('Save greeting', form);
    await browser.clickText('Today', 'nav');
    await setTime(7, 14);
    await expectGreeting('Good evening, Amélie');
    await setTime(7, 15);
    await expectGreeting('Good morning, Amélie');
    await setTime(13, 30);
    await expectGreeting('Good afternoon, Amélie');

    await browser.send('Page.reload', { ignoreCache: true });
    await browser.waitFor(`${greeting}?.textContent.includes('Amélie')`);
    await setTime(20, 29);
    await expectGreeting('Good afternoon, Amélie');
    await setTime(20, 30);
    await expectGreeting('Good evening, Amélie');

    await browser.clickText('Settings', 'nav');
    await fill('Second name', '');
    await browser.clickText('Save greeting', form);
    await browser.clickText('Today', 'nav');
    await expectGreeting('Good evening');

    await browser.clickText('Settings', 'nav');
    await browser.evaluate(`${switchInput}.click()`);
    await browser.clickText('Save greeting', form);
    await browser.clickText('Today', 'nav');
    await browser.waitFor(`!${greeting}`);
    await browser.send('Page.reload', { ignoreCache: true });
    await browser.waitFor(`document.querySelector('#stage') && ${switchInput}?.checked === false && !${greeting}`);
  });
});

test('available weather renders on Noticeboard with four forecast rows and the 12-hour detail', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
      // Arrange
      await browser.waitFor("document.querySelector('#view-home [data-testid=weather-preview-hour]')");

      // Act
      const snapshot = await browser.evaluate(`(() => ({
        text: document.querySelector('#view-home').textContent,
        rows: document.querySelectorAll('#view-home [data-testid=weather-preview-hour]').length,
        credit: Boolean(document.querySelector('#view-home a[href="https://open-meteo.com/"]')),
      }))()`);

      // Assert
      assert.match(snapshot.text, /68°[F]?/);
      assert.match(snapshot.text, /Mostly clear|Partly cloudy|Clear/);
      assert.equal(snapshot.rows, 4);
      assert.equal(snapshot.credit, true);
    });
});

test('available weather renders in Ambient and Night screensavers', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.waitFor("document.querySelector('#view-home [data-testid=weather-preview-hour]')");
    const screens = await enterAmbientThenScheduledNight(browser);

    assert.match(screens.ambient, /68°/);
    assert.match(screens.ambient, /Philadelphia, PA/);
    assert.match(screens.night, /Philadelphia, PA/);
    assert.match(screens.night, /68°/);
    assert.doesNotMatch(screens.ambient + screens.night, /Weather unavailable|Why unavailable\?/);
  });
});

test('unavailable weather replaces Noticeboard weather and is omitted from screensavers', async () => {
  const fixture = await startFixture();
  fixture.setMode('error');
  await withFixtureDashboard(fixture, async browser => {
    await browser.waitFor("document.querySelector('#view-home')?.textContent.includes('Weather unavailable')");
    const noticeboard = await browser.evaluate("document.querySelector('#view-home').textContent");
    const screens = await enterAmbientThenScheduledNight(browser);

    assert.match(noticeboard, /Weather unavailable/);
    assert.match(noticeboard, /Why unavailable\?/);
    assert.doesNotMatch(noticeboard, /68°|69°|70°/);
    assert.doesNotMatch(screens.ambient + screens.night, /Weather unavailable|Why unavailable\?|68°|69°|70°/);
  });
});

test('Weather Details exposes failure explanation, retry, location update, and diagnostics', async () => {
  const fixture = await startFixture();
  fixture.setWeather(unavailableWeather());
  await withFixtureDashboard(fixture, async browser => {
      // Arrange
      await browser.waitFor("document.querySelector('#view-home')?.textContent.includes('Weather unavailable')");
      await browser.clickText('Why unavailable?', '#view-home');

      // Act
      await browser.waitFor("document.querySelector('dialog')?.open");
      const beforeExpansion = await browser.evaluate(`document.querySelector('dialog').textContent`);
      await browser.clickText('More details', 'dialog');
      await browser.waitFor("document.querySelector('dialog').textContent.includes('Open-Meteo returned HTTP 503.')");
      const afterExpansion = await browser.evaluate(`document.querySelector('dialog').textContent`);

      // Assert
      assert.match(beforeExpansion, /Weather service is unavailable|Weather service unavailable/i);
      assert.match(beforeExpansion, /Last successful update/i);
      assert.match(beforeExpansion, /Philadelphia, Pennsylvania/);
      assert.match(beforeExpansion, /Try again/);
      assert.match(beforeExpansion, /Update location/);
      assert.match(afterExpansion, /Open-Meteo returned HTTP 503\./);
    });
});

test('Try again shows Checking weather during the retry and then restores the fixture', async () => {
  const fixture = await startFixture();
  fixture.setMode('error');
  await withFixtureDashboard(fixture, async browser => {
      // Arrange
      await browser.waitFor("document.querySelector('#view-home')?.textContent.includes('Weather unavailable')");
      await browser.clickText('Why unavailable?', '#view-home');
      await browser.waitFor("document.querySelector('dialog')?.open");
      fixture.setMode('available');

      // Act
      await browser.clickText('Try again', 'dialog');
      await browser.waitFor("document.querySelector('dialog')?.textContent.includes('68°')");

      // Assert
      assert.ok(fixture.calls.some(call => call.method === 'POST' && call.path === '/api/weather/refresh'));
      assert.match(await browser.evaluate(`document.querySelector('dialog').textContent`), /68°/);
    });
});

test('Update location searches, shows GeoNames attribution, and confirms a manual place', async () => {
  const fixture = await startFixture();
  fixture.setMode('error');
  await withFixtureDashboard(fixture, async browser => {
      // Arrange
      await browser.waitFor("document.querySelector('#view-home')?.textContent.includes('Weather unavailable')");
      await browser.clickText('Why unavailable?', '#view-home');
      await browser.waitFor("document.querySelector('dialog')?.open");
      await browser.clickText('Update location', 'dialog');

      // Act
      await browser.waitFor("document.querySelector('dialog')?.textContent.includes('Find approximate location online')");
      const locationControls = await browser.evaluate(`document.querySelector('dialog').textContent`);
      const submission = await browser.evaluate(`(async () => {
        const input = document.querySelector('dialog #weather-place-query');
        if (!input) return { found: false };
        input.value = 'Portland';
        input.dispatchEvent(new Event('input', { bubbles: true }));
        await new Promise(resolve => requestAnimationFrame(resolve));
        const form = input.closest('form');
        const submit = [...form.querySelectorAll('button')].find(button => button.type === 'submit');
        form.requestSubmit();
        return { found: true, query: input.value, disabled: submit?.disabled ?? null };
      })()`);
      assert.equal(submission.found, true, 'Update location must provide a place search field');
      assert.deepEqual(submission, { found: true, query: 'Portland', disabled: false });
      await waitForFixtureCall(fixture, call => call.path === '/api/weather/places');
      await browser.waitFor("document.querySelector('dialog').textContent.includes('Portland, Oregon')");

      // Assert
      assert.match(locationControls, /Find approximate location online/);
      assert.match(await browser.evaluate(`document.querySelector('dialog').textContent`), /Place data by GeoNames/);
      const placeCall = fixture.calls.find(call => call.path === '/api/weather/places');
      assert.ok(placeCall, `Missing place search call: ${JSON.stringify(fixture.calls)}`);
      assert.equal(placeCall.method, 'GET');
      assert.equal(placeCall.search, '?query=Portland');
    });
});

test('Internet-based location calls the approved location action', async () => {
  const fixture = await startFixture();
  fixture.setMode('error');
  await withFixtureDashboard(fixture, async browser => {
      // Arrange
      await browser.waitFor("document.querySelector('#view-home')?.textContent.includes('Weather unavailable')");
      await browser.clickText('Why unavailable?', '#view-home');
      await browser.waitFor("document.querySelector('dialog')?.open");
      await browser.clickText('Update location', 'dialog');
      await browser.waitFor("document.querySelector('dialog')?.textContent.includes('Find approximate location online')");

      // Act
      await browser.clickText('Find approximate location online', 'dialog');
      await waitForFixtureCall(fixture, call => call.path === '/api/weather/location/automatic');

      // Assert
      assert.ok(fixture.calls.some(call => call.method === 'POST' && call.path === '/api/weather/location/automatic'));
    });
});

test('place search displays the backend error when the result list is empty', async () => {
  const fixture = await startFixture();
  fixture.setMode('error');
  fixture.setPlacesError('Place search timed out.');
  await withFixtureDashboard(fixture, async browser => {
    await browser.waitFor("document.querySelector('#view-home')?.textContent.includes('Weather unavailable')");
    await browser.clickText('Why unavailable?', '#view-home');
    await browser.waitFor("document.querySelector('dialog')?.open");
    await browser.clickText('Update location', 'dialog');
    await browser.waitFor("document.querySelector('dialog #weather-place-query')");
    await browser.evaluate(`(() => {
      const input = document.querySelector('dialog #weather-place-query');
      input.value = 'Portland';
      input.dispatchEvent(new Event('input', { bubbles: true }));
    })()`);
    await browser.evaluate('new Promise(resolve => requestAnimationFrame(resolve))');
    await browser.evaluate(`document.querySelector('dialog #weather-place-query').closest('form').requestSubmit()`);
    const request = await waitForFixtureCall(fixture, call => call.path === '/api/weather/places');
    assert.equal(request.method, 'GET');
    assert.equal(request.search, '?query=Portland');
    await browser.waitFor("document.querySelector('dialog')?.textContent.includes('Place search timed out.')");
    assert.match(await browser.evaluate(`document.querySelector('dialog').textContent`), /Place search timed out\./);
    assert.doesNotMatch(await browser.evaluate(`document.querySelector('dialog').textContent`), /Portland, Oregon/);
  });
});

test('failed new place search clears old selectable results and keeps its error', async () => {
  const fixture = await startFixture();
  fixture.setMode('error');
  await withFixtureDashboard(fixture, async browser => {
    await browser.waitFor("document.querySelector('#view-home')?.textContent.includes('Weather unavailable')");
    await browser.clickText('Why unavailable?', '#view-home');
    await browser.waitFor("document.querySelector('dialog')?.open");
    await browser.clickText('Update location', 'dialog');
    await browser.waitFor("document.querySelector('dialog #weather-place-query')");

    const submitSearch = query => browser.evaluate(`(async () => {
      const input = document.querySelector('dialog #weather-place-query');
      input.value = ${JSON.stringify(query)};
      input.dispatchEvent(new Event('input', { bubbles: true }));
      await new Promise(resolve => requestAnimationFrame(resolve));
      input.closest('form').requestSubmit();
    })()`);
    await submitSearch('Portland');
    await waitForFixtureCall(fixture, call => call.path === '/api/weather/places' && call.search === '?query=Portland');
    await browser.waitFor("[...document.querySelectorAll('dialog button')].some(button => button.textContent.includes('Portland, Oregon'))");

    fixture.setPlacesError('Place search timed out.');
    await submitSearch('Seattle');
    await waitForFixtureCall(fixture, call => call.path === '/api/weather/places' && call.search === '?query=Seattle');
    await browser.waitFor("document.querySelector('dialog [role=alert]')?.textContent.includes('Place search timed out.')");
    const dialog = await browser.evaluate("document.querySelector('dialog').textContent");
    assert.match(dialog, /Place search timed out\./);
    assert.doesNotMatch(dialog, /Portland, Oregon|Use this place/);
  });
});

test('Settings applies and persists Fahrenheit to Celsius through the API', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
      // Arrange
      await browser.waitFor("document.querySelector('#view-home') && !document.querySelector('#view-home').hidden");
      await browser.clickText('Settings', 'nav');
      await browser.waitFor("document.querySelector('#view-settings')?.textContent.includes('Temperature Unit')");

      // Act
      await browser.clickText('Celsius', '#view-settings');
      await waitForFixtureCall(fixture, call => call.path === '/api/weather/unit');
      await browser.clickText('Today', 'nav');
      await browser.waitFor("document.querySelector('#view-home')?.textContent.includes('20°')");

      // Assert
      assert.ok(fixture.calls.some(call => call.method === 'POST' && call.path === '/api/weather/unit' && call.search.includes('value=celsius')));
      assert.match(await browser.evaluate(`document.querySelector('#view-home').textContent`), /20°/);
    });
});

test('late weather read does not overwrite a successful temperature unit change', async () => {
  const fixture = await startFixture();
  fixture.holdWeatherReads(true);
  await withFixtureDashboard(fixture, async browser => {
    await waitForFixtureCall(fixture, call => call.path === '/api/weather' && call.method === 'GET');
    await browser.clickText('Settings', 'nav');
    await browser.clickText('Celsius', '#view-settings');
    await browser.waitFor("document.querySelector('#view-settings [role=status]')?.textContent.includes('Celsius selected.')");

    fixture.releaseWeatherReads();
    await waitForFixtureCondition(() => fixture.weatherReadsCompleted === 1);
    await browser.evaluate('new Promise(resolve => setTimeout(resolve, 40))');
    await browser.clickText('Today', 'nav');
    await browser.waitFor("document.querySelector('#view-home')?.textContent.includes('20°')");
    const noticeboard = await browser.evaluate("document.querySelector('#view-home').textContent");
    assert.match(noticeboard, /20°/);
    assert.doesNotMatch(noticeboard, /68°F/);
  });
});

test('weather poll requested during a unit save runs after the save', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.waitFor("document.querySelector('#view-home')?.textContent.includes('68°F')");
    await browser.clickText('Settings', 'nav');
    fixture.holdWeatherReads(true);
    const readsBeforeOldPoll = fixture.calls.filter(call => call.method === 'GET' && call.path === '/api/weather').length;
    await browser.evaluate("window.dispatchEvent(new Event('homehq-weather-changed'))");
    await waitForFixtureCondition(() => fixture.calls.filter(call => call.method === 'GET' && call.path === '/api/weather').length > readsBeforeOldPoll);

    fixture.holdUnitResponse(true);
    await browser.clickText('Celsius', '#view-settings');
    await waitForFixtureCall(fixture, call => call.method === 'POST' && call.path === '/api/weather/unit');

    await browser.evaluate("window.dispatchEvent(new Event('homehq-weather-changed'))");
    await browser.evaluate('new Promise(resolve => setTimeout(resolve, 50))');
    const readsDuringSave = fixture.calls.filter(call => call.method === 'GET' && call.path === '/api/weather').length;
    assert.equal(readsDuringSave, readsBeforeOldPoll + 1);

    fixture.releaseUnitResponse();
    await browser.waitFor("document.querySelector('#view-settings [role=status]')?.textContent.includes('Celsius selected.')");
    fixture.releaseWeatherReads();
    await waitForFixtureCondition(() => fixture.calls.filter(call => call.method === 'GET' && call.path === '/api/weather').length > readsDuringSave);
    await waitForFixtureCondition(() => fixture.weatherReadsCompleted === 1);

    await browser.clickText('Today', 'nav');
    await browser.waitFor("document.querySelector('#view-home')?.textContent.includes('20°')");
    const noticeboard = await browser.evaluate("document.querySelector('#view-home').textContent");
    assert.match(noticeboard, /20°/);
    assert.doesNotMatch(noticeboard, /68°F/);
  });
});

test('unit save publishes before a poll queued with no older read', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.waitFor("document.querySelector('#view-home')?.textContent.includes('68°F')");
    await browser.clickText('Settings', 'nav');

    fixture.holdUnitResponse(true);
    await browser.clickText('Celsius', '#view-settings');
    await waitForFixtureCall(fixture, call => call.method === 'POST' && call.path === '/api/weather/unit');

    fixture.holdWeatherReads(true);
    const readsBeforePoll = fixture.calls.filter(call => call.method === 'GET' && call.path === '/api/weather').length;
    await browser.evaluate("window.dispatchEvent(new Event('homehq-weather-changed'))");
    await browser.evaluate('new Promise(resolve => setTimeout(resolve, 50))');
    assert.equal(fixture.calls.filter(call => call.method === 'GET' && call.path === '/api/weather').length, readsBeforePoll);

    fixture.releaseUnitResponse();
    await browser.waitFor("document.querySelector('#view-settings [role=status]')?.textContent.includes('Celsius selected.')");
    await browser.clickText('Today', 'nav');
    await browser.waitFor("document.querySelector('#view-home')?.textContent.includes('20°')");

    fixture.releaseWeatherReads();
    await waitForFixtureCondition(() => fixture.weatherReadsCompleted === 1);
    await browser.evaluate('new Promise(resolve => setTimeout(resolve, 40))');
    const noticeboard = await browser.evaluate("document.querySelector('#view-home').textContent");
    assert.match(noticeboard, /20°/);
    assert.doesNotMatch(noticeboard, /68°F/);
  });
});

test('failed Temperature Unit save rolls the selected control back', async () => {
  const fixture = await startFixture();
  fixture.setUnitFailure(true);
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('Settings', 'nav');
    await browser.clickText('Celsius', '#view-settings');
    await waitForFixtureCall(fixture, call => call.path === '/api/weather/unit');
    await browser.waitFor("document.querySelector('#view-settings [role=alert]')?.textContent.includes('Weather service is unavailable.')");
    const units = await browser.evaluate(`(() => [...document.querySelectorAll('#view-settings [aria-label="Temperature Unit"] button')]
      .map(button => ({ label: button.textContent, selected: button.getAttribute('aria-pressed') })))()`);
    assert.deepEqual(units.map(unit => unit.selected), ['true', 'false']);
    assert.match(units[0].label, /Fahrenheit/);
  });
});

test('Manage Frameo dispatches each native action once through the settings endpoint', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    await browser.clickText('Settings', 'nav');
    const actions = [
      ['Change calendar', 'calendar'],
      ['Change Wi-Fi', 'wifi'],
      ['Open Android settings', 'android'],
      ['Reload HomeHQ', 'reload'],
      ['Open frame launcher', 'launcher'],
    ];
    for (const [label, action] of actions) {
      await browser.clickText(label, '#view-settings');
      await waitForFixtureCall(fixture, call => call.path === '/api/settings/action' && call.search === `?action=${action}`);
      await browser.waitFor(`![...document.querySelectorAll('#view-settings button')].find(button => button.textContent.includes(${JSON.stringify(label)}))?.disabled`);
    }
    const requests = fixture.calls.filter(call => call.path === '/api/settings/action');
    assert.deepEqual(requests.map(call => new URLSearchParams(call.search).get('action')),
      actions.map(([, action]) => action));
    assert.ok(requests.every(call => call.method === 'POST' && call.session === SESSION));
  });
});

test('repeated Settings navigation does not duplicate initial Weather or brightness reads', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    for (let index = 0; index < 3; index++) {
      await browser.clickText('Settings', 'nav');
      await browser.clickText('Today', 'nav');
    }
    await browser.clickText('Settings', 'nav');
    await browser.waitFor("document.querySelector('#homehq-brightness:enabled')");
    assert.equal(fixture.calls.filter(call => call.path === '/api/weather').length, 1);
    assert.equal(fixture.calls.filter(call => call.path === '/api/settings/brightness').length, 1);
  });
});

test('Celsius keeps four Noticeboard forecast rows and converts the temperatures', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
      // Arrange
      await browser.waitFor("document.querySelector('#view-home [data-testid=weather-preview-hour]')");
      await browser.clickText('Settings', 'nav');
      await browser.waitFor("document.querySelector('#view-settings')?.textContent.includes('Temperature Unit')");

      // Act
      await browser.clickText('Celsius', '#view-settings');
      await waitForFixtureCall(fixture, call => call.path === '/api/weather/unit');
      await browser.clickText('Today', 'nav');
      await browser.waitFor("document.querySelector('#view-home')?.textContent.includes('20°')");
      const snapshot = await browser.evaluate(`(() => ({
        text: document.querySelector('#view-home').textContent,
        rows: document.querySelectorAll('#view-home [data-testid=weather-preview-hour]').length,
      }))()`);

      // Assert
      assert.equal(snapshot.rows, 4);
      assert.match(snapshot.text, /20°/);
      assert.match(snapshot.text, /(?:21|22|23)°/);
    });
});


const uiShotDir = process.env.HOMEHQ_LAYOUT_SCREENSHOT_DIR || join(tmpdir(), 'homehq-layout-screenshots');
const uiTask = index => ({
  id: `layout-task-${index}`,
  title: index % 3 === 0 ? 'Call the dentist about the annual appointment' : `Household task ${index + 1}`,
  date: '2026-12-30',
  createdDate: '2026-12-30',
  createdAt: NOW,
  completedDate: null,
  completedAt: null,
});
const uiItem = index => ({
  id: `layout-item-${index}`,
  name: index % 3 === 0 ? 'Paper towels for the kitchen and bathrooms' : `Shopping item ${index + 1}`,
  category: ['Produce', 'Pantry', 'Household'][index % 3],
  quantity: index + 1,
  storeId: index % 2 === 0 ? 'store-whole-foods' : 'store-grocer',
});

test('Today and list controls hold their layout at sparse and dense counts', async () => {
  await mkdir(uiShotDir, { recursive: true });
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
    const cases = [
      ['one-one', 1, 1],
      ['many-one', 6, 1],
      ['one-many', 1, 10],
      ['many-many', 8, 14],
      ['zero-mixed', 0, 1],
      ['mixed-zero', 2, 0],
      ['zero-zero', 0, 0],
    ];
    for (const [name, taskCount, itemCount] of cases) {
      fixture.setListState({
        tasks: Array.from({ length: taskCount }, (_, index) => uiTask(index)),
        items: Array.from({ length: itemCount }, (_, index) => uiItem(index)),
        stores: [{ id: 'store-whole-foods', name: 'Whole Foods' }, { id: 'store-grocer', name: 'FreshCo' }],
        catalog: [], usuals: [],
      });
      await browser.clickText('To-do', 'nav');
      await browser.clickText('Today', 'nav');
      await browser.waitFor("document.querySelector('#view-home [data-testid=today-clock]')");
      await browser.waitFor(`document.querySelectorAll('#view-home [class*=taskList] > li').length === ${taskCount === 0 ? 1 : Math.min(taskCount, 4)}`);
      await browser.waitFor(`document.querySelectorAll('#view-home [class*=shoppingRow]').length === ${Math.min(itemCount, 8)}`);
      await new Promise(resolve => setTimeout(resolve, 300));
      await browser.screenshot(join(uiShotDir, `today-${name}.png`));
      const metrics = await browser.evaluate(`(() => {
        const register = document.querySelector('#view-home [class*=register]');
        const groups = [...register.children];
        return {
          register: { height: register.clientHeight, scrollHeight: register.scrollHeight },
          groups: groups.map(group => ({ height: group.offsetHeight, scrollHeight: group.scrollHeight })),
        };
      })()`);
      assert.ok(metrics.register.scrollHeight <= metrics.register.height + 1, `${name}: Today previews must not clip`);
      assert.ok(metrics.groups.every(group => group.scrollHeight <= group.height + 1), `${name}: each preview group must fit`);
    }

    fixture.setListState({
      tasks: Array.from({ length: 6 }, (_, index) => uiTask(index)),
      items: Array.from({ length: 10 }, (_, index) => uiItem(index)),
      stores: [{ id: 'store-whole-foods', name: 'Whole Foods' }, { id: 'store-grocer', name: 'FreshCo' }],
      catalog: [{ id: 'catalog-bread', name: 'Bread', category: 'Bakery' }],
      usuals: [{ id: 'usual-milk', name: 'Milk', category: 'Dairy & Eggs', preferredStoreId: 'store-grocer' }],
    });
    await browser.clickText('To-do', 'nav');
    await browser.waitFor("document.querySelector('#view-tasks [class*=addForm]')");
    await browser.screenshot(join(uiShotDir, 'tasks-form.png'));
    const tasks = await browser.evaluate(`(() => {
      const page = document.querySelector('#view-tasks');
      const form = document.querySelector('#view-tasks [class*=addForm]');
      const input = form.querySelector('input');
      const button = form.querySelector('button');
      return {
        page: { width: page.clientWidth, height: page.clientHeight, scrollWidth: page.scrollWidth, scrollHeight: page.scrollHeight },
        input: { width: input.offsetWidth, height: input.offsetHeight },
        button: { width: button.offsetWidth, height: button.offsetHeight },
      };
    })()`);
    assert.ok(tasks.page.scrollWidth <= tasks.page.width + 1, 'To-do must not overflow horizontally');
    assert.ok(tasks.page.scrollHeight <= tasks.page.height + 1, 'To-do must not overflow vertically');
    assert.ok(tasks.input.height >= 44 && tasks.button.height >= 44, 'To-do form controls must be at least 44px high');

    await browser.clickText('Shopping', 'nav');
    await browser.waitFor("document.querySelector('#view-shopping [class*=addPanel]')");
    await new Promise(resolve => setTimeout(resolve, 300));
    await browser.screenshot(join(uiShotDir, 'shopping-form.png'));
    const shopping = await browser.evaluate(`(() => {
      const page = document.querySelector('#view-shopping');
      const side = document.querySelector('#view-shopping [class*=side]');
      const controls = [...document.querySelectorAll('#view-shopping button, #view-shopping input, #view-shopping select')];
      return {
        page: { width: page.clientWidth, height: page.clientHeight, scrollWidth: page.scrollWidth, scrollHeight: page.scrollHeight },
        side: { height: side.clientHeight, scrollHeight: side.scrollHeight },
        controls: controls.map(control => ({ width: control.offsetWidth, height: control.offsetHeight })),
      };
    })()`);
    assert.ok(shopping.page.scrollWidth <= shopping.page.width + 1, 'Shopping must not overflow horizontally');
    assert.ok(shopping.side.scrollHeight <= shopping.side.height + 1, 'Shopping side panel must fit without clipping');
    assert.ok(shopping.controls.every(control => control.width >= 44 && control.height >= 44), 'Shopping controls must have usable touch targets');

    for (const [name, label] of [['stores', 'Manage Stores'], ['usuals', 'Manage Usuals']]) {
      await browser.clickText(label, '#view-shopping');
      await browser.waitFor("document.querySelector('#floating-dialog')?.open && document.querySelector('#floating-dialog [class*=panel]')");
      await new Promise(resolve => setTimeout(resolve, 300));
      await browser.screenshot(join(uiShotDir, `shopping-${name}.png`));
      const panel = await browser.evaluate(`(() => {
        const dialog = document.querySelector('#floating-dialog');
        const node = dialog.querySelector('[class*=panel]');
        const controls = [...node.querySelectorAll('button, input, select')];
        return {
          dialog: { width: dialog.clientWidth, scrollWidth: dialog.scrollWidth },
          width: node.clientWidth, scrollWidth: node.scrollWidth,
          controls: controls.map(control => ({ width: control.offsetWidth, height: control.offsetHeight })),
        };
      })()`);
      assert.ok(panel.dialog.scrollWidth <= panel.dialog.width + 1, `${name}: outer dialog must not clip its panel`);
      assert.ok(panel.scrollWidth <= panel.width + 1, `${name}: dialog must not overflow horizontally`);
      assert.ok(panel.controls.every(control => control.width >= 44 && control.height >= 44), `${name}: controls must have usable touch targets`);
      await browser.clickText('Done', '#floating-dialog');
      await browser.waitFor("!document.querySelector('#floating-dialog')?.open");
    }
  });
});

test('Weather Details retains all 12 hourly entries after the Noticeboard preview', async () => {
  const fixture = await startFixture();
  await withFixtureDashboard(fixture, async browser => {
      // Arrange
      await browser.waitFor("document.querySelector('#view-home [data-testid=weather-preview-hour]')");

      // Act
      await browser.clickText('Weather details', '#view-home');
      await browser.waitFor("document.querySelector('dialog')?.open");
      const snapshot = await browser.evaluate(`(() => ({
        text: document.querySelector('dialog').textContent,
        hours: document.querySelectorAll('dialog [data-testid=weather-detail-hour]').length,
      }))()`);

      // Assert
      assert.match(snapshot.text, /Next 12 hours/i);
      assert.equal(snapshot.hours, 12);
      assert.equal(fixture.calls.filter(call => call.path === '/api/weather').length, 1);
    });
});
