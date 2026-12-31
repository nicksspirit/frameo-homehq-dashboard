import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import test from 'node:test';
import { transform } from 'lightningcss';

test('production CSS module output gives every primitive class a distinct name', async () => {
  const filename = resolve('js/components/primitives.module.css');
  const source = await readFile(filename);
  const output = transform({
    filename,
    code: source,
    minify: true,
    targets: { chrome: 61 << 16 },
    cssModules: { pattern: '[hash]_[local]' },
  });
  const names = Object.values(output.exports).map(exported => exported.name);

  assert.equal(names.length, 15);
  assert.equal(new Set(names).size, names.length);
  assert.ok(names.every(name => output.code.includes(`.${name}`)));
  assert.match(new TextDecoder().decode(output.code), /button_link[^}]*min-height:44px/);
});
