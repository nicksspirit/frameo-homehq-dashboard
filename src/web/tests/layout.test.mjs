import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { existsSync } from 'node:fs';
import { mkdtemp, readFile, rm } from 'node:fs/promises';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import { extname, join, normalize } from 'node:path';
import test from 'node:test';

const SESSION = 'layout-session-token';
const NOW = Date.UTC(2026, 11, 30, 15);
const HOUR = 3_600_000;
const PORT = 8765;
const ORIGIN = `http://127.0.0.1:${PORT}`;
const DIST = process.env.HOMEHQ_DASHBOARD_DIST;
const CHROME = process.env.CHROME_PATH;

const photos = ['345446', '9a4c38', '365b89', 'b58b35', '6d506d', '527364', '8a5a44', '314f62'].map((color, index) => ({
  id: `photo-${index}`,
  url: `data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='600' height='400'%3E%3Crect width='600' height='400' fill='%23${color}'/%3E%3C/svg%3E`,
  thumbnailUrl: `data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='300' height='200'%3E%3Crect width='300' height='200' fill='%23${color}'/%3E%3C/svg%3E`,
  width: 600,
  height: 400,
  date: `2026-12-${String(23 + index).padStart(2, '0')}`,
  fav: index < 2,
}));

function sleep(ms) {
  return new Promise(resolve => setTimeout(resolve, ms));
}

function json(response, value) {
  const body = JSON.stringify(value);
  response.writeHead(200, {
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

async function startFixture() {
  const weather = {
    status: 'available',
    location: { label: 'Philadelphia, Pennsylvania', source: 'automatic', latitude: 39.9526, longitude: -75.1652, timezone: 'America/New_York' },
    current: { temperature: 68, conditionCode: 1, isDay: true, windSpeed: 8.4, precipitation: 0.02 },
    hourly: Array.from({ length: 12 }, (_, index) => ({ time: NOW + index * HOUR, temperature: 68 + index, conditionCode: index % 4, precipitationProbability: index * 5 })),
    lastSuccess: NOW,
    failureCategory: null,
    diagnostics: null,
    temperatureUnit: 'fahrenheit',
    clock: { warning: false, category: null, lastChecked: NOW, detail: '' },
  };
  const server = createServer(async (request, response) => {
    const url = new URL(request.url, ORIGIN);
    if (url.pathname === '/api/weather') return json(response, weather);
    if (url.pathname === '/api/calendar') return json(response, { configured: true, loading: false, revision: 1, range: '', events: [] });
    if (url.pathname === '/api/photos') return json(response, { photos, loading: false });
    if (url.pathname === '/api/settings/brightness') return json(response, { brightness: 65 });
    if (url.pathname.startsWith('/api/todo')) return json(response, { tasks: [], checklist: { active: [], completed: [] } });
    if (url.pathname.startsWith('/api/shopping')) return json(response, { stores: [], catalog: [], items: [], usuals: [] });
    if (url.pathname.startsWith('/api/')) return json(response, {});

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
    }[extname(path)] || 'application/octet-stream';
    response.writeHead(200, { 'Content-Type': mime, 'Content-Length': body.length });
    response.end(body);
  });
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });
  return { stop: () => new Promise(resolve => server.close(resolve)) };
}

async function debugEndpoint(child, profile) {
  const deadline = Date.now() + 10000;
  let stderr = '';
  child.stderr.on('data', chunk => { stderr += chunk.toString(); });
  while (Date.now() < deadline) {
    if (child.exitCode != null) throw new Error(stderr);
    const text = await readFile(join(profile, 'DevToolsActivePort'), 'utf8').catch(() => '');
    const [port] = text.trim().split(/\s+/);
    if (port) return `http://127.0.0.1:${port}`;
    await sleep(50);
  }
  throw new Error(`Chrome did not start: ${stderr}`);
}

