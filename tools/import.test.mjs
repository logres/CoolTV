import assert from 'node:assert/strict';
import { execFile, spawnSync } from 'node:child_process';
import { lstat, mkdir, mkdtemp, readFile, rm, symlink, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { promisify } from 'node:util';
import { checkLibrary } from './check-library.mjs';

const exec = promisify(execFile);
const ffmpeg = process.env.WALLPAPER_TEST_FFMPEG || 'ffmpeg';
const ffprobe = process.env.WALLPAPER_TEST_FFPROBE || 'ffprobe';
const hasMediaTools = [ffmpeg, ffprobe].every(file => spawnSync(file, ['-version'], { windowsHide: true, timeout: 5000 }).status === 0);
const moduleUrl = new URL('./import.mjs', import.meta.url).href;
const storeUrl = new URL('./core/local-store.cjs', import.meta.url).href;
const runScript = `import { runImport } from ${JSON.stringify(moduleUrl)};
try { await runImport(process.argv.slice(1)); }
catch (error) { console.error(error.message); process.exitCode = 1; }`;
const catalogFile = root => path.join(root, 'tv', 'live', '_catalog.v1.json');

async function workspace(t) {
  const work = await mkdtemp(path.join(os.tmpdir(), 'cooltv-import-test-'));
  t.after(() => rm(work, { recursive: true, force: true }));
  return work;
}

async function command(inputs, library, options = [], prefix = '') {
  const { stdout } = await exec(process.execPath, ['--input-type=module', '--eval', prefix + runScript, '--',
    ...inputs, '--library', library, '--json', '--ffmpeg', ffmpeg, '--ffprobe', ffprobe, ...options],
  { windowsHide: true, timeout: 90_000, maxBuffer: 8 * 1024 * 1024 });
  return JSON.parse(stdout);
}

async function media(file, color) {
  const ext = path.extname(file).toLowerCase();
  const encode = ext === '.mp4' ? ['-t', '1', '-c:v', 'libx264', '-pix_fmt', 'yuv420p'] :
    ['-frames:v', '1', '-c:v', ext === '.png' ? 'png' : 'mjpeg', '-update', '1'];
  await exec(ffmpeg, ['-nostdin', '-v', 'error', '-f', 'lavfi', '-i', `color=c=${color}:size=96x64:rate=4`,
    '-filter_threads', '1', ...encode, '-threads', '1', file], { windowsHide: true, timeout: 10_000 });
}

test('预演和实际发布的构图与版本一致，重复导入保留文件和手调', { skip: !hasMediaTools }, async t => {
  const temp = await workspace(t);
  const source = path.join(temp, '来源');
  const child = path.join(source, '城市·组');
  const library = path.join(temp, '整理图库');
  await mkdir(child, { recursive: true });
  const photo = path.join(source, '月亮·升起.JPG');
  const video = path.join(source, '月亮·升起.mp4');
  await media(photo, 'pink');
  await media(video, 'purple');
  await media(path.join(child, '街道.png'), 'teal');
  await media(path.join(child, '天台.png'), 'green');
  await writeFile(path.join(source, 'readme.txt'), '跳过');
  const dry = await command([source], library, ['--collection', '夜景']);
  assert.equal(dry.mode, 'dry-run');
  assert.equal(dry.works.length, 2);
  assert.equal(dry.after.media, 4);
  assert.deepEqual(dry.skipped.map(item => item.reason), ['unsupported']);
  assert.ok(dry.works.every(work => !work.title.includes('·') && work.collection === '夜景'));
  assert.ok(dry.works.flatMap(work => work.versions).every(version => version.width === 96 && version.design.mode === 'auto'));
  await assert.rejects(lstat(library), { code: 'ENOENT' });

  const applied = await command([source], library, ['--apply', '--collection', '夜景']);
  assert.deepEqual(applied.works, dry.works);
  const work = applied.works.find(work => work.title === '月亮 升起');
  assert.deepEqual(work.versions.map(row => row.label), ['月亮 升起（静态）', '月亮 升起（动态）']);
  const [still, motion] = work.versions;
  const first = JSON.parse(await readFile(catalogFile(library), 'utf8'));
  assert.equal(first.works[work.id].preferred, still.id);
  first.works[work.id].title = '手动标题';
  first.works[work.id].subscribed = false;
  first.works[work.id].excludedVariants = [motion.id];
  first.works[work.id].metadata[still.id].design = { ...still.design, mode: 'manual', shade: 56 };
  const customized = JSON.stringify(first);
  await writeFile(catalogFile(library), customized);

  const repeated = await command([source], library, ['--apply']);
  assert.deepEqual(repeated.works, []);
  assert.equal(repeated.skipped.filter(item => item.reason === 'already-imported').length, 4);
  assert.equal(await readFile(catalogFile(library), 'utf8'), customized);

  const addition = path.join(temp, path.basename(photo));
  await media(addition, 'navy');
  await assert.rejects(command([addition], library, ['--apply']), /用 --id/);
  const extended = await command([addition], library, ['--id', work.id, '--title', '新标题', '--apply']);
  assert.equal(extended.works[0].action, 'extend');
  assert.equal(extended.works[0].title, '手动标题');
  const after = JSON.parse(await readFile(catalogFile(library), 'utf8'));
  assert.equal(after.works[work.id].subscribed, false);
  assert.deepEqual(after.works[work.id].excludedVariants, [motion.id]);
  assert.equal(after.works[work.id].preferred, still.id);
  assert.deepEqual(after.works[work.id].metadata[still.id], first.works[work.id].metadata[still.id]);
  const other = applied.works.find(other => other.id !== work.id);
  assert.deepEqual(after.works[other.id], first.works[other.id]);
  assert.deepEqual((await checkLibrary(library)).errors, []);
});

test('自制仓库样例可按指定 ID 合并且通过 v1 校验', { skip: !hasMediaTools }, async t => {
  const temp = await workspace(t);
  const source = fileURLToPath(new URL('../examples/library/tv/live/works/star-watch/', import.meta.url));
  const library = path.join(temp, 'result');
  const result = await command([source], library, ['--id', 'sample', '--title', '星环天文台', '--apply']);
  assert.equal(result.works[0].id, 'sample');
  assert.equal(result.works[0].title, '星环天文台');
  assert.equal(result.works[0].versions.length, 2);
  assert.deepEqual((await checkLibrary(library)).errors, []);
});

test('发布中途写入失败时撤回本批媒体，随后可以重试', { skip: !hasMediaTools }, async t => {
  const temp = await workspace(t);
  const source = path.join(temp, 'sources');
  const library = path.join(temp, 'library');
  await mkdir(source);
  await media(path.join(source, 'first.png'), 'yellow');
  await media(path.join(source, 'second.png'), 'orange');
  const injection = `import store from ${JSON.stringify(storeUrl)};
const put = store.LocalStore.prototype.put;
let mediaWritten = 0;
store.LocalStore.prototype.put = async function (key, ...args) {
  if (key.startsWith('tv/live/works/') && ++mediaWritten === 2) throw Error('测试注入的写入故障');
  return put.call(this, key, ...args);
};\n`;
  await assert.rejects(command([source], library, ['--apply'], injection), error => {
    assert.match(error.stderr, /测试注入的写入故障/);
    assert.doesNotMatch(error.stderr, /未能撤回/);
    return true;
  });
  const checked = await checkLibrary(library);
  assert.deepEqual(checked.errors, []);
  assert.equal(checked.media, 0);
  const retry = await command([source], library, ['--apply']);
  assert.equal(retry.after.media, 2);
});

test('无效媒体、目标损坏、超限和路径重叠会停止，且保留原内容', async t => {
  const temp = await workspace(t);
  const source = path.join(temp, 'sources');
  const library = path.join(temp, 'library');
  await mkdir(source);
  const bad = path.join(source, 'fake.jpg');
  await writeFile(bad, '不是图片');
  await assert.rejects(command([bad], library, ['--apply']), /文件内容与后缀不匹配/);
  await assert.rejects(lstat(library), { code: 'ENOENT' });
  await assert.rejects(command([source], path.join(source, 'library')), /不能相同或互相包含/);

  await mkdir(path.dirname(catalogFile(library)), { recursive: true });
  const invalid = '{"version":1,"works":null}';
  await writeFile(catalogFile(library), invalid);
  await assert.rejects(command([bad], library, ['--apply']), /已有图库校验失败/);
  assert.equal(await readFile(catalogFile(library), 'utf8'), invalid);

  const bulk = path.join(temp, 'bulk');
  await mkdir(bulk);
  await Promise.all(Array.from({ length: 61 }, (_, index) => writeFile(path.join(bulk, `${index}.png`), `测试 ${index}`)));
  const absent = path.join(temp, 'absent');
  await assert.rejects(command([bulk], absent, ['--apply']), /一次最多添加 60/);
  await assert.rejects(lstat(absent), { code: 'ENOENT' });
});

test('来源目录链接跳过，包含链接的目标拒绝使用', async t => {
  const temp = await workspace(t);
  const source = path.join(temp, 'source');
  const outside = path.join(temp, 'outside');
  const library = path.join(temp, 'library');
  await mkdir(source);
  await mkdir(outside);
  await mkdir(library);
  const type = process.platform === 'win32' ? 'junction' : 'dir';
  try { await symlink(outside, path.join(source, 'linked'), type); }
  catch (error) {
    if (['EACCES', 'ENOTSUP', 'EPERM'].includes(error.code)) return t.skip('系统不允许创建目录链接');
    throw error;
  }
  await writeFile(path.join(outside, 'untouched.jpg'), '不得跟随链接');
  const skipped = await command([source], library, ['--apply']);
  assert.equal(skipped.skipped[0].reason, 'link');
  assert.equal(skipped.after.media, 0);
  await assert.rejects(lstat(path.join(library, 'tv')), { code: 'ENOENT' });
  await symlink(outside, path.join(library, 'tv'), type);
  await assert.rejects(command([source], library), /不是普通目录/);
});
