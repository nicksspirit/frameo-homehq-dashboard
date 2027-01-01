import assert from 'node:assert/strict';
import { existsSync } from 'node:fs';
import { mkdir, readFile } from 'node:fs/promises';
import { createServer } from 'node:http';
import { after, before, test } from 'node:test';
import { join } from 'node:path';
import { chromium } from 'playwright';

const assets = new URL('../public/photo-upload/', import.meta.url);
const image = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=', 'base64');
const token = 'browser-fixture-token';
let browser;

before(async () => {
  const systemBrowsers = [
    process.env.CHROME_PATH,
    'C:/Program Files/Google/Chrome/Application/chrome.exe',
    '/usr/bin/chromium',
    '/usr/bin/google-chrome',
    '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
  ];
  const executablePath = systemBrowsers.find(path => path && existsSync(path));
  browser = await chromium.launch({ headless: true, executablePath });
});

after(async () => {
  await browser?.close();
});

function photo(name) {
  return { name, mimeType: 'image/png', buffer: image };
}

function json(response, status, body) {
  response.writeHead(status, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' });
  response.end(JSON.stringify(body));
}

async function startFixture() {
  const batches = new Map();
  const requests = [];
  const state = { expired: false, rejectIndex: null, holdResponse: false };
  let releaseResponse;
  const server = createServer(async (request, response) => {
    const url = new URL(request.url, 'http://localhost');
    if (url.pathname.startsWith('/upload') && url.searchParams.get('token') !== token) {
      json(response, 403, { error: 'Invalid session.' });
      return;
    }
    if (url.pathname === '/upload/status') {
      json(response, state.expired ? 410 : 200, state.expired ? { error: 'Session expired.' } : { remainingSeconds: 570 });
      return;
    }
    if (url.pathname === '/upload/batch' && request.method === 'POST') {
      if (state.expired) {
        json(response, 410, { error: 'Session expired.' });
        return;
      }
      const chunks = [];
      for await (const chunk of request) chunks.push(chunk);
      const form = await new Request('http://localhost/upload/batch', {
        method: 'POST', headers: request.headers, body: Buffer.concat(chunks),
      }).formData();
      const files = form.getAll('photos');
      const id = request.headers['x-homehq-batch-id'];
      requests.push({ id, names: files.map(file => file.name) });
      if (state.rejectIndex !== null) {
        json(response, 422, { error: 'This photo cannot be decoded.', fileIndex: state.rejectIndex });
        return;
      }
      if (!batches.has(id)) batches.set(id, files.map((file, index) => `saved-${batches.size + 1}-${index + 1}.png`));
      if (state.holdResponse) await new Promise(resolve => { releaseResponse = resolve; });
      json(response, 200, { savedNames: batches.get(id) });
      return;
    }
    const files = {
      '/upload': ['index.html', 'text/html'],
      '/photo-upload/upload.js': ['upload.js', 'text/javascript'],
      '/photo-upload/upload.css': ['upload.css', 'text/css'],
    };
    const asset = files[url.pathname];
    if (!asset) {
      response.writeHead(404).end();
      return;
    }
    response.writeHead(200, { 'Content-Type': asset[1] });
    response.end(await readFile(new URL(asset[0], assets)));
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  return {
    url: `http://127.0.0.1:${server.address().port}/upload?token=${token}`,
    state, requests, batches,
    waitForRequest: async () => {
      for (let attempt = 0; attempt < 100 && !releaseResponse; attempt++) {
        await new Promise(resolve => setTimeout(resolve, 20));
      }
      assert.ok(releaseResponse, 'The upload reached the server');
    },
    release: () => releaseResponse?.(),
    close: () => new Promise(resolve => {
      server.close(resolve);
      server.closeAllConnections();
    }),
  };
}

async function withPage(viewport, check) {
  const fixture = await startFixture();
  const context = await browser.newContext({ viewport });
  const page = await context.newPage();
  try {
    await page.goto(fixture.url);
    await page.getByText('Review photos').waitFor();
    await check(page, fixture);
  } finally {
    fixture.release();
    await context.close();
    await fixture.close();
  }
}

test('phone queue supports one photo, removal, addition, and a confirmed batch', async () => {
  await withPage({ width: 390, height: 844 }, async (page, fixture) => {
    const picker = page.locator('input[type=file]');
    const send = page.getByRole('button', { name: 'Send to frame' });
    assert.equal(await send.isDisabled(), true);
    await picker.setInputFiles(photo('one.png'));
    await page.getByText('1 selected').waitFor();
    assert.equal(await send.isEnabled(), true);
    assert.equal(await page.locator('#queue img').count(), 1);
    assert.ok(await page.locator('#queue img').first().evaluate(async image => {
      await image.decode();
      return image.naturalWidth;
    }));
    const [fileChooser] = await Promise.all([
      page.waitForEvent('filechooser'),
      page.getByRole('button', { name: 'Add photos' }).click(),
    ]);
    await fileChooser.setFiles(photo('two.png'));
    await page.getByText('2 selected').waitFor();
    assert.equal(await page.locator('html').evaluate(element => getComputedStyle(element).backgroundColor), 'rgb(242, 238, 230)');
    assert.equal(await send.evaluate(element => getComputedStyle(element).backgroundColor), 'rgb(17, 17, 17)');
    assert.equal(await page.getByRole('timer').evaluate(element => getComputedStyle(element).backgroundColor), 'rgb(255, 196, 92)');
    if (process.env.HOMEHQ_LAYOUT_SCREENSHOT_DIR) {
      await mkdir(process.env.HOMEHQ_LAYOUT_SCREENSHOT_DIR, { recursive: true });
      await page.screenshot({ path: join(process.env.HOMEHQ_LAYOUT_SCREENSHOT_DIR, 'phone-photo-upload.png'), fullPage: true });
    }
    const columns = await page.locator('#queue li').evaluateAll(items => items.slice(0, 2).map(item => item.getBoundingClientRect().x));
    assert.equal(columns[0], columns[1], 'Phone screens show one column');
    await page.getByRole('button', { name: 'Remove one.png' }).click();
    await page.getByText('1 selected').waitFor();
    fixture.state.holdResponse = true;
    await send.click();
    await page.getByRole('progressbar').waitFor();
    await fixture.waitForRequest();
    assert.equal(await page.locator('#confirmation').isVisible(), false);
    fixture.release();
    const receipt = page.getByRole('heading', { name: '1 photo received' });
    await receipt.waitFor();
    assert.equal(await receipt.evaluate(element => element === document.activeElement), true);
    await page.getByText('Saved to Gallery on the frame.').waitFor();
    await page.emulateMedia({ reducedMotion: 'reduce' });
    assert.equal(await page.locator('.receipt-mark').evaluate(element => getComputedStyle(element).animationName), 'none');
    assert.deepEqual(fixture.requests[0].names, ['two.png']);
    assert.ok(fixture.requests[0].id);
    await page.getByText('saved-1-1.png').waitFor();
    await page.getByRole('button', { name: 'Start another batch' }).click();
    await page.getByText('0 selected').waitFor();
  });
});

test('wide layout and maximum selection remain usable', async () => {
  await withPage({ width: 1280, height: 800 }, async (page, fixture) => {
    const picker = page.locator('input[type=file]');
    await picker.setInputFiles(Array.from({ length: 10 }, (_, index) => photo(`photo-${index}.png`)));
    await page.getByText('10 selected').waitFor();
    const positions = await page.locator('#queue li').evaluateAll(items => items.slice(0, 2).map(item => item.getBoundingClientRect().x));
    assert.ok(positions[1] > positions[0], 'Wide screens show two columns');
    await picker.setInputFiles(photo('extra.png'));
    await page.getByText(/Choose up to 10 photos/).waitFor();
    assert.equal(await page.locator('#queue li').count(), 10);
    assert.equal(await page.getByRole('button', { name: 'Send to frame' }).isEnabled(), true);
    await page.getByRole('button', { name: 'Send to frame' }).click();
    await page.getByRole('heading', { name: '10 photos received' }).waitFor();
    assert.equal(fixture.requests[0].names.length, 10);
  });
});

test('unsupported files are identified before sending and can be removed', async () => {
  await withPage({ width: 390, height: 844 }, async (page, fixture) => {
    await page.locator('input[type=file]').setInputFiles({
      name: 'unsupported.heic', mimeType: 'image/heic', buffer: Buffer.from('synthetic HEIC'),
    });
    await page.getByText(/HEIC files are not supported/).waitFor();
    assert.equal(await page.getByRole('button', { name: 'Send to frame' }).isDisabled(), true);
    assert.equal(fixture.requests.length, 0);
    await page.getByRole('button', { name: 'Remove unsupported.heic' }).click();
    await page.getByText('0 selected').waitFor();
  });
});

test('invalid files stay queued and a lost confirmation can be retried safely', async () => {
  await withPage({ width: 390, height: 844 }, async (page, fixture) => {
    const picker = page.locator('input[type=file]');
    const send = page.getByRole('button', { name: 'Send to frame' });
    await picker.setInputFiles([photo('first.png'), photo('second.png')]);
    fixture.state.rejectIndex = 1;
    await send.click();
    await page.getByText('This photo cannot be decoded.').waitFor();
    assert.equal(await page.locator('#queue li').count(), 2);
    await page.getByRole('button', { name: 'Remove second.png' }).click();
    fixture.state.rejectIndex = null;
    await page.route('**/upload/batch?*', async route => {
      await route.fetch();
      await route.abort('failed');
    }, { times: 1 });
    await send.click();
    await page.getByRole('alert').filter({ hasText: /./ }).first().waitFor();
    assert.equal(await page.locator('#confirmation').isVisible(), false);
    await send.click();
    await page.getByRole('heading', { name: '1 photo received' }).waitFor();
    assert.equal(fixture.batches.size, 1);
    assert.equal(fixture.requests[1].id, fixture.requests[2].id);
    assert.notEqual(fixture.requests[0].id, fixture.requests[1].id);
  });
});

test('expired sessions explain how to scan again', async () => {
  const fixture = await startFixture();
  fixture.state.expired = true;
  const context = await browser.newContext({ viewport: { width: 390, height: 844 } });
  try {
    const page = await context.newPage();
    await page.goto(fixture.url);
    await page.getByText('Scan a new code on the frame to send photos.').waitFor();
    assert.equal(await page.getByRole('button', { name: 'Send to frame' }).isDisabled(), true);
  } finally {
    await context.close();
    await fixture.close();
  }
});
