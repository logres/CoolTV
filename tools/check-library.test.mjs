import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdir, mkdtemp, readFile, realpath, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { checkLibrary } from './check-library.mjs';

const png = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jHwsAAAAASUVORK5CYII=', 'base64');
const checksum = (data, algorithm) => createHash(algorithm).update(data).digest('hex');
const design = { layout: 'right', foreground: '#FFFFFF', accent: '#C18864', shade: 20,
  fit: 'contain', mode: 'manual', desktopScale: 88, tone: 90 };
const icon = { packageName: 'org.example.weather', label: '天气', enabled: true,
  paths: [{ d: 'M 3 18 Q 12 3 21 18 Z', fill: 'nonzero', stroke: 0, cap: 'round', join: 'round' }] };
const variant = { etag: checksum(png, 'md5'), sha256: checksum(png, 'sha256'), width: 1, height: 1, design };
const work = { title: '海岸微光', preferred: 'original', variants: { original: '静态' }, metadata: { original: variant } };

async function fixture(t) {
  const base = await realpath(tmpdir());
  const root = await mkdtemp(path.join(base, 'cooltv-library-check-'));
  t.after(async () => {
    const actual = await realpath(root);
    assert.equal(path.dirname(actual), base);
    assert.match(path.basename(actual), /^cooltv-library-check-[a-z0-9]+$/i);
    await rm(actual, { recursive: true });
  });
  const live = path.join(root, 'tv', 'live');
  const media = path.join(live, 'works', 'coastal-light', 'original.png');
  await mkdir(path.dirname(media), { recursive: true });
  await writeFile(media, png);
  const catalog = path.join(live, '_catalog.v1.json');
  const icons = path.join(live, '_icons.v1.json');
  const manifest = { version: 1, works: { 'coastal-light': structuredClone(work) } };
  const saveCatalog = () => writeFile(catalog, JSON.stringify(manifest));
  await saveCatalog();
  await writeFile(icons, JSON.stringify({ version: 1, icons: [icon] }));
  return { root, live, media, catalog, icons, manifest, saveCatalog };
}

test('both roots validate a synthesized image, design, hashes and vector coverage without writes', async t => {
  const f = await fixture(t);
  const before = await readFile(f.catalog);
  const result = await checkLibrary(f.root);
  assert.deepEqual(result, { errors: [], warnings: [], works: 1, media: 1, icons: 1, bytes: png.length });
  assert.deepEqual(await checkLibrary(f.live), result);
  assert.deepEqual(await readFile(f.catalog), before);
  assert.deepEqual(await readFile(f.media), png);
});

test('catalog references and archive entries follow local import rules', async t => {
  const f = await fixture(t);
  const row = f.manifest.works['coastal-light'];
  row.preferred = 'motion';
  row.variants.motion = '动态';
  row.excludedVariants = ['motion'];
  await f.saveCatalog();
  const result = await checkLibrary(f.root);
  assert.ok(result.errors.some(message => message.includes('缺少文件 motion')));
  assert.ok(result.errors.some(message => message.includes('首选') || message.includes('preferred')));
  row.preferred = 'original';
  row.subscribed = false;
  await f.saveCatalog();
  const archived = await checkLibrary(f.root);
  assert.deepEqual(archived.errors, []);
  assert.ok(archived.warnings.some(message => message.includes('缺少文件 motion')));
});

test('partial checks return validated source bytes and permit missing versions for OSS reconciliation', async t => {
  const f = await fixture(t);
  const row = f.manifest.works['coastal-light'];
  row.variants.motion = '动态';
  row.excludedVariants = ['motion'];
  await f.saveCatalog();
  await writeFile(f.icons, 'malformed');
  const result = await checkLibrary(f.root, { partial: true, icons: false });
  assert.deepEqual(result.errors, []);
  assert.deepEqual(result.snapshot.catalog, f.manifest);
  assert.equal(result.snapshot.icons, null);
  assert.equal(result.snapshot.media.length, 1);
  assert.equal(result.snapshot.media[0].key, 'works/coastal-light/original.png');
  assert.equal(result.snapshot.media[0].sha256, variant.sha256);
  assert.ok((await checkLibrary(f.root)).errors.some(message => message.includes('缺少文件 motion')));
  await writeFile(f.media, Buffer.alloc(png.length));
  assert.ok((await checkLibrary(f.root, { partial: true, icons: false })).errors.some(message => message.includes('sha256')));
});

test('changes to file bytes and invalid design ranges are reported', async t => {
  const f = await fixture(t);
  const row = f.manifest.works['coastal-light'];
  row.metadata.original.design.tone = 19;
  await f.saveCatalog();
  const other = Buffer.from(png);
  other[other.length - 1] ^= 1;
  await writeFile(f.media, other);
  const result = await checkLibrary(f.live);
  for (const term of ['design', 'etag', 'sha256']) assert.ok(result.errors.some(message => message.includes(term)));
});

test('duplicate JSON fields and noncanonical icon version tokens are rejected', async t => {
  const f = await fixture(t);
  await writeFile(f.icons, '{"version":1.0,"icons":[]}');
  assert.ok((await checkLibrary(f.live)).errors.some(message => message.includes('整数 1')));
  await writeFile(f.icons, '{"version":1,"icons":[],"icons":[]}');
  assert.ok((await checkLibrary(f.live)).errors.some(message => message.includes('重复字段')));
});

test('counts MP4 bytes and checks the file header and declared video restrictions', async t => {
  const f = await fixture(t);
  const header = Buffer.from('00000018667479706d703432000000006d70343269736f6d', 'hex');
  const motion = path.join(path.dirname(f.media), 'motion.mp4');
  await writeFile(motion, header);
  const row = f.manifest.works['coastal-light'];
  row.variants.motion = '动态';
  row.metadata.motion = { etag: checksum(header, 'md5'), sha256: checksum(header, 'sha256'), width: 5000,
    height: 1080, codec: 'vp9', design: { ...design, fit: 'paper' } };
  await f.saveCatalog();
  const result = await checkLibrary(f.root);
  assert.equal(result.media, 2);
  assert.equal(result.bytes, png.length + header.length);
  for (const term of ['4096', 'codec', 'paper']) assert.ok(result.errors.some(message => message.includes(term)));
  await writeFile(motion, Buffer.alloc(header.length));
  assert.ok((await checkLibrary(f.root)).errors.some(message => message.includes('MP4 文件头无效')));
});

test('CLI returns a nonzero result when a subscribed file is missing', async t => {
  const f = await fixture(t);
  const cli = fileURLToPath(new URL('./check-library.mjs', import.meta.url));
  assert.equal(spawnSync(process.execPath, [cli, f.root], { encoding: 'utf8' }).status, 0);
  await rm(f.media);
  const result = spawnSync(process.execPath, [cli, f.root], { encoding: 'utf8' });
  assert.equal(result.status, 1);
  assert.match(result.stderr, /缺少文件 original/);
});
