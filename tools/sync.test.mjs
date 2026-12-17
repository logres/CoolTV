import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdir, mkdtemp, readFile, realpath, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { test } from 'node:test';
import { applySync, planSync } from './sync.mjs';

const prefix = 'tv/live/';
const catalog = prefix + '_catalog.v1.json';
const icons = prefix + '_icons.v1.json';
const media = (id, name) => prefix + 'works/' + id + '/' + name;
const png = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jHwsAAAAASUVORK5CYII=', 'base64');
const otherPng = Buffer.concat([png, Buffer.from('other')]);
const hash = (data, algorithm = 'sha256') => createHash(algorithm).update(data).digest('hex');
const added = 'upl-' + hash(otherPng).slice(0, 20);
const asJson = data => Buffer.from(JSON.stringify(data));
const catalogData = works => ({ version: 1, extra: 'preserved', works });
const digestFields = payload => ({ etag: hash(payload, 'md5'), sha256: hash(payload) });
const glyph = (packageName, label, enabled = true) => ({ packageName, label, enabled,
  paths: [{ d: 'M 1 20 L 12 4 L 23 20 Z', fill: 'nonzero', stroke: 0, cap: 'round', join: 'round' }] });

async function fixture(t, works, iconRows = null) {
  const base = await realpath(tmpdir());
  const root = await mkdtemp(path.join(base, 'cooltv-sync-test-'));
  t.after(async () => {
    const current = await realpath(root);
    assert.equal(path.dirname(current), base);
    assert.match(path.basename(current), /^cooltv-sync-test-[a-z0-9]+$/i);
    await rm(current, { recursive: true });
  });
  const live = path.join(root, 'tv', 'live');
  const file = key => path.join(root, key);
  async function write(key, bytes) {
    const target = file(key);
    await mkdir(path.dirname(target), { recursive: true });
    await writeFile(target, bytes);
  }
  const setCatalog = source => write(catalog, asJson({ version: 1, diagnosticPath: '/local-only/', works: source }));
  await setCatalog(works);
  if (iconRows) await write(icons, asJson({ version: 1, icons: iconRows }));
  return { root, live, file, write, setCatalog };
}

function mockOss(works) {
  const objects = new Map(), writes = [];
  function set(key, data) { objects.set(key, { key, bytes: data.length, etag: hash(data, 'md5'), data }); }
  function setCatalog(source) { set(catalog, asJson(catalogData(source))); }
  function get(key) { return objects.get(key)?.data; }
  setCatalog(works);
  const state = { writes, objects, get, set, setCatalog, reads: 0 };
  const put = async (key, file, sha256, create) => {
    const raw = await readFile(file);
    assert.equal(hash(raw), sha256);
    if (create) assert.ok(!objects.has(key), 'must not overwrite ' + key);
    writes.push(key);
    await state.beforeWrite?.(key);
    set(key, raw);
    await state.afterWrite?.(key);
  };
  state.remote = {
    async verifyBucket() { await state.verify?.(); },
    async list() { state.reads++; return new Map(objects); },
    async readCatalog() { return get(catalog); },
    async readIcons() { return get(icons); },
    async put(key, file, _, sha256, overwrite) { await put(key, file, sha256, !overwrite); },
    async putIcons(file, sha256, create) { await put(icons, file, sha256, create); },
  };
  return state;
}

