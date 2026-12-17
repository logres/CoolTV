import { lstat, mkdtemp, opendir, realpath, rm } from 'node:fs/promises';
import { createHash } from 'node:crypto';
import os from 'node:os';
import path from 'node:path';
import { parseArgs } from 'node:util';
import { checkLibrary } from './check-library.mjs';
import core from './core/library.cjs';
import local from './core/local-store.cjs';
import setup from './core/setup.cjs';

const { Library, CATALOG, ICONS, PREFIX, MB, GB, allowed, check, changes, digest, info, openVerifiedFile, revision, view } = core;
const { LocalStore } = local;
const { settings, initializeManifests } = setup;
const idPattern = /^[a-z0-9][a-z0-9_-]{0,79}$/;
const reserved = new Set(['constructor', 'prototype', '__proto__']);
const windowsDevice = /^(?:con|prn|aux|nul|com[0-9]|lpt[0-9])$/i;
const sort = (a, b) => a < b ? -1 : a > b ? 1 : 0;
const maxAdditions = 60;
const maxScanned = 10_000;

const help = `用法
  node tools/cooltv.mjs import <文件或目录...> --library <图库根目录> [--apply] [--json]
      [--id <作品 ID>] [--title <标题>] [--collection <作品集>]
      [--ffmpeg <程序>] [--ffprobe <程序>]

默认预演。加入 --apply 才会创建或更新本地 v1 图库。
接受 JPG、JPEG、PNG、WebP 和 MP4。同目录的同词干文件合为一件，每个直接子目录各归一件。
--id 将所选文件合并进指定作品。--title 用于单件新作品，--collection 用于新作品。
--json 输出便于脚本复核的作品、版本、构图和体积。每次最多添加 ${maxAdditions} 个新媒体。
`;

function inputOptions(argv) {
  const options = { help: { type: 'boolean', short: 'h' } };
  for (const name of ['library', 'id', 'title', 'collection', 'ffmpeg', 'ffprobe']) options[name] = { type: 'string' };
  for (const name of ['apply', 'json']) options[name] = { type: 'boolean' };
  const { values, positionals, tokens } = parseArgs({ args: argv, options, allowPositionals: true, tokens: true });
  const names = tokens.filter(t => t.kind === 'option').map(t => t.name);
  check(names.length === new Set(names).size, '请勿重复传递导入参数');
  if (values.help) return { values, positionals };
  check(positionals.length && values.library?.trim(), '请同时指定媒体来源和 --library 图库根目录。运行 import --help 查看用法');
  if (values.id !== undefined) {
    check(idPattern.test(values.id) && !reserved.has(values.id) && !windowsDevice.test(values.id),
      '--id 必须是 1–80 个小写字母、数字、下划线或连字符，以字母或数字开头，且不能使用保留名称');
  }
  for (const [name, limit] of [['title', 150], ['collection', 40]]) {
    if (values[name] === undefined) continue;
    values[name] = values[name].trim();
    check((values[name] || name === 'collection') && values[name].length <= limit && !/[·•\x00-\x1f\x7f]/u.test(values[name]),
      `--${name} 含有中点或控制字符，或超出允许长度（${limit}）`);
  }
  for (const name of ['ffmpeg', 'ffprobe']) {
    check(values[name] === undefined || values[name].trim(), `--${name} 不能为空`);
  }
  return { values, positionals };
}

async function stat(file) {
  try { return await lstat(file, { bigint: true }); }
  catch (error) {
    if (error.code !== 'ENOENT') throw error;
    return null;
  }
}

function within(file, dir) {
  const relative = path.relative(dir, file);
  return relative === '' || (!path.isAbsolute(relative) && relative !== '..' && !relative.startsWith('..' + path.sep));
}