async function launch() {
  assert.ok(CHROME && existsSync(CHROME), 'CHROME_PATH is required');
  assert.ok(DIST, 'HOMEHQ_DASHBOARD_DIST is required');
  const profile = await mkdtemp(join(tmpdir(), 'homehq-layout-'));
  const child = spawn(CHROME, [
    '--headless=new', '--no-sandbox', '--disable-dev-shm-usage', '--disable-gpu',
    '--remote-debugging-port=0', `--user-data-dir=${profile}`, 'about:blank',
  ], { stdio: ['ignore', 'ignore', 'pipe'] });
  return { child, profile, endpoint: await debugEndpoint(child, profile) };
}

async function openPage(browser) {
  const target = await (await fetch(`${browser.endpoint}/json/new?about:blank`, { method: 'PUT' })).json();
  const socket = new WebSocket(target.webSocketDebuggerUrl);
  await new Promise((resolve, reject) => { socket.onopen = resolve; socket.onerror = reject; });
  let id = 0;
  const pending = new Map();
  socket.onmessage = event => {
    const message = JSON.parse(event.data);
    const resolve = pending.get(message.id);
    if (resolve) { pending.delete(message.id); resolve(message); }
  };
  const send = (method, params = {}) => new Promise(resolve => {
    const requestId = ++id;
    pending.set(requestId, resolve);
    socket.send(JSON.stringify({ id: requestId, method, params }));
  });
  const evaluate = async expression => {
    const reply = await send('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true });
    if (reply.result?.exceptionDetails) throw new Error(reply.result.exceptionDetails.exception?.description || reply.result.exceptionDetails.text);
    return reply.result?.result?.value;
  };
  const waitFor = async expression => {
    const deadline = Date.now() + 8000;
    while (Date.now() < deadline) {
      if (await evaluate(`Boolean(${expression})`)) return;
      await sleep(40);
    }
    throw new Error(`Timed out: ${expression}`);
  };
  await send('Page.enable');
  await send('Runtime.enable');
  await send('Page.addScriptToEvaluateOnNewDocument', { source: `
    window.homeHQCalendarSession = ${JSON.stringify(SESSION)};
    window.addEventListener('load', () => window.dispatchEvent(new Event('homehq-calendar-ready')));
  ` });
  await send('Emulation.setDeviceMetricsOverride', { width: 1280, height: 800, deviceScaleFactor: 1, mobile: false });
  await send('Page.navigate', { url: ORIGIN + '/' });
  await waitFor("document.readyState === 'complete' && Boolean(document.querySelector('#stage'))");
  return { evaluate, waitFor, close: () => socket.close() };
}

async function close(browser, tab) {
  tab?.close();
  if (browser.child.exitCode == null) browser.child.kill('SIGKILL');
  await rm(browser.profile, { recursive: true, force: true });
}

async function withPage(check) {
  const fixture = await startFixture();
  const browser = await launch();
  let tab;
  try {
    tab = await openPage(browser);
    await check(tab);
  } finally {
    await close(browser, tab);
    await fixture.stop();
  }
}

test('dashboard fills remaining viewport without sidebar overlap', async () => {
  await withPage(async tab => {
    await tab.waitFor("document.querySelector('#view-home:not([hidden]) [data-testid=today-clock]')");
    const box = await tab.evaluate(`(() => {
      const views = document.querySelector('#page-host');
      const page = document.querySelector('#view-home');
      const board = document.querySelector('#view-home [data-page-content] div');
      const day = document.querySelector('#view-home [class*=dateDay]');
      const suffix = document.querySelector('#view-home [class*=dateOrdinal]');
      return {
        viewWidth: views.clientWidth,
        viewHeight: views.clientHeight,
        pageRight: page.offsetLeft + page.offsetWidth,
        pageBottom: page.offsetTop + page.offsetHeight,
        boardWidth: board.offsetWidth,
        boardHeight: board.offsetHeight,
        dayTop: day.offsetTop,
        suffixTop: suffix.offsetTop,
      };
    })()`);
    assert.ok(box.pageRight <= box.viewWidth + 1, 'page must not overlap the rail');
    assert.ok(Math.abs(box.pageRight - box.viewWidth) <= 1, 'page must fill the right edge');
    assert.ok(Math.abs(box.pageBottom - box.viewHeight) <= 1, 'page must fill the bottom edge');
    assert.ok(box.boardWidth >= box.viewWidth * 0.95, 'noticeboard must fill the page width');
    assert.ok(box.boardHeight >= box.viewHeight * 0.95, 'noticeboard must fill the page height');
    assert.ok(box.suffixTop >= box.dayTop && box.suffixTop < box.dayTop + 60, 'ordinal suffix must align with the top of the date');
  });
});

test('month calendar expands its dates into available height', async () => {
  await withPage(async tab => {
    await tab.evaluate(`[...document.querySelectorAll('#rail button')].find(button => button.textContent.includes('Calendar')).click()`);
    await tab.waitFor("document.querySelector('#view-calendar:not([hidden])')");
    await tab.evaluate(`[...document.querySelectorAll('#view-calendar button')].find(button => button.textContent.trim() === 'Month').click()`);
    await tab.waitFor("document.querySelector('#view-calendar [class*=p-cal-month] button')");
    const metrics = await tab.evaluate(`(() => {
      const page = document.querySelector('#view-calendar');
      const month = document.querySelector('#view-calendar [class*=p-cal-month]');
      const day = document.querySelector('#view-calendar [class*=p-cal-month] button');
      return {
        monthLeft: month.offsetLeft,
        monthRight: month.offsetLeft + month.offsetWidth,
        pageWidth: page.offsetWidth,
        monthHeight: month.offsetHeight,
        dayHeight: day.offsetHeight,
        dayWidth: day.offsetWidth,
      };
    })()`);
    assert.ok(metrics.monthLeft > 40 && metrics.monthRight < metrics.pageWidth - 40, 'month grid must use the page inset');
    assert.ok(metrics.monthHeight > metrics.dayHeight * 5, 'month grid must use the viewport height');
    assert.ok(metrics.dayWidth > 125, 'month day cells must not be horizontally compressed');
  });
});

test('gallery thumbnails keep usable aspect ratios and fill the dialog', async () => {
  await withPage(async tab => {
    await tab.evaluate(`[...document.querySelectorAll('#rail button')].find(button => button.textContent.includes('Photos')).click()`);
    await tab.waitFor("document.querySelector('#view-photos [data-testid=gallery-trigger]')");
    await tab.evaluate("document.querySelector('#view-photos [data-testid=gallery-trigger]').click()");
    await tab.waitFor("document.querySelector('#floating-dialog')?.open && document.querySelector('[data-testid=photo-thumbnail]')");
    const metrics = await tab.evaluate(`(() => {
      const dialog = document.querySelector('#floating-dialog');
      const grid = document.querySelector('#floating-dialog [role=list]');
      const detail = document.querySelector('#floating-dialog aside');
      const thumbs = [...document.querySelectorAll('#floating-dialog [data-testid=photo-thumbnail]')];
      return {
        dialogWidth: dialog.offsetWidth,
        dialogHeight: dialog.offsetHeight,
        detailHeight: detail.offsetHeight,
        gridWidth: grid.offsetWidth,
        thumbs: thumbs.map(node => ({ width: node.offsetWidth, height: node.offsetHeight })),
      };
    })()`);
    assert.ok(metrics.dialogWidth >= 1150, 'gallery dialog must use the available width');
    assert.ok(metrics.gridWidth >= 650, 'gallery library must leave room for the detail panel');
    assert.ok(metrics.detailHeight >= metrics.dialogHeight - 151, 'detail panel must fill the library height');
    assert.ok(metrics.thumbs.every(thumb => thumb.width >= 140), 'gallery thumbnails must not become narrow strips');
    assert.ok(metrics.thumbs.every(thumb => thumb.height >= 140), 'gallery thumbnails must retain visual height');
    assert.ok(metrics.thumbs.every(thumb => Math.abs(thumb.width - thumb.height) <= 10), 'gallery thumbnails must stay square');
  });
});
