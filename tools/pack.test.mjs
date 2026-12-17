import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdir, mkdtemp, readFile, readdir, rm, symlink, truncate, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { publishNewPackage, runPack } from './pack.mjs';
import { crc32, planZip } from './pack-zip.mjs';

const fixtureImage = await readFile(new URL('../examples/library/tv/live/works/coastal-light/original.jpg', import.meta.url));
const fixtureIcons = await readFile(new URL('../examples/library/tv/live/_icons.v1.json', import.meta.url));
const manifestName = '_catalog.v1.json';
const iconName = '_icons.v1.json';
const md5 = createHash('md5').update(fixtureImage).digest('hex');
const sha256 = createHash('sha256').update(fixtureImage).digest('hex');

async function setup(t) {
  const root = await mkdtemp(path.join(tmpdir(), 'cooltv-pack-test-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  t.mock.method(console, 'log', () => {});
  const library = path.join(root, 'library');
  const live = path.join(library, 'tv', 'live');
  const work = path.join(live, 'works', 'shore');
  await mkdir(work, { recursive: true });
  const design = { layout: 'left', foreground: '#FFFFFF', accent: '#49AAD0', shade: 50, fit: 'cover', mode: 'manual', tone: 90 };
  const catalog = { version: 1, extra: 'secret', works: {
    shore: {
      title: '海岸', preferred: 'original', order: 9, variants: { original: '原画', excluded: '退订版' },
      excludedVariants: ['excluded'], source: 'D:\\private', page: 'https://example.org/?token=secret', original: '/local/private',
      metadata: {
        original: { sha256, etag: '"' + md5.toUpperCase() + '"', width: 3840, height: 2160, design: { ...design, path: '/local/private' }, credential: 'secret' },
        excluded: { file: '../../secret.jpg', secret: 'secret' },
      },
    },
    hidden: { title: '隐藏', subscribed: false, variants: { original: 'private' } },
  } };
  const save = () => writeFile(path.join(live, manifestName), JSON.stringify(catalog));
  await save();
  await writeFile(path.join(work, 'original.JPG'), fixtureImage);
  await writeFile(path.join(work, 'excluded.png'), 'private old version');
  await writeFile(path.join(work, 'undeclared.jpg'), 'private undeclared photo');
  await writeFile(path.join(live, iconName), 'not an icon document');
  return { root, library, live, work, catalog, design, save };
}

function readStoredZip(zip) {
  const end = zip.length - 22;
  assert.equal(zip.readUInt32LE(end), 0x06054b50);
  const count = zip.readUInt16LE(end + 10);
  const start = zip.readUInt32LE(end + 16);
  assert.equal(start + zip.readUInt32LE(end + 12), end);
  const files = new Map();
  let cursor = start;
  let offset = 0;
  for (let i = 0; i < count; i++) {
    assert.equal(zip.readUInt32LE(cursor), 0x02014b50);
    assert.equal(zip.readUInt16LE(cursor + 10), 0);
    const nameLength = zip.readUInt16LE(cursor + 28);
    const name = zip.toString('utf8', cursor + 46, cursor + 46 + nameLength);
    assert.equal(zip.readUInt32LE(cursor + 42), offset);
    assert.equal(zip.readUInt32LE(offset), 0x04034b50);
    assert.equal(zip.readUInt16LE(offset + 8), 0);
    assert.equal(zip.readUInt16LE(offset + 26), nameLength);
    assert.equal(zip.toString('utf8', offset + 30, offset + 30 + nameLength), name);
    const size = zip.readUInt32LE(cursor + 24);
    assert.equal(zip.readUInt32LE(cursor + 20), size);
    assert.equal(zip.readUInt32LE(offset + 18), size);
    assert.equal(zip.readUInt32LE(offset + 22), size);
    const dataStart = offset + 30 + nameLength;
    const data = zip.subarray(dataStart, dataStart + size);
    assert.equal(zip.readUInt32LE(cursor + 16), crc32(data));
    assert.equal(zip.readUInt32LE(offset + 14), crc32(data));
    files.set(name, data);
    offset = dataStart + size;
    cursor += 46 + nameLength;
  }
  assert.equal(offset, start);
  assert.equal(cursor, end);
  return files;
}

test('pack previews without writes, then publishes a STORED ZIP with the catalog first', async t => {
  const { root, library, design } = await setup(t);
  const output = path.join(root, 'wallpapers.cooltv');
  const args = ['pack', library, '--out', output, '--json'];
  const preview = await runPack(args);
  assert.equal(preview.mode, 'dry-run');
  assert.deepEqual(await readdir(root), ['library']);
  assert.deepEqual(JSON.parse(console.log.mock.calls[0].arguments[0]), preview);
  const report = await runPack([...args, '--apply']);
  assert.equal(report.mode, 'apply');
  assert.equal(report.works, 1);
  assert.equal(report.media, 1);
  assert.equal(report.bytes, fixtureImage.length);
  const zip = await readFile(output);
  assert.equal(zip.length, preview.outputBytes);
  const files = readStoredZip(zip);
  assert.deepEqual([...files.keys()], ['tv/live/_catalog.v1.json', 'tv/live/works/shore/original.jpg']);
  assert.deepEqual(files.get('tv/live/works/shore/original.jpg'), fixtureImage);
  const manifest = files.get('tv/live/_catalog.v1.json');
  assert.equal(manifest.length, report.manifestBytes);
  assert.deepEqual(JSON.parse(manifest), { version: 1, works: { shore: {
    title: '海岸', preferred: 'original', subscribed: true, order: 9, variants: { original: '原画' },
    metadata: { original: { width: 3840, height: 2160, design, bytes: fixtureImage.length, etag: md5, sha256, file: 'works/shore/original.jpg' } },
  } } });
  await assert.rejects(runPack([...args, '--apply']), /输出目标已存在/);
  assert.deepEqual(await readFile(output), zip);
  assert.deepEqual((await readdir(root)).sort(), ['library', 'wallpapers.cooltv']);
});

test('export produces the static manifest and lowercase relative media paths in a new directory', async t => {
  const { root, live } = await setup(t);
  const output = path.join(root, 'site');
  const args = ['export', live, '--out', output];
  await runPack([...args, '--dry-run']);
  assert.deepEqual(await readdir(root), ['library']);
  await runPack([...args, '--apply']);
  assert.deepEqual((await readdir(output)).sort(), ['index.json', 'works']);
  assert.deepEqual(await readdir(path.join(output, 'works', 'shore')), ['original.jpg']);
  const index = await readFile(path.join(output, 'index.json'));
  const metadata = JSON.parse(index).works.shore.metadata.original;
  assert.deepEqual(await readFile(path.join(output, metadata.file)), fixtureImage);
  assert.equal(metadata.bytes, fixtureImage.length);
  assert.equal(metadata.sha256, sha256);
  assert.equal(metadata.etag, md5);
  await assert.rejects(runPack([...args, '--apply']), /输出目标已存在/);
  assert.deepEqual(await readFile(path.join(output, 'index.json')), index);
});

test('pack-icons reads a standalone v1 icon list or a library with no wallpaper catalog', async t => {
  const { root } = await setup(t);
  const iconsLibrary = path.join(root, 'icon-library');
  await mkdir(iconsLibrary);
  const file = path.join(iconsLibrary, iconName);
  const document = JSON.parse(fixtureIcons);
  document.secret = 'private';
  document.icons[0].source = 'D:\\private';
  await writeFile(file, JSON.stringify(document));
  for (const [index, input] of [file, iconsLibrary].entries()) {
    const output = path.join(root, `icons-${index}.coolicons`);
    const report = await runPack(['pack-icons', input, '--out', output, '--apply']);
    assert.equal(report.icons, document.icons.length);
    assert.deepEqual(JSON.parse(await readFile(output)), JSON.parse(fixtureIcons));
  }
});

test('unsafe, duplicate, missing and stale selected versions produce no output', async t => {
  const { root, library, work, catalog, save } = await setup(t);
  const output = path.join(root, 'site');
  const args = ['export', library, '--out', output, '--apply'];
  const details = catalog.works.shore.metadata.original;
  details.file = '../private.jpg';
  await save();
  await assert.rejects(runPack(args), /metadata.file/);
  delete details.file;
  details.sha256 = '0'.repeat(64);
  await save();
  await assert.rejects(runPack(args), /SHA-256/);
  details.sha256 = sha256;
  await save();
  const duplicate = path.join(work, 'original.png');
  await writeFile(duplicate, 'duplicate');
  await assert.rejects(runPack(args), /同名版本/);
  await rm(duplicate);
  const image = path.join(work, 'original.JPG');
  await truncate(image, 10 * 1024 * 1024 + 1);
  await assert.rejects(runPack(args), /超出大小限制/);
  await rm(image);
  await assert.rejects(runPack(args), /缺少已订阅的媒体/);
  assert.deepEqual(await readdir(root), ['library']);
});

test('links to media directories cannot send payloads outside the library', async t => {
  const { root, library, live } = await setup(t);
  const outside = path.join(root, 'outside');
  await mkdir(outside);
  await writeFile(path.join(outside, 'original.jpg'), fixtureImage);
  try { await symlink(outside, path.join(live, 'works', 'linked'), process.platform === 'win32' ? 'junction' : 'dir'); }
  catch (error) {
    if (['EPERM', 'EACCES', 'ENOSYS'].includes(error.code)) return t.skip('当前环境无法创建符号链接或目录联接');
    throw error;
  }
  const catalog = { version: 1, works: { linked: { variants: { original: '原画' } } } };
  await writeFile(path.join(live, manifestName), JSON.stringify(catalog));
  await assert.rejects(runPack(['pack', library, '--out', path.join(root, 'site.cooltv'), '--apply']), /符号链接或目录联接/);
  assert.deepEqual((await readdir(root)).sort(), ['library', 'outside']);
});

test('pack rejects a ZIP32 archive at the boundary including names and directory overhead', () => {
  assert.equal(crc32(Buffer.from('123456789')), 0xcbf43926);
  assert.throws(() => planZip([{ key: 'a', bytes: 0xfffffffe }]), /ZIP32/);
  assert.equal(planZip([{ key: 'a', bytes: 1 }]).size, 101);
});

test('concurrent publishers cannot overwrite the same offline package', async t => {
  const { root, library } = await setup(t);
  const output = path.join(root, 'contested.cooltv');
  const args = ['pack', library, '--out', output, '--apply'];
  const results = await Promise.allSettled([runPack(args), runPack(args)]);
  assert.deepEqual(results.map(result => result.status).sort(), ['fulfilled', 'rejected']);
  assert.deepEqual((await readdir(root)).sort(), ['contested.cooltv', 'library']);
  assert.equal(readStoredZip(await readFile(output)).size, 2);
});

test('filesystems without hard links use verified exclusive copying and remove failed copies', async t => {
  const { root } = await setup(t);
  const staged = path.join(root, 'staged');
  const output = path.join(root, 'release.cooltv');
  const fail = path.join(root, 'failed.cooltv');
  const other = path.join(root, 'existing.cooltv');
  const noHardLinks = async () => { throw Object.assign(Error('Hard links unavailable'), { code: 'EPERM' }); };
  await writeFile(staged, fixtureImage);
  await writeFile(other, 'unrelated content');
  await publishNewPackage(staged, output, fixtureImage.length, noHardLinks);
  assert.deepEqual(await readFile(output), fixtureImage);
  await assert.rejects(publishNewPackage(staged, other, fixtureImage.length, noHardLinks), { code: 'EEXIST' });
  assert.equal(await readFile(other, 'utf8'), 'unrelated content');
  await assert.rejects(publishNewPackage(staged, fail, fixtureImage.length + 5, noHardLinks), /大小与导出计划不符/);
  assert.deepEqual((await readdir(root)).sort(), ['existing.cooltv', 'library', 'release.cooltv', 'staged']);
});