async function resolveOrdinary(file) {
  const absolute = path.resolve(file);
  const parts = [];
  let ancestor = absolute;
  while (path.dirname(ancestor) !== ancestor) {
    parts.unshift(path.basename(ancestor));
    ancestor = path.dirname(ancestor);
  }
  let actual = await realpath(ancestor);
  let item = await stat(actual);
  for (const [index, part] of parts.entries()) {
    actual = path.join(actual, part);
    item = await stat(actual);
    if (!item) return { file: path.join(actual, ...parts.slice(index + 1)), item: null };
    if (item.isSymbolicLink()) return { file: absolute, link: true };
    if (index < parts.length - 1) check(item.isDirectory(), '父路径应是普通目录 ' + JSON.stringify(actual));
  }
  return { file: await realpath(actual), item };
}

function displayName(name, fallback, limit) {
  const cleaned = name.replace(/[·•\x00-\x1f\x7f]+/gu, ' ').replace(/\s+/gu, ' ').trim();
  let text = '';
  for (const char of cleaned) {
    if (text.length + char.length > limit) break;
    text += char;
  }
  return text.trim() || fallback;
}

function groupName(file) {
  return file.normalize('NFC').trim().toLowerCase();
}

function automaticId(name) {
  if (idPattern.test(name) && !reserved.has(name) && !windowsDevice.test(name)) return name;
  return 'work-' + digest(name).slice(0, 20);
}

async function scanSources(inputs, target, explicitId, skipped) {
  const groups = new Map();
  const seenPaths = new Set();
  const roots = [];
  let visited = 0;
  let media = 0;
  let bytesScanned = 0;
  let imageBytesScanned = 0;
  for (const input of inputs) {
    const source = await resolveOrdinary(input);
    if (source.link) {
      skipped.push({ source: source.file, reason: 'link' });
      continue;
    }
    check(source.item, '找不到来源 ' + JSON.stringify(source.file));
    check(!within(source.file, target) && !within(target, source.file),
      '来源与图库目录不能相同或互相包含 ' + JSON.stringify(source.file));
    roots.push(source);
  }
  roots.sort((a, b) => sort(a.file, b.file));
  const directoryRoots = [];
  for (const source of roots.filter(({ item }) => item.isDirectory())) {
    if (directoryRoots.some(ancestor => within(source.file, ancestor))) {
      skipped.push({ source: source.file, reason: 'covered-by-directory' });
    } else directoryRoots.push(source.file);
  }

  async function visit(file, item, groupDir, depth) {
    check(++visited <= maxScanned && depth <= 32, '来源目录超过扫描限制（10,000 个条目或 32 层）');
    if (item.isSymbolicLink()) {
      skipped.push({ source: file, reason: 'link' });
      return;
    }
    if (item.isDirectory()) {
      if (groupDir && path.basename(file).startsWith('.')) {
        skipped.push({ source: file, reason: 'hidden' });
        return;
      }
      const entries = [];
      for await (const entry of await opendir(file)) {
        check(visited + entries.length < maxScanned, '来源目录超过 10,000 个条目');
        entries.push(entry.name);
      }
      entries.sort(sort);
      for (const name of entries) {
        const child = path.join(file, name);
        const childStat = await stat(child);
        check(childStat, '扫描时来源发生变化 ' + JSON.stringify(child));
        await visit(child, childStat, groupDir ?? (childStat.isDirectory() ? child : null), depth + 1);
      }
      return;
    }
    const ext = path.extname(file).toLowerCase();
    if (!item.isFile() || !Object.hasOwn(allowed, ext) || (depth > 0 && path.basename(file).startsWith('.'))) {
      const reason = !item.isFile() ? 'non-regular' : path.basename(file).startsWith('.') ? 'hidden' : 'unsupported';
      skipped.push({ source: file, reason });
      return;
    }
    if (seenPaths.has(file)) {
      skipped.push({ source: file, reason: 'repeated-path' });
      return;
    }
    seenPaths.add(file);
    check(++media <= 500, '一次最多扫描 500 个候选媒体');
    const bytes = Number(item.size);
    check(bytes > 0 && bytes <= (ext === '.mp4' ? 512 : 10) * MB,
      '媒体为空或超出单文件限制（图片 10 MiB，MP4 512 MiB）' + JSON.stringify(file));
    bytesScanned += bytes;
    if (ext !== '.mp4') imageBytesScanned += bytes;
    check(bytesScanned <= 6 * GB && imageBytesScanned <= GB,
      '来源超出单次扫描限制（图片 1 GiB，全部媒体 6 GiB）');
    const stem = path.basename(file).slice(0, -ext.length);
    const title = groupDir ? path.basename(groupDir) : stem;
    const identity = groupName(title);
    const scope = groupDir ? ['directory', groupDir] : ['stem', path.dirname(file), identity];
    const key = explicitId ?? JSON.stringify(scope);
    if (!groups.has(key)) groups.set(key, { id: explicitId ?? automaticId(identity), title, files: [] });
    groups.get(key).files.push({ file, item, ext, bytes, stem });
  }

  for (const dir of directoryRoots) {
    const item = await stat(dir);
    check(item?.isDirectory(), '扫描时来源目录发生变化 ' + JSON.stringify(dir));
    await visit(dir, item, null, 0);
  }
  for (const source of roots) {
    if (source.item.isDirectory()) continue;
    if (directoryRoots.some(dir => within(source.file, dir))) {
      skipped.push({ source: source.file, reason: 'covered-by-directory' });
      continue;
    }
    await visit(source.file, source.item, null, 0);
  }
  const result = [...groups.values()].sort((a, b) => sort(a.id, b.id));
  if (explicitId && result.length && directoryRoots.length === 1 &&
      roots.every(({ file }) => within(file, directoryRoots[0]))) {
    result[0].title = path.basename(directoryRoots[0]);
  }
  check(new Set(result.map(group => group.id)).size === result.length,
    '来源中不同组生成了相同的作品 ID。请区分文件或目录名称，或用 --id 明确合并');
  for (const group of result) {
    group.files.sort((a, b) => Number(a.ext === '.mp4') - Number(b.ext === '.mp4') || sort(a.file, b.file));
  }
  return result;
}

