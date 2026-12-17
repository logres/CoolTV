import { lstat, mkdtemp, readFile, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { parseArgs, isDeepStrictEqual } from 'node:util';
import { checkLibrary } from './check-library.mjs';
import { applySeed, planSeed } from './seed-oss.mjs';
import { readIconSet } from './pack.mjs';
import core from './core/library.cjs';
import icons from './core/icons.cjs';
import setup from './core/setup.cjs';

const { Library, MB, PREFIX, changes, check, inspect, normalizeDesign, view } = core;
const { IconLibrary, normalizeIcons, vector } = icons;
const { settings, initializeManifests, planManifests } = setup;

const usage = {
  check: 'check <图库根目录或 tv/live>',
  list: 'list (--library <图库根目录> | --config <OSS 配置>)',
  init: 'init --config <OSS 配置> [--apply]',
  'sync-icons': 'sync-icons <图库、_icons.v1.json 或 .coolicons> --config <OSS 配置> [--name <图标库名>] [--revision <iconRevision>] [--apply]',
  seed: 'seed <图库根目录或 tv/live> --config <OSS 配置> [--icons] [--apply]',
  icon: `icon <应用包名> --library <图库根目录> [--apply]
    [--svg <单色 SVG>] [--label <应用名>] [--enable | --disable]
    [--revision <list 返回的 iconRevision>]`,
  edit: `edit <作品 ID> --library <图库根目录> [--apply]
    [--title <原名>] [--collection <系列>] [--order <非负整数>]
    [--subscribe | --unsubscribe] [--preferred <版本 ID>]
    [--variant <版本 ID> [--label <版本名>] [--exclude | --include]
      [--auto] [--layout left|right|bottom-left|bottom-right]
      [--tone 20..100] [--shade 0..90] [--fit cover|contain|paper]
      [--foreground "#FFFFFF"|"#161C2C"] [--accent "#RRGGBB"] [--desktop-scale 70..100]]
    [--ffmpeg <程序>] [--ffprobe <程序>] [--revision <list 返回的 revision>]
  --auto 重新分析指定版本，其他手动参数在分析后生效。退订只修改本地清单。`,
};
const designFields = ['layout', 'tone', 'shade', 'fit', 'foreground', 'accent', 'desktop-scale'];
const options = {
  check: [1, [], []],
  list: [0, ['library', 'config'], []],
  init: [0, ['config'], ['apply']],
  'sync-icons': [1, ['config', 'revision', 'name'], ['apply']],
  seed: [1, ['config'], ['apply', 'icons']],
  icon: [1, ['library', 'svg', 'label', 'revision'], ['apply', 'enable', 'disable']],
  edit: [1, ['library', 'title', 'collection', 'order', 'preferred', 'variant', 'label', 'revision',
    'ffmpeg', 'ffprobe', ...designFields], ['apply', 'auto', 'subscribe', 'unsubscribe', 'include', 'exclude']],
};

function parse(command, args) {
  const [count, strings, flags] = options[command];
  const spec = { help: { type: 'boolean', short: 'h' }, json: { type: 'boolean' } };
  for (const name of strings) spec[name] = { type: 'string' };
  for (const name of flags) spec[name] = { type: 'boolean' };
  const { values: v, positionals, tokens } = parseArgs({ args, options: spec, allowPositionals: true, tokens: true });
  if (v.help) return v;
  const names = tokens.filter(t => t.kind === 'option').map(t => t.name);
  check(names.length === new Set(names).size, '请勿重复传递参数');
  check(positionals.length === count && positionals.every(s => s.trim()), '用法 ' + usage[command]);
  for (const name of strings) {
    if (v[name] !== undefined && name !== 'collection') check(v[name].trim(), '--' + name + ' 不能为空');
  }
  if (['edit', 'icon', 'list'].includes(command)) check(Boolean(v.library) !== Boolean(v.config), '用法 ' + usage[command]);
  if (['seed', 'init', 'sync-icons'].includes(command)) check(v.config, '请指定 --config');
  return { ...v, item: positionals[0], mode: v.apply ? 'apply' : 'dry-run' };
}

function integer(value) {
  check(/^(?:0|[1-9]\d*)$/.test(value) && Number.isSafeInteger(Number(value)), '请使用非负整数');
  return Number(value);
}

function verifyRevision(v, revision) {
  check(!v.revision || v.revision === revision, '版本已变化，请重新列出并核对修改');
}

async function prepareDesign(lib, snap, file, v, fields) {
  let design = file.design;
  const paper = v.fit === 'paper' && design?.fit !== 'paper';
  if (v.auto || !design || paper) {
    const local = path.join(lib.temp, 'input' + file.ext);
    await lib.remote.download(snap.objects.get(PREFIX + file.key), local);
    const poster = lib.poster(file.etag);
    const details = await inspect(local, file.ext, poster, lib.mediaTools);
    const result = await lib.analyzePreview(poster, file.etag, file.video, { path: local, seconds: details.seconds });
    check(!paper || result.analysis.paperEligible, '只有白底图片可使用纸面构图');
    if (v.auto || !design) design = result.design;
  }
  const next = { ...design };
  for (const key of fields) {
    const numeric = ['tone', 'shade', 'desktop-scale'].includes(key);
    next[key === 'desktop-scale' ? 'desktopScale' : key] = numeric ? integer(v[key]) : v[key];
    next.mode = 'manual';
  }
  const normalized = normalizeDesign(next);
  check(normalized, '构图参数无效，请查阅 edit --help');
  return normalized;
}

async function editLibrary(lib, v) {
  const snap = await lib.snapshot();
  verifyRevision(v, snap.revision);
  const { works } = view(snap);
  const work = works.find(w => w.id === v.item);
  check(work && !work.files.some(f => f.pending), '找不到作品或作品仍有待发布版本');
  const edit = { id: work.id };
  for (const key of ['title', 'collection', 'preferred']) if (v[key] !== undefined) edit[key] = v[key];
  if (v.order !== undefined) edit.order = integer(v.order);
  check(!(v.subscribe && v.unsubscribe), '请只选一种订阅状态');
  if (v.subscribe || v.unsubscribe) edit.subscribed = Boolean(v.subscribe);
  const fields = designFields.filter(name => v[name] !== undefined);
  const perVariant = Boolean(v.label || v.include || v.exclude || v.auto || fields.length);
  check(perVariant === Boolean(v.variant), '单版操作需要 --variant 和对应修改项');
  if (perVariant) {
    const file = work.files.find(f => f.variant === v.variant);
    check(file, '未找到指定版本');
    if (v.label) edit.labels = { [file.variant]: v.label };
    check(!(v.include && v.exclude), '请只选一种版本订阅状态');
    if (v.exclude || v.include) {
      const set = new Set(work.files.filter(f => f.excluded).map(f => f.variant));
      if (v.exclude) set.add(file.variant);
      else set.delete(file.variant);
      edit.excludedVariants = [...set];
      check(set.size < work.files.length, '退订最后一个版本请使用 --unsubscribe');
      check(!set.has(edit.preferred ?? work.preferred), '请同时用 --preferred 指定仍订阅的版本');
    }
    if (v.auto || fields.length) edit.designs = { [file.variant]: await prepareDesign(lib, snap, file, v, fields) };
  }
  check(Object.keys(edit).length > 1, '请指定至少一个修改项');
  const proposed = changes(snap.catalog, [edit], works, []);
  check(Buffer.byteLength(JSON.stringify(proposed, null, 2) + '\n') <= MB, '作品清单超出 1 MiB');
  const before = snap.catalog.works[work.id];
  const changed = !isDeepStrictEqual(before, proposed.works[work.id]);
  const applied = v.apply && changed ? await lib.publish({ revision: snap.revision, edits: [edit] }) : null;
  return { mode: v.mode, changed, revision: applied?.revision ?? snap.revision, id: work.id, edit,
    ...(v.include ? { includeOnSync: work.id + '/' + v.variant } : {}) };
}

async function editIcon(lib, v) {
  check(!(v.enable && v.disable), '请只选一种图标状态');
  check(v.svg || v.enable || v.disable || v.label, '请指定图标修改项');
  const store = new IconLibrary(lib);
  const state = await store.state();
  verifyRevision(v, state.revision);
  const old = state.icons.find(i => i.packageName === v.item);
  check(old || (v.svg && v.label), '新图标需要 --svg 和 --label');
  let paths = old?.paths;
  if (v.svg) {
    const file = await lstat(v.svg);
    check(file.isFile() && file.size <= 512 * 1024, '请选择不超过 512 KiB 的普通 SVG 文件');
    paths = vector(await readFile(v.svg, 'utf8'), true);
  }
  const item = { packageName: v.item, label: v.label ?? old?.label, paths,
    enabled: v.disable ? false : v.enable ? true : old?.enabled ?? true };
  const rows = normalizeIcons(old ? state.icons.map(i => i === old ? item : i) : [...state.icons, item]);
  const changed = !isDeepStrictEqual(rows, state.icons);
  const next = v.apply && changed ? await store.publish({ revision: state.revision, icons: rows }) : state;
  return { mode: v.mode, changed, iconRevision: next.revision,
    packageName: item.packageName, label: item.label.trim(), enabled: item.enabled, paths: paths.length };
}

// Merge only the supplied packages. No wallpaper manifest or media is read or published.
export async function syncIcons(lib, v) {
  const { icons: incoming } = await readIconSet(v.item);
  const store = new IconLibrary(lib, v.name);
  await lib.remote.verifyBucket();
  const state = await store.state();
  verifyRevision(v, state.revision);
  const merged = new Map(state.icons.map(item => [item.packageName, item]));
  const packages = [];
  for (const icon of incoming) {
    if (isDeepStrictEqual(merged.get(icon.packageName), icon)) continue;
    merged.set(icon.packageName, icon);
    packages.push(icon.packageName);
  }
  const icons = normalizeIcons([...merged.values()]);
  const changed = packages.length > 0;
  const next = changed && v.apply ? await store.publish({ revision: state.revision, icons }) : state;
  return { mode: v.mode, ...(v.name ? { name: v.name } : {}), changed, packages, iconRevision: next.revision };
}

async function manage(command, v, tmp) {
  if (command === 'check') return checkLibrary(v.item);
  const { remote, dataDir, destination, mediaTools } = await settings({ ...v, scratch: tmp });
  if (command === 'seed') {
    const plan = await planSeed(v.item, { includeIcons: Boolean(v.icons) });
    if (v.apply) await applySeed(plan, remote);
    return { mode: v.mode, bucket: destination.bucket, prefix: PREFIX,
      files: [...plan.media, plan.icons, plan.catalog].filter(Boolean).map(({ key, bytes }) => ({ key, bytes })) };
  }
  if (command === 'init') {
    if (v.apply) await remote.verifyBucket();
    const objects = await remote.list();
    const create = v.apply ? await initializeManifests(remote, tmp, objects) :
      (await planManifests(remote, objects)).map(row => row.key);
    return { mode: v.mode, bucket: destination.bucket, prefix: PREFIX, create };
  }
  const lib = new Library(remote, dataDir, { mediaTools });
  if (command === 'sync-icons') return { bucket: destination.bucket, prefix: PREFIX, ...await syncIcons(lib, v) };
  if (command === 'list') {
    const snap = await lib.snapshot();
    const state = await new IconLibrary(lib).state(snap.objects);
    return { ...view(snap), iconRevision: state.revision,
      icons: state.icons.map(({ packageName, label, enabled }) => ({ packageName, label, enabled })) };
  }
  const report = await checkLibrary(v.library, { icons: command === 'icon' });
  check(report.errors.length === 0, '本地图库未通过检查。' + report.errors.slice(0, 3).join('，'));
  if (command === 'icon') return editIcon(lib, v);
  return editLibrary(lib, v);
}

function print(command, result) {
  if (command === 'check') {
    for (const line of result.errors.slice(0, 50)) console.error('错误  ' + line);
    for (const line of result.warnings.slice(0, 50)) console.log('提示  ' + line);
    console.log((result.errors.length ? '检查未通过' : '检查通过') + '  作品 ' + result.works +
      '  媒体 ' + result.media + '  图标 ' + result.icons + '  ' + (result.bytes / MB).toFixed(2) + ' MiB');
    return;
  }
  if (command === 'list') {
    for (const work of result.works) {
      console.log((work.subscribed ? '订阅  ' : '退订  ') + work.id + '  ' + work.title);
      for (const f of work.files) {
        const mark = f.pending ? '待发布' : f.excluded ? '退订' : f.variant === work.preferred ? '首选' : '    ';
        console.log('    ' + [mark, f.variant, f.label, f.ext.slice(1), f.width && f.height ? f.width + '×' + f.height : '',
          f.design?.layout, f.design?.tone].filter(Boolean).join('  '));
      }
    }
    for (const i of result.icons) console.log((i.enabled ? '启用  ' : '停用  ') + i.packageName + '  ' + i.label);
    return;
  }
  console.log(result.mode === 'dry-run' ? '预演' : result.changed === false ? '无需修改' : '已执行');
  if (result.bucket) console.log('oss://' + result.bucket + '/' + result.prefix);
  if (result.create) console.log(result.create.join('\n') || '清单已存在');
  if (result.files) for (const file of result.files) console.log(file.key + '  ' + file.bytes + ' 字节');
  if (result.packages) for (const pkg of result.packages) console.log('合并图标  ' + pkg);
  if (result.packageName) console.log([result.packageName, result.label, result.enabled ? '启用' : '停用'].join('  '));
  if (result.edit) console.log(JSON.stringify(result.edit, null, 2));
  if (result.includeOnSync) console.log('恢复 OSS 中的该版本时，给 sync 加上 --include ' + result.includeOnSync);
}

export async function runManage(command, args) {
  const v = parse(command, args);
  if (v.help) return console.log('node tools/cooltv.mjs ' + usage[command] + '\n  --json 输出结构化结果');
  const tmp = await mkdtemp(path.join(tmpdir(), 'cooltv-cli-'));
  try {
    const result = await manage(command, v, tmp);
    if (v.json) console.log(JSON.stringify(result, null, 2));
    else print(command, result);
    if (result.errors?.length) process.exitCode = 1;
    return result;
  } finally {
    await rm(tmp, { recursive: true, force: true });
  }
}
