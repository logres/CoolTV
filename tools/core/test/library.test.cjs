'use strict';
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { Library, digest, info, dimensions, designEdits, mark, PREFIX, CATALOG, MB } = require('../library.cjs');

const manual = { layout: 'right', foreground: '#161C2C', accent: '#B9C1D1', shade: 21, fit: 'contain', mode: 'manual' };
const auto = { layout: 'bottom-left', foreground: '#FFFFFF', accent: '#BC8058', shade: 57, fit: 'cover', mode: 'auto' };
function fixture(t) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'cooltv-library-'));
  t.after(() => fs.rmSync(root, { recursive: true, force: true }));
  const first = Buffer.from('first sample'), second = Buffer.from('second sample');
  const meta = data => ({ etag: digest(data, 'md5'), sha256: digest(data), width: 3840, height: 2160 });
  const catalog = { version: 1, works: { game: {
    title: '原画', number: '03', collection: '风景', preferred: 'first', order: 3,
    variants: { first: '原版', second: '宽幅' }, metadata: { first: meta(first), second: meta(second) },
  } } };
  const media = [PREFIX + 'works/game/first.jpg', PREFIX + 'works/game/second.jpg'];
  const memory = new Map([[CATALOG, Buffer.from(JSON.stringify(catalog))], [media[0], first], [media[1], second]]);
  const store = {
    list: async () => new Map([...memory].map(([key, data]) => [key, { key, bytes: data.length, etag: digest(data, 'md5') }])),
    readCatalog: async () => memory.get(CATALOG),
    put: async (key, file, mime, hash, overwrite) => {
      const data = fs.readFileSync(file);
      assert.equal(hash, digest(data));
      assert.ok(key === CATALOG ? overwrite : !overwrite && !memory.has(key));
      memory.set(key, data);
    },
  };
  const lib = new Library(store, root);
  const edit = async changes => lib.publish({ revision: (await lib.state()).revision, edits: [{ id: 'game', ...changes }] });
  return { lib, store, edit, memory, media, first, second };
}

function stageMock(lib, data) {
  const token = mark(), file = path.join(lib.temp, token + '.jpg');
  fs.writeFileSync(file, data, { flag: 'wx' });
  lib.staged.set(token, { token, path: file, etag: digest(data, 'md5'), sha256: digest(data),
    video: false, ext: '.jpg', bytes: data.length });
  lib.bytesReserved += data.length;
  return { token, id: 'game', variant: 'upl-' + digest(data).slice(0, 20), label: '新版本' };
}

test('media validation restricts paths, formats and dimensions', () => {
  const file = key => info({ key, bytes: 20, etag: 'abc' });
  for (const key of ['else/a.png', PREFIX + '../x.jpg', PREFIX + '.folder/x.webp',
    PREFIX + 'a.zip', PREFIX + 'a\\b.png', PREFIX + 'evil\nfile.mp4', CATALOG]) assert.equal(file(key), null);
  assert.equal(file(PREFIX + 'works/game/first.jpg').id, 'game');
  assert.equal(file(PREFIX + '海风.jpg').id, 'flat/海风.jpg');
  assert.equal(info({ key: PREFIX + 'a.jpg', bytes: 11 * MB, etag: 'abc' }), null);
  assert.ok(dimensions({ width: 3840, height: 2160 }));
  assert.ok(!dimensions({ width: 12992, height: 8031 }));
});

test('publishing preserves work identity, media and sibling subscriptions', async t => {
  const f = fixture(t);
  const before = (await f.lib.state()).works[0];
  assert.equal(before.files.length, 2);
  let work = (await f.edit({ excludedVariants: ['second'], featured: true })).works[0];
  assert.equal(work.subscribed, true);
  assert.equal(work.files.find(file => file.variant === 'second').excluded, true);
  work = (await f.edit({ title: '正式名称', subscribed: false })).works[0];
  assert.equal(work.number, '03');
  assert.equal(work.featured, true);
  assert.equal(work.files.find(file => file.variant === 'second').excluded, true);
  work = (await f.edit({ subscribed: true, preferred: 'second', excludedVariants: ['first'] })).works[0];
  assert.equal(work.preferred, 'second');
  assert.deepEqual(f.memory.get(f.media[0]), f.first);
  assert.deepEqual(f.memory.get(f.media[1]), f.second);
});

