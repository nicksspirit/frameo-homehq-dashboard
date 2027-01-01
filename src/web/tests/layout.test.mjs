import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { existsSync } from 'node:fs';
import { mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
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

async function startFixture(scenario = { tasks: [], items: [] }) {
  const scenarioStores = scenario.stores ?? [];
  const activeIds = new Set((scenario.items ?? []).map(item => item.id));
  const scenarioCatalog = (scenario.catalog ?? (scenario.items ?? []).map(item => ({
    id: item.id, name: item.name, category: item.category,
  }))).filter(item => !activeIds.has(item.id));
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
    if (request.method === 'GET' && url.pathname === '/api/todo') return json(response, {
      selectedDate: url.searchParams.get('date') || '2026-12-30', active: scenario.tasks, completed: [],
    });
    if (url.pathname.startsWith('/api/todo')) return json(response, {
      selectedDate: '2026-12-30', active: scenario.tasks, completed: [],
    });
    if (request.method === 'GET' && url.pathname === '/api/shopping') return json(response, {
      stores: scenarioStores, recyclable: scenarioCatalog, items: scenario.items ?? [], usuals: scenario.usuals ?? [],
    });
    if (url.pathname.startsWith('/api/shopping')) return json(response, {
      stores: scenarioStores, recyclable: scenarioCatalog, items: scenario.items ?? [], usuals: scenario.usuals ?? [],
    });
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
    server.listen(0, '127.0.0.1', resolve);
  });
  return {
    port: server.address().port,
    stop: () => new Promise(resolve => { server.close(resolve); server.closeAllConnections?.(); }),
  };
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

