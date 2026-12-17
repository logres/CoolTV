import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdir, mkdtemp, readFile, realpath, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { applySeed, planSeed } from './seed-oss.mjs';
import { syncIcons } from './manage.mjs';
import core from './core/library.cjs';

const png = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jHwsAAAAASUVORK5CYII=', 'base64');
const hash = (bytes, algorithm = 'sha256') => createHash(algorithm).update(bytes).digest('hex');
const catalogKey = 'tv/live/_catalog.v1.json';
const iconsKey = 'tv/live/_icons.v1.json';
const mediaKey = 'tv/live/works/coastal-light/original.png';
const design = { mode: 'manual', layout: 'right', fit: 'contain', foreground: '#FFFFFF',
  accent: '#334455', shade: 12, desktopScale: 88, tone: 92 };
const icon = { packageName: 'org.example.weather', label: '示例', enabled: true,
  paths: [{ d: 'M 1 20 L 12 4 L 23 20 Z', fill: 'nonzero', stroke: 0, cap: 'round', join: 'round' }] };
const metadata = { etag: hash(png, 'md5'), sha256: hash(png), width: 1, height: 1, design,
  source: 'local-only provenance', page: 'https://example.invalid/local-only' };

async function fixture(t) {
  const base = await realpath(tmpdir());
  const root = await mkdtemp(path.join(base, 'cooltv-seed-test-'));
  t.after(async () => {
    const actual = await realpath(root);
    assert.equal(path.dirname(actual), base);
    assert.match(path.basename(actual), /^cooltv-seed-test-[a-z0-9]+$/i);
    await rm(actual, { recursive: true });
  });
  const live = path.join(root, 'tv', 'live');
  const active = path.join(live, 'works', 'coastal-light');
  const archived = path.join(live, 'works', 'archived');
  await mkdir(active, { recursive: true });
  await mkdir(archived, { recursive: true });
  for (const name of ['original.png', 'excluded.png', 'unlisted.png']) await writeFile(path.join(active, name), png);
  await writeFile(path.join(archived, 'original.png'), png);
  await writeFile(path.join(root, 'local-only.txt'), 'Not a library object');
  const catalog = {
    version: 1, diagnosticPath: '/local-only/', works: {
      'coastal-light': {
        title: '海岸示例', source: 'local-only', original: '/local-only/private.png',
        preferred: 'original', variants: { original: '原画', excluded: '仅本机' },
        excludedVariants: ['excluded'], metadata: { original: metadata, excluded: metadata },
      },
      archived: { subscribed: false, variants: { original: '归档' }, metadata: { original: metadata } },
    },
  };
  await writeFile(path.join(live, '_catalog.v1.json'), JSON.stringify(catalog));
  await writeFile(path.join(live, '_icons.v1.json'), JSON.stringify({ version: 1, icons: [icon] }));
  return { root, live, file: path.join(active, 'original.png') };
}

function mockOss({ privateBucket = true, failAt } = {}) {
  const objects = new Map(), calls = [];
  async function store(key, file, sha256) {
    calls.push(key);
    if (key === failAt) throw Error('synthetic write failure');
    assert.ok(!objects.has(key), 'All operations must be create-only');
    const data = await readFile(file);
    assert.equal(hash(data), sha256);
    objects.set(key, { bytes: data.length, etag: hash(data, 'md5'), data });
  }
  const remote = {
    async verifyBucket() {
      calls.push('verify');
      if (!privateBucket) throw Error('桶必须私有并保持未启用版本控制');
    },
    async list() {
      calls.push('list');
      return new Map(objects);
    },
    async put(key, file, mime, sha256, overwrite) {
      assert.equal(mime, 'image/png');
      assert.equal(overwrite, false);
      await store(key, file, sha256);
    },
    async putIcons(file, sha256, create) {
      assert.equal(create, true);
      await store(iconsKey, file, sha256);
    },
    async createCatalog(file, sha256) { await store(catalogKey, file, sha256); },
  };
  return { remote, objects, calls };
}

test('local preview projects only subscribed declared versions and portable catalog fields', async t => {
  const f = await fixture(t);
  const plan = await planSeed(f.root);
  assert.deepEqual(plan.media.map(file => file.key), [mediaKey]);
  assert.deepEqual((await planSeed(f.live)).catalog.data, plan.catalog.data);
  const catalog = JSON.parse(plan.catalog.data);
  assert.deepEqual(catalog, { version: 1, works: {
    'coastal-light': { title: '海岸示例', subscribed: true, variants: { original: '原画' },
      metadata: { original: { width: 1, height: 1, etag: hash(png, 'md5'), sha256: hash(png), design } },
      preferred: 'original' },
  } });
  assert.equal(plan.icons, null);
  const mock = mockOss();
  await applySeed(plan, mock.remote);
  assert.deepEqual([...mock.objects.keys()], [mediaKey, catalogKey]);
  const withIcons = await planSeed(f.root, { includeIcons: true });
  assert.deepEqual(JSON.parse(withIcons.icons.data), { version: 1, icons: [icon] });
});