async function readSource(source, consume) {
  try {
    const current = await resolveOrdinary(source.file);
    check(!current.link && current.item?.isFile() && current.file === source.file, '来源已变化，请重新运行');
    const handle = await openVerifiedFile(source.file, source.item);
    try { return await consume(handle.createReadStream({ autoClose: false, end: source.bytes - 1 })); }
    finally { await handle.close(); }
  } catch (error) {
    throw Error(JSON.stringify(source.file) + '  ' + error.message, { cause: error });
  }
}

async function hashSource(source) {
  return readSource(source, async stream => {
    const hash = createHash('md5');
    const sha = createHash('sha256');
    for await (const chunk of stream) { hash.update(chunk); sha.update(chunk); }
    return { etag: hash.digest('hex'), sha256: sha.digest('hex') };
  });
}

// Hold the same target lock from initialization through publication and any rollback.
class ImportStore extends LocalStore {
  async transaction(write) {
    return super.withWriteLock(async () => {
      this.transactionOpen = true;
      this.written = [];
      this.catalogWritten = false;
      try { return await write(); }
      catch (error) {
        if (this.catalogWritten) throw Error(error.message + '。作品清单已写入，请先校验图库', { cause: error });
        if (this.written.length === 0) throw error;
        const failures = [];
        for (const file of this.written.reverse()) {
          try { await this.removeStaged(file); }
          catch { failures.push(file.key); }
        }
        if (!failures.length) throw error;
        throw Error(error.message + '。以下未登记的新媒体未能撤回，请先核对图库 ' + failures.join('、'), { cause: error });
      } finally { this.transactionOpen = false; }
    });
  }

  withWriteLock(write) {
    return this.transactionOpen ? write() : super.withWriteLock(write);
  }

  async put(key, file, mime, sha256, overwrite) {
    await super.put(key, file, mime, sha256, overwrite);
    if (key === CATALOG) this.catalogWritten = true;
    else {
      const expected = this.pendingFiles.get(key);
      this.written.push({ key, bytes: expected.bytes, etag: expected.etag });
    }
  }
}

