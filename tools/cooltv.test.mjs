import test from 'node:test';
import assert from 'node:assert/strict';
import { execFile, spawnSync } from 'node:child_process';
import { cp, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { fileURLToPath } from 'node:url';
import { join } from 'node:path';
import { promisify } from 'node:util';
import { run as invoke } from './cooltv.mjs';
import core from './core/library.cjs';

const root = fileURLToPath(new URL('..', import.meta.url));
const cli = join(root, 'tools', 'cooltv.mjs');
const example = join(root, 'examples', 'library');
const exec = promisify(execFile);
const ffmpeg = process.env.WALLPAPER_TEST_FFMPEG || 'ffmpeg';
const ffprobe = process.env.WALLPAPER_TEST_FFPROBE || 'ffprobe';

async function run(...args) {
  const { stdout, stderr } = await exec(process.execPath, [cli, ...args, '--json'], { windowsHide: true, timeout: 45_000 });
  assert.equal(stderr, '');
  return JSON.parse(stdout);
}
async function reject(args, pattern) {
  await assert.rejects(run(...args), error => {
    assert.equal(error.code, 1);
    const failure = JSON.parse(error.stderr);
    assert.equal(failure.ok, false);
    assert.match(failure.error, pattern);
    return true;
  });
}
async function sample(t) {
  const base = await mkdtemp(join(tmpdir(), 'cooltv-cli-test-'));
  t.after(() => rm(base, { recursive: true, force: true }));
  const dir = join(base, '本地 图库');
  await cp(example, dir, { recursive: true });
  return { dir, options: ['--library', dir], catalog: join(dir, 'tv', 'live', '_catalog.v1.json') };
}

test('edit requires explicit scope, preserves the other version, honors revision and never removes files', async t => {
  const { dir, options, catalog } = await sample(t);
  const original = await readFile(catalog, 'utf8');
  const { revision } = await run('list', ...options);
  const edit = ['edit', 'star-watch', ...options, '--variant', 'motion', '--exclude'];
  await reject([...edit, '--apply'], /preferred/);
  const change = [...edit, '--preferred', 'original', '--tone', '88', '--layout', 'right'];
  const plan = await run(...change);
  assert.equal(plan.mode, 'dry-run');
  assert.equal(plan.edit.designs.motion.mode, 'manual');
  assert.equal(await readFile(catalog, 'utf8'), original);
  const applied = await run(...change, '--apply', '--revision', revision);
  assert.notEqual(applied.revision, revision);
  await reject([...change, '--apply', '--revision', revision], /版本已变化/);
  assert.equal((await run(...change, '--apply')).changed, false);
  const updated = JSON.parse(await readFile(catalog, 'utf8'));
  const item = updated.works['star-watch'];
  assert.deepEqual(item.excludedVariants, ['motion']);
  assert.equal(item.metadata.motion.design.tone, 88);
  assert.deepEqual(item.metadata.original, JSON.parse(original).works['star-watch'].metadata.original);
  assert.equal((await run('edit', 'star-watch', ...options, '--variant', 'motion', '--include', '--apply')).includeOnSync, 'star-watch/motion');
  await run('edit', 'star-watch', ...options, '--unsubscribe', '--apply');
  assert.equal((await run('list', ...options)).works.find(w => w.id === 'star-watch').subscribed, false);
  assert.equal((await run('check', dir)).media, 5);
  await run('edit', 'star-watch', ...options, '--subscribe', '--apply');
  assert.equal((await run('check', dir)).media, 5);
});

test('new SVG, rename and disable use a distinct revision and keep the catalog intact', async t => {
  const { dir, options, catalog } = await sample(t);
  const original = await readFile(catalog, 'utf8');
  const { iconRevision } = await run('list', ...options);
  const edit = ['icon', 'io.github.logres.cooltv', ...options];
  const add = [...edit, '--label', 'CoolTV', '--svg', join(root, 'docs', 'media', 'glyph.svg')];
  assert.equal((await run(...add)).iconRevision, iconRevision);
  const changed = await run(...add, '--revision', iconRevision, '--apply');
  assert.notEqual(changed.iconRevision, iconRevision);
  await reject([...edit, '--disable', '--revision', iconRevision, '--apply'], /版本已变化/);
  await run(...edit, '--disable', '--label', '我的电视', '--apply');
  const final = await run('list', ...options);
  assert.deepEqual(final.icons.at(-1), { packageName: 'io.github.logres.cooltv', label: '我的电视', enabled: false });
  assert.equal((await run('check', dir)).icons, 4);
  assert.equal(await readFile(catalog, 'utf8'), original);
});

test('write and read commands have disjoint options, invalid input leaves catalog intact', async t => {
  const { options, catalog } = await sample(t);
  const original = await readFile(catalog, 'utf8');
  const edit = ['edit', 'coastal-light', ...options, '--apply'];
  await reject([...edit, '--tone', '85'], /variant/);
  await reject([...edit, '--variant', 'original', '--exclude'], /unsubscribe/);
  await reject([...edit, '--variant', 'original', '--tone', '101'], /构图/);
  await reject([...edit, '--title', 'A', '--title', 'B'], /重复/);
  await reject([...edit, '--subscribe', '--unsubscribe'], /订阅/);
  await reject([...edit, '--config', 'bad.json'], /参数无效/);
  await reject(['list', ...options, '--apply'], /参数无效/);
  await reject(['delete', ...options, '--apply'], /未知命令/);
  assert.equal(await readFile(catalog, 'utf8'), original);
});

test('seed plan uses no external CLI or credentials and does not serialize file contents', async t => {
  const { dir } = await sample(t);
  const config = join(dir, 'dry.json');
  await writeFile(config, JSON.stringify({ bucket: 'offline-example', region: 'ap-southeast-1', aliyun: 'not-installed' }));
  const result = await run('seed', dir, '--config', config);
  assert.equal(result.mode, 'dry-run');
  assert.equal(result.files.length, 6);
  assert.equal(result.files.some(f => f.key.endsWith('_icons.v1.json')), false);
  assert.equal((await run('seed', dir, '--config', config, '--icons')).files.length, 7);
  assert.ok(result.files.every(f => Object.keys(f).sort().join(',') === 'bytes,key'));
  assert.equal(result.files.at(-1).key, 'tv/live/_catalog.v1.json');
});

test('automatic composition can be regenerated per version with explicit manual overrides', {
  skip: ![ffmpeg, ffprobe].every(f => spawnSync(f, ['-version'], { windowsHide: true }).status === 0),
}, async t => {
  const { dir, options } = await sample(t);
  const edit = ['edit', 'coastal-light', ...options, '--variant', 'original', '--auto', '--ffmpeg', ffmpeg, '--ffprobe', ffprobe];
  assert.equal((await run(...edit)).edit.designs.original.mode, 'auto');
  const updated = await run(...edit, '--accent', '#66ccff', '--apply');
  assert.equal(updated.edit.designs.original.accent, '#66CCFF');
  assert.equal(updated.edit.designs.original.mode, 'manual');
  assert.equal((await run('check', dir)).errors.length, 0);
});

test('public CLI publishes only the selected manifest changes, including explicit opt-in to restore an edition', async t => {
  const { dir, options } = await sample(t);
  const config = join(dir, 'test-config.json');
  await writeFile(config, JSON.stringify({ bucket: 'test-bucket', region: 'cn-hangzhou', aliyun: 'not-installed' }));
  const objects = new Map(), writes = [];
  const { Aliyun, digest, CATALOG, ICONS, PREFIX } = core;
  t.mock.method(Aliyun.prototype, 'cli', async function (op, ...args) {
    assert.equal(this.config.bucket, 'test-bucket');
    const value = flag => args[args.indexOf(flag) + 1];
    const key = value('--key');
    if (op === 'get-bucket-acl') return Buffer.from('{"AccessControlList":{"Grant":"private"}}');
    if (op === 'get-bucket-versioning') return Buffer.from('<VersioningConfiguration/>');
    if (op === 'list-objects-v2') {
      assert.equal(value('--prefix'), PREFIX);
      return Buffer.from(JSON.stringify({ Prefix: PREFIX, IsTruncated: false, Contents:
        [...objects].map(([Key, data]) => ({ Key, Size: data.length, ETag: digest(data, 'md5') })) }));
    }
    if (op === 'get-object') return objects.get(key);
    assert.equal(op, 'put-object');
    if (objects.has(key)) assert.ok([CATALOG, ICONS].includes(key));
    else assert.ok(args.includes('--forbid-overwrite=true'));
    const data = await readFile(value('--body').slice('file://'.length));
    assert.equal(value('--metadata'), 'sha256=' + digest(data));
    objects.set(key, data);
    writes.push(key);
  });
  let printed;
  t.mock.method(console, 'log', text => { printed = text; });
  const command = async (...args) => {
    printed = undefined;
    await invoke([...args, '--config', config, '--json']);
    return JSON.parse(printed);
  };
  await assert.rejects(command('sync', dir, '--config', config, '--apply'), /重复/);
  assert.equal((await command('init')).create.length, 2);
  assert.equal(writes.length, 0);
  await command('init', '--apply');
  assert.deepEqual(writes.splice(0), [CATALOG, ICONS]);
  assert.equal((await command('init', '--apply')).create.length, 0);
  await assert.rejects(command('seed', dir, '--apply'), /已有对象/);
  assert.equal((await command('sync', dir, '--icons')).upload.length, 5);
  assert.equal(writes.length, 0);
  await command('sync', dir, '--icons', '--apply');
  assert.equal(objects.size, 7);
  assert.equal(writes.splice(0).length, 7);
  assert.equal((await command('list')).icons.length, 3);
  await run('edit', 'star-watch', ...options, '--preferred', 'original', '--variant', 'motion', '--exclude', '--apply');
  await command('sync', dir, '--apply');
  assert.deepEqual(writes.splice(0), [CATALOG]);
  assert.deepEqual(JSON.parse(objects.get(CATALOG)).works['star-watch'].excludedVariants, ['motion']);
  await run('edit', 'star-watch', ...options, '--variant', 'motion', '--include', '--apply');
  await command('sync', dir, '--apply');
  assert.deepEqual(JSON.parse(objects.get(CATALOG)).works['star-watch'].excludedVariants, ['motion']);
  assert.equal(writes.length, 0);
  await command('sync', dir, '--include', 'star-watch/motion', '--apply');
  assert.deepEqual(writes.splice(0), [CATALOG]);
  assert.equal(JSON.parse(objects.get(CATALOG)).works['star-watch'].excludedVariants, undefined);
  await run('edit', 'star-watch', ...options, '--unsubscribe', '--apply');
  await command('sync', dir, '--apply');
  assert.deepEqual(writes, [CATALOG]);
  assert.equal(objects.size, 7);
  assert.equal((await command('list')).works.find(w => w.id === 'star-watch').subscribed, false);
  const defaultIcons=objects.get(ICONS), catalogue=objects.get(CATALOG);
  writes.length=0;
  await command('sync-icons',dir,'--name','墨线','--apply');
  assert.deepEqual(writes,['tv/live/icons/墨线.coolicons']);
  assert.equal(objects.get(ICONS),defaultIcons);
  assert.equal(objects.get(CATALOG),catalogue);
  assert.equal((await command('sync-icons',dir,'--name','墨线')).changed,false);
  await assert.rejects(command('sync-icons',dir,'--name','../bad','--apply'), /名称/);
});