async function launch(fixturePort) {
  assert.ok(CHROME && existsSync(CHROME), 'CHROME_PATH is required');
  assert.ok(DIST, 'HOMEHQ_DASHBOARD_DIST is required');
  const profile = await mkdtemp(join(tmpdir(), 'homehq-layout-'));
  const child = spawn(CHROME, [
    '--headless=new', '--no-sandbox', '--disable-dev-shm-usage', '--disable-gpu',
    `--host-resolver-rules=MAP 127.0.0.1:${PORT} 127.0.0.1:${fixturePort}`,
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
  const screenshot = async path => {
    const reply = await send('Page.captureScreenshot', { format: 'png', fromSurface: true });
    await writeFile(path, Buffer.from(reply.result.data, 'base64'));
  };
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
  return { send, evaluate, waitFor, screenshot, close: () => socket.close() };
}

async function close(browser, tab) {
  tab?.close();
  if (browser.child.exitCode == null) {
    browser.child.kill('SIGKILL');
    await once(browser.child, 'exit');
  }
  await rm(browser.profile, { recursive: true, force: true });
}

async function withPage(check, scenario) {
  const fixture = await startFixture(scenario);
  const browser = await launch(fixture.port);
  let tab;
  try {
    tab = await openPage(browser);
    await check(tab);
  } finally {
    await close(browser, tab);
    await fixture.stop();
  }
}


const screenshotDir = process.env.HOMEHQ_LAYOUT_SCREENSHOT_DIR || join(tmpdir(), 'homehq-layout-screenshots');
const sampleTask = index => ({
  id: `task-${index}`,
  title: index === 0 ? 'Call the dentist about the annual appointment'
    : index === 1 ? 'Replace the furnace filters before the family visits next week'
      : `Household task ${index + 1}`,
  date: '2026-12-30',
  createdDate: '2026-12-30',
  createdAt: NOW,
  completedDate: null,
  completedAt: null,
  overdue: index === 1,
  overdueDays: index === 1 ? 2 : 0,
});
const sampleItem = index => ({
  id: `item-${index}`,
  name: index === 0 ? 'Paper towels for the kitchen and bathrooms'
    : index === 1 ? 'Unsweetened oat milk for breakfasts and coffee'
      : `Shopping item ${index + 1}`,
  category: ['Produce', 'Pantry', 'Household'][index % 3],
  quantity: index + 1,
  storeId: index % 2 === 0 ? 'whole-foods' : 'market',
});
const scenario = (taskCount, itemCount) => ({
  tasks: Array.from({ length: taskCount }, (_, index) => sampleTask(index)),
  items: Array.from({ length: itemCount }, (_, index) => sampleItem(index)),
  catalog: [],
  usuals: [],
  stores: [
    { id: 'whole-foods', name: 'Whole Foods' },
    { id: 'market', name: 'Neighborhood Market' },
  ],
});

test('Today previews fit zero, sparse, mixed and dense bucket counts', async () => {
  await mkdir(screenshotDir, { recursive: true });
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
    await withPage(async tab => {
      await tab.waitFor("document.querySelector('#view-home:not([hidden]) [data-testid=today-clock]')");
      await tab.waitFor(`document.querySelectorAll('#view-home [class*=shoppingRow]').length === ${Math.min(itemCount, 8)}`);
      await tab.screenshot(join(screenshotDir, `today-${name}.png`));
      const metrics = await tab.evaluate(`(() => {
        const board = document.querySelector('#view-home [class*=noticeboard]');
        const register = document.querySelector('#view-home [class*=register]');
        const groups = [...register.children];
        return {
          board: { height: board.clientHeight, scrollHeight: board.scrollHeight },
          register: { height: register.clientHeight, scrollHeight: register.scrollHeight },
          groups: groups.map(group => ({ height: group.offsetHeight, scrollHeight: group.scrollHeight })),
        };
      })()`);
      assert.ok(metrics.register.scrollHeight <= metrics.register.height + 1, `${name}: Today previews must not clip`);
      assert.ok(metrics.groups.every(group => group.scrollHeight <= group.height + 1), `${name}: each Today preview group must fit`);
    }, scenario(taskCount, itemCount));
  }
});

test('To-do and Shopping forms and management dialogs fit at 1280x800', async () => {
  await mkdir(screenshotDir, { recursive: true });
  await withPage(async tab => {
    await tab.waitFor("document.querySelector('#view-home:not([hidden]) [data-testid=today-clock]')");
    await tab.evaluate(`[...document.querySelectorAll('#rail button')].find(button => button.textContent.includes('To-do')).click()`);
    await tab.waitFor("document.querySelector('#view-tasks:not([hidden]) [class*=addForm]')");
    await tab.screenshot(join(screenshotDir, 'tasks-form.png'));
    const tasks = await tab.evaluate(`(() => {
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

    await tab.evaluate(`[...document.querySelectorAll('#rail button')].find(button => button.textContent.includes('Shopping')).click()`);
    await tab.waitFor("document.querySelector('#view-shopping:not([hidden]) [class*=addPanel]')");
    await tab.screenshot(join(screenshotDir, 'shopping-form.png'));
    const shopping = await tab.evaluate(`(() => {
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
      await tab.evaluate(`[...document.querySelectorAll('#view-shopping button')].find(button => button.textContent.trim() === ${JSON.stringify(label)}).click()`);
      await tab.waitFor("document.querySelector('#floating-dialog')?.open && document.querySelector('#floating-dialog [class*=panel]')");
      await tab.screenshot(join(screenshotDir, `shopping-${name}.png`));
      const dialog = await tab.evaluate(`(() => {
        const panel = document.querySelector('#floating-dialog [class*=panel]');
        const controls = [...panel.querySelectorAll('button, input, select')];
        return {
          panel: { width: panel.clientWidth, height: panel.clientHeight, scrollWidth: panel.scrollWidth, scrollHeight: panel.scrollHeight },
          controls: controls.map(control => ({ width: control.offsetWidth, height: control.offsetHeight })),
        };
      })()`);
      assert.ok(dialog.panel.scrollWidth <= dialog.panel.width + 1, `${name}: dialog must not overflow horizontally`);
      const closeFits = await tab.evaluate(`(() => {
        const panel = document.querySelector('#floating-dialog [class*=panel]');
        const close = panel.querySelector('header button');
        const panelBox = panel.getBoundingClientRect();
        const closeBox = close.getBoundingClientRect();
        return closeBox.left >= panelBox.left && closeBox.right <= panelBox.right;
      })()`);
      assert.ok(closeFits, `${name}: Close action must stay inside the dialog`);
      assert.ok(dialog.controls.every(control => control.width >= 44 && control.height >= 44), `${name}: controls must have usable touch targets`);
      await tab.evaluate("document.querySelector('#floating-dialog header button').click()");
      await tab.waitFor("!document.querySelector('#floating-dialog')?.open");
    }
  }, scenario(6, 10));
});

test('Shopping forms and management dialogs stay usable in a reduced visual viewport', async () => {
  await mkdir(screenshotDir, { recursive: true });
  await withPage(async tab => {
    await tab.waitFor("document.querySelector('#view-home:not([hidden]) [data-testid=today-clock]')");
    await tab.evaluate(`[...document.querySelectorAll('#rail button')].find(button => button.textContent.includes('Shopping')).click()`);
    await tab.waitFor("document.querySelector('#view-shopping:not([hidden]) [class*=addPanel]')");
    await tab.send('Emulation.setDeviceMetricsOverride', { width: 1280, height: 430, deviceScaleFactor: 1, mobile: false });
    await tab.evaluate("document.querySelector('#shopping-entry').focus()");
    await tab.waitFor("document.activeElement?.id === 'shopping-entry'");
    await new Promise(resolve => setTimeout(resolve, 120));
    await tab.screenshot(join(screenshotDir, 'shopping-form-reduced-viewport.png'));
    const addForm = await tab.evaluate(`(() => {
      const input = document.querySelector('#shopping-entry');
      const button = document.querySelector('#view-shopping [class*=addPanel] button[type=submit]');
      const inputBox = input.getBoundingClientRect();
      const buttonBox = button.getBoundingClientRect();
      return {
        input: { top: inputBox.top, bottom: inputBox.bottom, width: input.offsetWidth, height: input.offsetHeight },
        button: { top: buttonBox.top, bottom: buttonBox.bottom, width: button.offsetWidth, height: button.offsetHeight },
        viewportHeight: window.innerHeight,
      };
    })()`);
    assert.ok(addForm.input.top >= 0 && addForm.input.bottom <= addForm.viewportHeight, 'Add an Item field must stay inside the reduced viewport');
    assert.ok(addForm.button.top >= 0 && addForm.button.bottom <= addForm.viewportHeight, 'Add an Item action must stay inside the reduced viewport');
    assert.ok(addForm.input.height >= 44 && addForm.button.height >= 44, 'Shopping form controls must retain touch targets');

    for (const [name, label] of [['stores', 'Manage Stores'], ['usuals', 'Manage Usuals']]) {
      await tab.evaluate(`[...document.querySelectorAll('#view-shopping button')].find(button => button.textContent.trim() === ${JSON.stringify(label)}).click()`);
      await tab.waitFor("document.querySelector('#floating-dialog')?.open && document.querySelector('#floating-dialog [class*=body]')");
      await tab.evaluate("document.querySelector('#floating-dialog input').focus()");
      await new Promise(resolve => setTimeout(resolve, 120));
      await tab.screenshot(join(screenshotDir, `shopping-${name}-reduced-viewport.png`));
      const dialog = await tab.evaluate(`(() => {
        const panel = document.querySelector('#floating-dialog [class*=panel]');
        const body = panel.querySelector('[class*=body]');
        const input = panel.querySelector('input');
        const footer = panel.querySelector('header');
        const done = footer.querySelector('button');
        const submit = panel.querySelector('form button[type=submit]');
        const inputBox = input.getBoundingClientRect();
        const footerBox = footer.getBoundingClientRect();
        const doneBox = done.getBoundingClientRect();
        const submitBox = submit.getBoundingClientRect();
        const controls = [...panel.querySelectorAll('button, input, select')];
        return {
          input: { top: inputBox.top, bottom: inputBox.bottom },
          footer: { top: footerBox.top, bottom: footerBox.bottom },
          done: { top: doneBox.top, bottom: doneBox.bottom, width: done.offsetWidth, height: done.offsetHeight },
          submit: { top: submitBox.top, bottom: submitBox.bottom, width: submit.offsetWidth, height: submit.offsetHeight },
          body: { clientHeight: body.clientHeight, scrollHeight: body.scrollHeight },
          controls: controls.map(control => ({ width: control.offsetWidth, height: control.offsetHeight })),
          viewportHeight: window.innerHeight,
        };
      })()`);
      assert.ok(dialog.input.top >= 0 && dialog.input.bottom <= dialog.viewportHeight, `${name}: focused field must stay inside the reduced viewport`);
      assert.ok(dialog.footer.top >= 0 && dialog.footer.bottom <= dialog.viewportHeight, `${name}: footer must stay inside the reduced viewport`);
      assert.ok(dialog.done.top >= 0 && dialog.done.bottom <= dialog.viewportHeight, `${name}: Done action must stay inside the reduced viewport`);
      assert.ok(dialog.submit.top >= 0 && dialog.submit.bottom <= dialog.viewportHeight, `${name}: form submit action must stay inside the reduced viewport`);
      assert.ok(dialog.controls.every(control => control.width >= 44 && control.height >= 44), `${name}: controls must retain touch targets`);
      await tab.evaluate("document.querySelector('#floating-dialog header button').click()");
      await tab.waitFor("!document.querySelector('#floating-dialog')?.open");
    }
  }, scenario(2, 2));
});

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