async function targetObjects(store) {
  const root = await stat(store.root);
  check(!root || root.isDirectory(), '--library 应指向包含 tv 子目录的图库根目录');
  if (!root) return new Map();
  const entries = [];
  for await (const entry of await opendir(store.root)) {
    check(entries.length < maxScanned, '图库根目录条目过多');
    entries.push(process.platform === 'win32' ? entry.name.toLowerCase() : entry.name);
  }
  check(!entries.some(name => ['_catalog.v1.json', '_icons.v1.json', 'works', 'live'].includes(name)),
    '--library 应指向 tv 的上级目录');
  const live = await store.directory(['tv', 'live']);
  if (!live) {
    const extra = entries.filter(name => !['tv', 'desktop.ini', 'thumbs.db', '.cooltv-write-lock'].includes(name));
    check(extra.length === 0, '未发现 v1 图库，目标根目录应为空或已有 v1 图库');
    const tv = await store.directory(['tv']);
    if (tv) {
      const dir = await opendir(tv);
      try { check(!await dir.read(), '未发现 tv/live，目标 tv 目录应为空'); }
      finally { await dir.close(); }
    }
    return new Map();
  }
  let visited = 0;
  async function inspectDir(dir, depth) {
    for await (const entry of await opendir(dir)) {
      check(++visited <= maxScanned && depth <= 2, '图库目录层级或条目数超限');
      const file = path.join(dir, entry.name);
      const item = await stat(file);
      check(item && (item.isDirectory() || item.isFile()), '图库包含链接或非普通条目 ' + JSON.stringify(file));
      if (depth === 0 && item.isDirectory()) check(entry.name === 'works', 'tv/live 含有未知目录 ' + JSON.stringify(file));
      if (depth === 1) check(item.isDirectory(), 'works 应只包含作品目录 ' + JSON.stringify(file));
      if (depth === 2) check(item.isFile(), '作品目录应只包含文件 ' + JSON.stringify(file));
      if (item.isDirectory()) await inspectDir(file, depth + 1);
    }
  }
  await inspectDir(live, 0);
  return store.list();
}

function fingerprint(objects) {
  return `${revision(objects)}:${objects.get(ICONS)?.etag ?? ''}`;
}

function mediaTotals(objects) {
  const total = { media: 0, bytes: 0, imageBytes: 0 };
  for (const file of objects) {
    total.media++;
    total.bytes += file.bytes;
    if (!file.video) total.imageBytes += file.bytes;
  }
  return total;
}

function assertTotals(total) {
  check(total.media <= 500 && total.bytes <= 6 * GB && total.imageBytes <= GB,
    '超出图库总量限制（500 个媒体，图片 1 GiB，全部媒体 6 GiB）');
}

function output(report, json) {
  if (json) {
    console.log(JSON.stringify(report, null, 2));
    return;
  }
  const mib = bytes => `${(bytes / MB).toFixed(2)} MiB`;
  const heading = report.mode === 'apply' ? '导入完成' : '预演完成';
  const count = report.works.filter(work => work.action === 'create').length;
  console.log(`${heading}，新作品 ${count}，新版本 ${report.after.media - report.before.media}，跳过 ${report.skipped.length}`);
  for (const work of report.works) {
    console.log(`  ${work.action === 'create' ? '新增作品' : '追加版本'} ${work.title} (${work.id})`);
    for (const row of work.versions) {
      const { design } = row;
      console.log(`    ${row.label} (${row.id})  ${row.width} × ${row.height}  ${mib(row.bytes)}  ${design.layout} / ${design.fit} / 明暗 ${design.tone ?? 100}`);
    }
  }
  const reasons = { link: '链接', unsupported: '不支持的格式', hidden: '隐藏条目', 'non-regular': '非普通文件',
    'repeated-path': '重复路径', 'covered-by-directory': '已包含在所选目录', 'already-imported': '图库已有相同内容', duplicate: '本批重复内容' };
  for (const item of report.skipped) {
    console.log(`  跳过 ${JSON.stringify(item.source)}  ${reasons[item.reason]}${item.existing ? '  ' + item.existing : ''}`);
  }
  for (const warning of report.warnings) console.log('  提示 ' + warning);
  console.log(`图库 ${report.after.media} 个媒体，${mib(report.after.bytes)}  ${JSON.stringify(report.library)}`);
}