test('preview only reads, then applies staged and new-work media while leaving unselected and unrelated records alone', async t => {
  const old = { title: '海岸', subscribed: true, preferred: 'original', preferenceRevision: 'acbdef1234567890',
    excludedVariants: ['gone'], variants: { original: '原画', alternate: '备用' }, description: 'existing',
    metadata: { original: { ...digestFields(png), width: 1, detail: 'existing' } } };
  const inactive = { title: '其他', subscribed: false, variants: { original: '原画' } };
  const mock = mockOss({ shore: old, inactive, unmentioned: { title: '保留', subscribed: true } });
  for (const name of ['original.png', 'alternate.png', 'gone.png']) mock.set(media('shore', name), png);
  const f = await fixture(t, { shore: { title: '海岸更新', variants: { original: '原画', [added]: '新版', local: '仅本机' },
    source: 'local-only', excludedVariants: ['local'], metadata: { original: { height: 1, source: 'local-only' } } },
  fresh: { variants: { original: '原画' } }, inactive: { title: '这行不应重新订阅', variants: { original: '原画' } } });
  for (const [id, name, data] of [['shore', 'original.png', png], ['shore', added + '.png', otherPng],
    ['shore', 'ignored.png', png], ['shore', 'local.png', png], ['fresh', 'original.png', png], ['inactive', 'original.png', png]]) {
    await f.write(media(id, name), data);
  }
  const preview = await planSync(f.root, mock.remote);
  assert.deepEqual(mock.writes, []);
  assert.deepEqual(preview.changes.upload.map(row => row.key), [media('shore', added + '.png'), media('fresh', 'original.png')]);
  assert.deepEqual(preview.changes.reuse.map(row => row.key), [media('shore', 'original.png')]);
  assert.equal(await applySync(preview, mock.remote), true);
  assert.deepEqual(mock.writes, [media('shore', added + '.png'), media('fresh', 'original.png'), catalog]);
  const result = JSON.parse(mock.get(catalog));
  assert.equal(result.extra, 'preserved');
  assert.equal(result.diagnosticPath, undefined);
  assert.equal(result.works.shore.description, 'existing');
  assert.equal(result.works.shore.source, undefined);
  assert.equal(result.works.shore.metadata.original.height, 1);
  assert.equal(result.works.shore.metadata.original.detail, 'existing');
  assert.equal(result.works.shore.metadata.original.source, undefined);
  assert.equal(result.works.shore.variants.alternate, '备用');
  assert.deepEqual(result.works.shore.excludedVariants, ['gone', 'local']);
  assert.equal(result.works.shore.preferenceRevision, old.preferenceRevision);
  assert.deepEqual(result.works.inactive, inactive);
  assert.deepEqual(result.works.unmentioned, { title: '保留', subscribed: true });
  assert.equal(await applySync(await planSync(f.live, mock.remote), mock.remote), false);
  assert.equal(mock.writes.length, 3);
});

test('an explicit whole-work and single-variant retirement require only catalog changes', async t => {
  const f = await fixture(t, { shore: { excludedVariants: ['archived'] }, other: { subscribed: false } });
  const mock = mockOss({ shore: { preferred: 'archived', variants: { original: '可用', archived: '退订' } },
    other: { preferred: 'original', metadata: { original: digestFields(png) } } });
  for (const [id, name] of [['shore', 'original.png'], ['shore', 'archived.png'], ['other', 'original.png']]) {
    mock.set(media(id, name), png);
  }
  const plan = await planSync(f.root, mock.remote);
  assert.equal(await applySync(plan, mock.remote), true);
  assert.deepEqual(mock.writes, [catalog]);
  const { shore, other } = JSON.parse(mock.get(catalog)).works;
  assert.equal(shore.preferred, 'original');
  assert.match(shore.preferenceRevision, /^[a-f0-9]{16}$/);
  assert.deepEqual(shore.excludedVariants, ['archived']);
  assert.equal(other.subscribed, false);
  assert.equal(other.metadata.original.sha256, hash(png));
  assert.ok(mock.get(media('shore', 'archived.png')));
  assert.equal(await applySync(await planSync(f.root, mock.remote), mock.remote), false);
  await f.setCatalog({ shore: { excludedVariants: ['original'] } });
  await assert.rejects(planSync(f.root, mock.remote), /没有可订阅版本/);
});

test('explicit inclusions restore named versions without replacing historical exclusions', async t => {
  const f = await fixture(t, {});
  const mock = mockOss({ shore: { preferred: 'original', excludedVariants: ['old', 'archived'] } });
  mock.set(media('shore', 'original.png'), png);
  mock.set(media('shore', 'archived.png'), png);
  const include = ['shore/archived', 'shore/archived'];
  const plan = await planSync(f.root, mock.remote, { include });
  assert.deepEqual(plan.changes.works[0].included, ['archived']);
  assert.equal(await applySync(plan, mock.remote), true);
  assert.deepEqual(mock.writes, [catalog]);
  assert.deepEqual(JSON.parse(mock.get(catalog)).works.shore.excludedVariants, ['old']);
  assert.equal(await applySync(await planSync(f.root, mock.remote, { include }), mock.remote), false);
  await assert.rejects(planSync(f.root, mock.remote, { include: ['shore/old'] }), /本地和 OSS 中都没有/);
  await assert.rejects(planSync(f.root, mock.remote, { include: ['../archived'] }), /有效的作品 ID/);
  await f.setCatalog({ shore: { excludedVariants: ['archived'] } });
  await assert.rejects(planSync(f.root, mock.remote, { include }), /同时指定/);
});