test('invalid edits and stale revisions leave the catalog unchanged', async t => {
  const f = fixture(t);
  const before = await f.lib.state(), bytes = f.memory.get(CATALOG);
  for (const excludedVariants of [['unknown'], ['second', 'second'], ['first'], ['first', 'second'], false, [null]]) {
    await assert.rejects(f.edit({ excludedVariants }), /版本/);
  }
  await assert.rejects(f.edit({ featured: 'yes' }), /精选/);
  await assert.rejects(f.edit({ order: -1 }), /排序/);
  await assert.rejects(f.lib.publish({ revision: before.revision, edits: [{ id: 'game' }, { id: 'game' }] }), /重复/);
  assert.equal(f.memory.get(CATALOG), bytes);
  await f.edit({ title: '更新' });
  await assert.rejects(f.lib.publish({ revision: before.revision, edits: [{ id: 'game', title: '旧标题' }] }), /已变化/);
});

test('design edits merge per variant and reject invalid values', async t => {
  const f = fixture(t);
  const edits = designEdits([
    { id: 'game', variant: 'first', design: { ...auto, accent: '#bc8058', regions: [] } },
    { id: 'game', variant: 'second', design: { ...manual, desktopScale: 86 } },
  ]);
  assert.equal(edits.length, 1);
  await f.lib.publish({ revision: (await f.lib.state()).revision, edits });
  const work = (await f.edit({ title: '新标题' })).works[0];
  assert.deepEqual(work.files.map(file => file.design), [auto, { ...manual, desktopScale: 86 }]);
  const bytes = f.memory.get(CATALOG);
  for (const desktopScale of [69, 101, 70.5, '92', null]) {
    await assert.rejects(f.edit({ designs: { second: { ...manual, desktopScale } } }), /构图/);
    assert.equal(f.memory.get(CATALOG), bytes);
  }
  await assert.rejects(f.edit({ designs: { unknown: manual } }), /构图/);
  assert.deepEqual(f.memory.get(f.media[0]), f.first);
});

test('missing or corrupt catalog prevents publishing', async t => {
  const f = fixture(t);
  const before = await f.lib.state();
  f.memory.delete(CATALOG);
  await assert.rejects(f.lib.publish({ revision: before.revision, edits: [{ id: 'game', title: '更新' }] }), /目录/);
  f.memory.set(CATALOG, Buffer.from('{"version":2,"works":{}}'));
  await assert.rejects(f.lib.state(), /目录/);
});

test('an interrupted publication retries verified uploads without duplicating media', async t => {
  const f = fixture(t), before = await f.lib.state();
  const upload = stageMock(f.lib, Buffer.from('new payload'));
  const request = { revision: before.revision, edits: [{ id: 'game', preferred: upload.variant }], uploads: [upload] };
  const put = f.store.put;
  let count = 0, interrupted = false;
  f.store.put = async (key, ...args) => {
    if (key === CATALOG && !interrupted) {
      interrupted = true;
      throw new Error('interrupted');
    }
    if (key !== CATALOG) count++;
    return put(key, ...args);
  };
  await assert.rejects(f.lib.publish(request), /interrupted/);
  assert.ok((await f.lib.state()).works[0].files.some(file => file.pending));
  const result = await f.lib.publish(request);
  assert.equal(result.works[0].preferred, upload.variant);
  assert.equal(result.works[0].files.length, 3);
  assert.equal(count, 1);
  assert.equal(f.lib.staged.size, 0);
});

test('invalid upload identifiers and duplicate content never write media', async t => {
  const f = fixture(t), before = await f.lib.state();
  const upload = stageMock(f.lib, Buffer.from('test'));
  const submit = item => f.lib.publish({ revision: before.revision, edits: [{ id: 'game' }], uploads: [item] });
  for (const item of [{ ...upload, variant: '../../else' }, { ...upload, id: '..' },
    { ...upload, token: 'missing' }, stageMock(f.lib, f.first)]) await assert.rejects(submit(item));
  assert.equal(f.memory.size, 3);
});