test('sync-icons works with no catalog and keeps all unrelated package names', async t => {
  const f = await fixture(t);
  const { remote, objects } = mockOss();
  const library = new core.Library(remote, path.join(f.root, 'scratch'));
  const item = path.join(f.root, 'set.coolicons');
  await writeFile(item, JSON.stringify({version:1, icons:[icon]}));
  await writeFile(path.join(f.live,'_catalog.v1.json'), 'invalid unrelated catalog');
  remote.readIcons = async () => objects.get(iconsKey).data;
  const preview = await syncIcons(library, { item, mode:'dry-run' });
  assert.deepEqual(preview.packages, [icon.packageName]);
  assert.equal(objects.size,0);
  const applied = await syncIcons(library, { item, mode:'apply', apply:true, revision:'missing' });
  assert.equal(applied.iconRevision, objects.get(iconsKey).etag);
  assert.deepEqual([...objects.keys()], [iconsKey]);
  await assert.rejects(syncIcons(library, { item, apply:true, revision:'missing' }), /版本已变化/);
  assert.equal((await syncIcons(library, { item:f.root, apply:true })).changed, false);
  const second = { ...icon, packageName:'org.example.demo' };
  await writeFile(item,JSON.stringify({version:1,icons:[second]}));
  remote.putIcons = async (file, sha, create) => {
    assert.equal(create,false);
    const data = await readFile(file);
    assert.equal(hash(data),sha);
    objects.set(iconsKey, {data,bytes:data.length,etag:hash(data,'md5')});
  };
  await syncIcons(library, { item, apply:true });
  assert.deepEqual(new Set(JSON.parse(objects.get(iconsKey).data).icons.map(i=>i.packageName)),
    new Set([icon.packageName,second.packageName]));
  assert.deepEqual([...objects.keys()],[iconsKey]);
});

test('private empty bucket publishes media, icons, then catalog using create-only writes', async t => {
  const f = await fixture(t);
  const plan = await planSeed(f.root, { includeIcons: true });
  const mock = mockOss();
  await applySeed(plan, mock.remote);
  assert.deepEqual(mock.calls, ['verify', 'list', mediaKey, iconsKey, 'list', catalogKey, 'list']);
  assert.deepEqual(mock.objects.get(mediaKey).data, png);
  assert.deepEqual(mock.objects.get(catalogKey).data, plan.catalog.data);
  assert.deepEqual(mock.objects.get(iconsKey).data, plan.icons.data);
  await assert.rejects(applySeed(plan, mock.remote), /已有对象/);
  assert.deepEqual(mock.calls.slice(-2), ['verify', 'list']);
});

test('bucket guard, foreign objects, and a changed source all fail before the first write', async t => {
  const f = await fixture(t);
  const plan = await planSeed(f.root);
  const restricted = mockOss({ privateBucket: false });
  await assert.rejects(applySeed(plan, restricted.remote), /私有/);
  assert.deepEqual(restricted.calls, ['verify']);
  const occupied = mockOss();
  occupied.objects.set('tv/live/other.jpg', { bytes: png.length, etag: hash(png, 'md5'), data: png });
  await assert.rejects(applySeed(plan, occupied.remote), /已有对象/);
  assert.deepEqual(occupied.calls, ['verify', 'list']);
  const changed = mockOss();
  await writeFile(f.file, 'changed after planning');
  await assert.rejects(applySeed(plan, changed.remote), /发生变化/);
  assert.deepEqual(changed.calls, ['verify', 'list']);
});

test('a failed or concurrent upload leaves the catalog unpublished and never deletes existing bytes', async t => {
  const f = await fixture(t);
  const plan = await planSeed(f.root, { includeIcons: true });
  const failed = mockOss({ failAt: iconsKey });
  await assert.rejects(applySeed(plan, failed.remote), /部分对象/);
  assert.deepEqual([...failed.objects.keys()], [mediaKey]);
  const raced = mockOss();
  const putIcons = raced.remote.putIcons;
  raced.remote.putIcons = async (...args) => {
    await putIcons(...args);
    raced.objects.set('tv/live/concurrent.bin', { bytes: 1, etag: 'synthetic' });
  };
  await assert.rejects(applySeed(plan, raced.remote), /发布计划不一致/);
  assert.ok(raced.objects.has('tv/live/concurrent.bin'));
  assert.ok(!raced.objects.has(catalogKey));
});

test('CLI defaults to local preview and does not open the specified configuration', async t => {
  const f = await fixture(t);
  const tool = fileURLToPath(new URL('./seed-oss.mjs', import.meta.url));
  const absent = path.join(f.root, 'configuration-does-not-exist.json');
  const result = spawnSync(process.execPath, [tool, f.root, '--config', absent], { encoding: 'utf8' });
  assert.equal(result.status, 0, result.stderr);
  assert.match(result.stdout, /本地预演/);
  assert.ok(result.stdout.includes(mediaKey));
  assert.doesNotMatch(result.stdout, /archived|excluded|unlisted|local-only/);
  const apply = spawnSync(process.execPath, [tool, f.root, '--config', absent, '--apply'], { encoding: 'utf8' });
  assert.equal(apply.status, 1);
  assert.match(apply.stderr, /找不到指定的 OSS 配置文件/);
});