test('conflicting bytes, renamed extensions and missing version IDs block planning', async t => {
  const f = await fixture(t, { shore: { variants: { original: '原画' } } });
  await f.write(media('shore', 'original.png'), png);
  const mock = mockOss({ shore: { variants: { original: '原画' } } });
  mock.set(media('shore', 'original.png'), otherPng);
  await assert.rejects(planSync(f.root, mock.remote), /冲突.*新版本/);
  mock.objects.delete(media('shore', 'original.png'));
  mock.set(media('shore', 'original.PNG'), png);
  await assert.rejects(planSync(f.root, mock.remote), /冲突.*新版本/);
  mock.objects.delete(media('shore', 'original.PNG'));
  await assert.rejects(planSync(f.root, mock.remote), /冲突.*新版本/);
  await rm(f.file(media('shore', 'original.png')));
  await assert.rejects(planSync(f.root, mock.remote), /本地和 OSS 中都没有/);
  assert.deepEqual(mock.writes, []);
});

test('live works require staged new names and new works refuse to adopt unrelated ordinary orphans', async t => {
  const f = await fixture(t, { shore: { variants: { ordinary: '未暂存' } } });
  await f.write(media('shore', 'ordinary.png'), png);
  const mock = mockOss({ shore: { variants: { original: '原画' } } });
  mock.set(media('shore', 'original.png'), png);
  await assert.rejects(planSync(f.root, mock.remote), /import --id shore/);
  mock.setCatalog({});
  await assert.rejects(planSync(f.root, mock.remote), /未登记的媒体/);
  await f.setCatalog({ shore: { variants: { ordinary: '未暂存' }, excludedVariants: ['original'] } });
  assert.equal((await planSync(f.root, mock.remote)).changes.upload.length, 1);
});

test('a changed snapshot aborts and an interrupted upload can be reused safely', async t => {
  const f = await fixture(t, { shore: { variants: { [added]: '新版' } } });
  await f.write(media('shore', added + '.png'), otherPng);
  const original = { shore: { title: '初始', variants: { original: '原画' } } };
  const mock = mockOss(original);
  mock.set(media('shore', 'original.png'), png);
  const stale = await planSync(f.root, mock.remote);
  mock.setCatalog({ shore: { ...original.shore, title: '预演后修改' } });
  await assert.rejects(applySync(stale, mock.remote), /发生变化/);
  assert.deepEqual(mock.writes, []);
  const current = await planSync(f.root, mock.remote);
  mock.afterWrite = key => {
    if (key === media('shore', added + '.png')) mock.setCatalog({ shore: { ...original.shore, title: '上传期间修改' } });
  };
  await assert.rejects(applySync(current, mock.remote), /可能已保留部分媒体/);
  assert.deepEqual(mock.writes, [media('shore', added + '.png')]);
  const retry = await planSync(f.root, mock.remote);
  assert.equal(retry.changes.upload.length, 0);
  assert.deepEqual(retry.changes.reuse.map(row => row.key), [media('shore', added + '.png')]);
  assert.equal(await applySync(retry, mock.remote), true);
  assert.equal(JSON.parse(mock.get(catalog)).works.shore.title, '上传期间修改');
});

test('a failed payload or remote digest check prevents a manifest PUT', async t => {
  const f = await fixture(t, { fresh: { variants: { original: '原画' } } });
  const key = media('fresh', 'original.png');
  await f.write(key, png);
  const mock = mockOss({});
  const plan = await planSync(f.root, mock.remote);
  await f.write(key, otherPng);
  await assert.rejects(applySync(plan, mock.remote), /预演后发生变化/);
  assert.deepEqual(mock.writes, []);
  await f.write(key, png);
  mock.verify = () => { throw Error('桶必须私有'); };
  await assert.rejects(applySync(plan, mock.remote), /桶必须私有/);
  mock.verify = null;
  mock.afterWrite = object => mock.set(object, otherPng);
  await assert.rejects(applySync(plan, mock.remote), /发生变化/);
  assert.deepEqual(mock.writes, [key]);
  assert.deepEqual(JSON.parse(mock.get(catalog)).works, {});
});

test('icons are opt-in, merge by package name and preserve unmentioned packages', async t => {
  const replacement = glyph('org.example.change', '更新', false);
  const fresh = glyph('org.example.new', '新增');
  const other = glyph('org.example.keep', '保留');
  const f = await fixture(t, {}, [replacement, fresh]);
  const mock = mockOss({});
  mock.set(icons, asJson({ version: 1, icons: [glyph('org.example.change', '旧'), other] }));
  assert.equal((await planSync(f.root, mock.remote)).iconBytes, null);
  const plan = await planSync(f.root, mock.remote, { icons: true });
  assert.deepEqual(plan.changes.icons, ['org.example.change', 'org.example.new']);
  assert.equal(await applySync(plan, mock.remote), true);
  assert.deepEqual(mock.writes, [icons]);
  assert.deepEqual(JSON.parse(mock.get(icons)).icons, [replacement, other, fresh]);
  assert.equal(await applySync(await planSync(f.root, mock.remote, { icons: true }), mock.remote), false);
});
