import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import { extname, join, normalize } from 'node:path';
import test from 'node:test';
import { chromium } from 'playwright';

const origin = 'http://127.0.0.1:8765';
const dist = process.env.HOMEHQ_DASHBOARD_DIST;
const chrome = process.env.CHROME_PATH;
const selection = (id = 'one') => ({
  collectionVersion: '1',
  weekStart: '2026-12-28',
  passage: { id, reference: 'Reference ' + id, translation: 'NIV', text: 'Passage ' + id },
});

async function fixture() {
  const calls = [];
  const pending = [];
  let response = selection();
  let hold = false;
  const server = createServer(async (request, reply) => {
    const path = new URL(request.url, origin).pathname;
    if (path.startsWith('/api/')) {
      if (path === '/api/scripture/weekly') {
        calls.push(request.headers['x-home-hq-session']);
        const body = response;
        const send = () => {
          reply.writeHead(typeof body === 'number' ? body : 200, { 'Content-Type': 'application/json' });
          reply.end(JSON.stringify(typeof body === 'number' ? { error: { code: 'failed' } } : body));
        };
        if (hold) pending.push(send);
        else send();
      } else {
        reply.writeHead(200, { 'Content-Type': 'application/json' });
        reply.end('{}');
      }
      return;
    }
    const relative = path === '/' ? 'index.html' : path.slice(1);
    const file = normalize(join(dist, relative));
    if (!file.startsWith(normalize(dist + '/'))) {
      reply.writeHead(404).end();
      return;
    }
    try {
      const body = await readFile(file);
      const type = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml' }[extname(file)];
      reply.writeHead(200, { 'Content-Type': type ?? 'application/octet-stream' });
      reply.end(body);
    } catch {
      reply.writeHead(404).end();
    }
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const browser = await chromium.launch({
    executablePath: chrome,
    args: ['--no-sandbox', '--host-resolver-rules=MAP 127.0.0.1:8765 127.0.0.1:' + server.address().port],
  });
  const page = await browser.newPage();
  await page.goto(origin);
  return {
    page, calls, pending,
    set response(value) { response = value; },
    set hold(value) { hold = value; },
    async close() {
      await browser.close();
      await new Promise(resolve => { server.close(resolve); server.closeAllConnections(); });
    },
  };
}

async function ready(page, token = 'session') {
  await page.evaluate(value => {
    window.homeHQCalendarSession = value;
    window.dispatchEvent(new Event('homehq-calendar-ready'));
  }, token);
}

async function clock(page, day) {
  await page.evaluate(day => {
    window.dispatchEvent(new CustomEvent('homehq-test-clock', { detail: new Date(2026, 11, day, 15) }));
  }, day);
}

test('Scripture waits for the session and shares one selection across both views and date changes', async () => {
  const app = await fixture();
  try {
    await clock(app.page, 30);
    await app.page.locator('#view-home').getByText('Loading weekly Scripture…').waitFor();
    assert.equal(app.calls.length, 0);
    app.hold = true;
    await ready(app.page);
    await ready(app.page);
    await app.page.waitForTimeout(200);
    assert.deepEqual(app.calls, ['session']);
    app.hold = false;
    app.pending.shift()();
    await app.page.locator('#view-home').getByText('Passage one').waitFor();
    assert.match(await app.page.locator('#view-scripture').textContent(), /Passage one.*Reference one · NIV/s);
    app.response = selection('two');
    await clock(app.page, 31);
    await app.page.locator('#view-home').getByText('Passage two').waitFor();
    assert.equal(app.calls.length, 2);
    assert.match(await app.page.locator('#view-scripture').textContent(), /Passage two/);
  } finally {
    await app.close();
  }
});

test('Scripture ignores obsolete responses and reports invalid and failed requests', async () => {
  const app = await fixture();
  try {
    await clock(app.page, 30);
    app.hold = true;
    await ready(app.page);
    await app.page.waitForTimeout(200);
    assert.equal(app.pending.length, 1);
    app.hold = false;
    app.response = selection('new');
    await clock(app.page, 31);
    await app.page.locator('#view-home').getByText('Passage new').waitFor();
    app.pending.shift()();
    await app.page.waitForTimeout(100);
    assert.match(await app.page.locator('#view-home').textContent(), /Passage new/);
    app.response = { passage: {} };
    await clock(app.page, 32);
    await app.page.locator('#view-home').getByText('Last known verse. The current verse is unavailable.').waitFor();
    app.response = 503;
    await app.page.locator('#view-home').getByRole('button', { name: 'Retry' }).click();
    await app.page.locator('#view-home').getByText('Weekly Scripture could not be loaded.').waitFor();
    app.response = selection('recovered');
    await app.page.locator('#view-home').getByRole('button', { name: 'Retry' }).click();
    await app.page.locator('#view-home').getByText('Passage recovered').waitFor();
  } finally {
    await app.close();
  }
});

test('Scripture handles an empty response and limits automatic retries', async () => {
  const app = await fixture();
  try {
    await clock(app.page, 30);
    app.response = 204;
    await ready(app.page);
    await app.page.locator('#view-home').getByText('No weekly Scripture is available.').waitFor();
    app.response = 503;
    await clock(app.page, 31);
    await app.page.locator('#view-home').getByRole('button', { name: 'Retry' }).waitFor();
    await app.page.waitForTimeout(7000);
    assert.equal(app.calls.length, 4);
    app.response = selection('restored');
    await app.page.locator('#view-home').getByRole('button', { name: 'Retry' }).click();
    await app.page.locator('#view-home').getByText('Passage restored').waitFor();
  } finally {
    await app.close();
  }
});