export async function runImport(argv) {
  const { values, positionals } = inputOptions(argv);
  if (values.help) { console.log(help); return; }
  const location = await resolveOrdinary(values.library);
  check(!location.link && (!location.item || location.item.isDirectory()), '图库路径不能通过链接，且必须为普通目录');
  const report = { mode: values.apply ? 'apply' : 'dry-run', library: location.file, works: [], skipped: [], warnings: [] };
  const groups = await scanSources(positionals, location.file, values.id, report.skipped);
  check(values.title === undefined || groups.length <= 1, '--title 只适用于一件作品，可用 --id 合并来源');

  const tempRoot = await realpath(os.tmpdir());
  check(!within(tempRoot, location.file), '系统临时目录位于目标图库内，请先更换临时目录或图库路径');
  const scratch = await mkdtemp(path.join(tempRoot, 'cooltv-import-'));
  try {
    const { dataDir, mediaTools } = await settings({ ...values, library: location.file, scratch });
    const store = new ImportStore(location.file);
    const library = new Library(store, dataDir, { mediaTools });
    const objects = await targetObjects(store);
    const before = fingerprint(objects);
    let snapshot = { objects, catalog: { version: 1, works: {} }, revision: revision(objects) };
    if (objects.has(CATALOG)) {
      const result = await checkLibrary(location.file);
      check(result.errors.length === 0, '已有图库校验失败\n' + result.errors.slice(0, 12).join('\n'));
      report.warnings.push(...result.warnings);
      snapshot = await library.snapshot();
      check(before === fingerprint(snapshot.objects), '目标图库在检查期间发生变化，请重新运行');
      const weird = [...objects.values()].find(file => info(file) && !file.key.startsWith(PREFIX + 'works/'));
      check(!weird, '已有图库包含作品目录之外的媒体，请先整理 ' + JSON.stringify(weird?.key));
    } else {
      check(objects.size === 0, '目标 tv/live 已有文件但缺少有效作品清单，请检查图库根目录');
    }
    const active = view(snapshot, library.thumbDir).works;
    const activeById = new Map(active.map(work => [work.id, work]));
    const existingFiles = [...objects.values()].filter(file => file.key !== CATALOG && file.key !== ICONS && info(file));
    const hashes = new Map(existingFiles.map(file => {
      const parsed = info(file);
      const sha256 = snapshot.catalog.works[parsed.id]?.metadata?.[parsed.variant]?.sha256?.toLowerCase();
      return [file.etag + ':' + file.bytes, { existing: file.key, sha256 }];
    }));
    const planned = [];
    const media = existingFiles.map(info);
    report.before = mediaTotals(media);
    for (const group of groups) {
      const files = [];
      for (const source of group.files) {
        const hash = await hashSource(source);
        const content = hash.etag + ':' + source.bytes;
        const previous = hashes.get(content);
        if (previous) {
          if (!previous.sha256) {
            const object = await store.objectFile(previous.existing);
            const verified = await hashSource({ ...object, item: object.stat, bytes: source.bytes });
            check(verified.etag === hash.etag, '读取期间图库发生变化，请重新运行');
            previous.sha256 = verified.sha256;
          }
          check(previous.sha256 === hash.sha256, '相同 MD5 对应不同媒体，请核对来源 ' + JSON.stringify(source.file));
          report.skipped.push({ source: source.file, reason: previous.source ? 'duplicate' : 'already-imported',
            existing: previous.source ?? previous.existing });
          continue;
        }
        const variant = 'upl-' + hash.sha256.slice(0, 20);
        check(!files.some(file => file.variant === variant), '新版本 ID 冲突，请分开处理 ' + JSON.stringify(source.file));
        hashes.set(content, { source: source.file, sha256: hash.sha256 });
        files.push({ ...source, ...hash, variant });
        media.push({ bytes: source.bytes, video: source.ext === '.mp4' });
      }
      if (!files.length) continue;
      const current = activeById.get(group.id);
      check(current || !Object.hasOwn(snapshot.catalog.works, group.id),
        `作品 ${group.id} 只剩清单记录，请先补回媒体文件，或用 --id 指定另一作品`);
      check(!current || values.id === group.id,
        `来源的自动作品 ID ${group.id} 与已有作品相同。若确认要追加版本，请用 --id ${group.id}`);
      const title = current?.title ?? values.title ?? displayName(group.title, '未命名作品', 150);
      const collection = current?.collection ?? values.collection ?? '';
      if (current && ((values.title !== undefined && values.title !== title) ||
          (values.collection !== undefined && values.collection !== collection))) {
        report.warnings.push(`保留已有作品 ${group.id} 的标题和作品集`);
      }
      const available = current?.files.find(file => file.variant === current.preferred && !file.excluded) ??
        current?.files.find(file => !file.excluded);
      const preferred = available?.variant ?? files[0].variant;
      planned.push({ id: group.id, title, collection, preferred, action: current ? 'extend' : 'create', files });
    }
    report.after = mediaTotals(media);
    assertTotals(report.after);
    check(report.after.media - report.before.media <= maxAdditions,
      `一次最多添加 ${maxAdditions} 个新媒体，请分批导入`);

    const batch = [];
    const uploads = [];
    const edits = [];
    for (const group of planned) {
      const { id, title, collection, preferred, action, files } = group;
      const versions = [];
      for (const file of files) {
        const staged = await readSource(file, stream => library.stage(stream, file.ext, file.bytes));
        check(staged.sha256 === file.sha256 && staged.etag === file.etag,
          '校验后媒体已发生变化，请重新运行 ' + JSON.stringify(file.file));
        check(staged.design, '未能生成自动构图 ' + JSON.stringify(file.file));
        const kind = staged.video ? '动态' : '静态';
        const label = `${displayName(file.stem, '媒体', 65)}（${kind}）`;
        const key = PREFIX + 'works/' + id + '/' + file.variant + file.ext;
        uploads.push({ id, variant: file.variant, label, token: staged.token });
        batch.push({ ...staged, id, variant: file.variant, label, key });
        versions.push({ id: file.variant, label, key, source: file.file, bytes: staged.bytes, sha256: staged.sha256,
          width: staged.width, height: staged.height, codec: staged.codec, seconds: staged.seconds,
          design: staged.design });
      }
      edits.push({ id, title, collection, preferred });
      report.works.push({ id, title, collection, preferred, action, versions });
    }
    if (uploads.length) {
      const next = changes(snapshot.catalog, edits, active, batch);
      check(Buffer.byteLength(JSON.stringify(next, null, 2) + '\n') <= MB, '作品清单超出 1 MiB 限制');
      if (values.apply) {
        const current = await resolveOrdinary(location.file);
        check(!current.link && current.file === location.file, '图库路径已变化，请重新运行');
        await store.transaction(async () => {
          const fresh = await targetObjects(store);
          check(fingerprint(fresh) === before, '图库内容已变化，请重新预演后再发布');
          await initializeManifests(store, library.temp, fresh);
          const latest = await library.snapshot();
          store.pendingFiles = new Map(batch.map(file => [file.key, file]));
          await library.publish({ revision: latest.revision, uploads, edits });
        });
      }
    }
    if (!values.apply || !uploads.length) {
      check(before === fingerprint(await targetObjects(store)), '图库内容已变化，请重新预演');
    }
    output(report, values.json);
    return report;
  } finally {
    await rm(scratch, { recursive: true, force: true });
  }
}
