import { constants } from 'node:fs';
import { copyFile, lstat, mkdtemp, rm, rmdir, writeFile } from 'node:fs/promises';
import { createRequire } from 'node:module';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { isDeepStrictEqual, parseArgs } from 'node:util';
import { checkLibrary, parseLibraryDocument } from './check-library.mjs';

const require = createRequire(import.meta.url);
const { allowed, CATALOG, ICONS, PREFIX, MEDIA_KEY, MB, GB, JSON_MIME, digest, hashFile, info, normalizeDesign } =
  require('./core/library.cjs');
const { encode, normalizeIcons } = require('./core/icons.cjs');
const { settings } = require('./core/setup.cjs');
const workFields = ['title', 'number', 'collection', 'order', 'featured'];
const mediaFields = ['width', 'height', 'audio', 'seconds', 'fps', 'codec', 'audioCodec'];
const idPattern = /^[a-z0-9][a-z0-9_-]{0,79}$/;
const stagedId = /^upl-[0-9a-f]{20}$/;
const iconLimit = 512 * 1024;
const usage = '用法 node tools/cooltv.mjs sync <图库目录或 tv/live> --config <cloud.json> [--apply] [--json] [--icons] [--include <作品 ID>/<版本 ID>]';
const record = value => Boolean(value && typeof value === 'object' && !Array.isArray(value));
const own = (object, key) => object && Object.hasOwn(object, key) ? object[key] : undefined;
const pick = (object, keys) => Object.fromEntries(keys.filter(key => Object.hasOwn(object, key)).map(key => [key, object[key]]));
const cleanHash = value => typeof value === 'string' ? value.replace(/^"|"$/g, '').toLowerCase() : '';
const workMedia = new RegExp('^works/([a-z0-9][a-z0-9_-]{0,79})/([^/]+)\\.(?:jpe?g|webp|png|mp4)$', 'i');

function optionsFor(args) {
  let parsed;
  try {
    parsed = parseArgs({ args, allowPositionals: true, tokens: true, options: {
      config: { type: 'string' }, apply: { type: 'boolean' }, json: { type: 'boolean' },
      icons: { type: 'boolean' }, include: { type: 'string', multiple: true }, help: { type: 'boolean', short: 'h' },
    } });
  } catch { throw Error('同步参数无效。' + usage); }
  if (parsed.values.help) return { help: true };
  const names = parsed.tokens.filter(t => t.kind === 'option' && t.name !== 'include').map(t => t.name);
  if (new Set(names).size !== names.length) throw Error('只有 --include 可重复传入');
  if (parsed.positionals.length !== 1 || !parsed.values.config?.trim()) throw Error(usage);
  return { root: parsed.positionals[0], ...parsed.values };
}

function fingerprint(objects) {
  const entries = [...objects.keys()].sort().map(key => [key, objects.get(key).etag, objects.get(key).bytes]);
  return digest(JSON.stringify(entries));
}

async function snapshot(remote, icons) {
  const objects = await remote.list();
  const current = objects.get(CATALOG);
  if (!current || current.bytes < 1 || current.bytes > MB) throw Error('OSS 缺少有效的 v1 作品清单，请先初始化或恢复作品目录');
  const catalogBytes = await remote.readCatalog(current);
  if (catalogBytes.length !== current.bytes || digest(catalogBytes, 'md5') !== current.etag) {
    throw Error('读取期间 OSS 作品清单发生变化，请重试');
  }
  const catalog = parseLibraryDocument(catalogBytes);
  if (catalog?.version !== 1 || !record(catalog.works)) throw Error('OSS 作品清单需要 v1 格式');
  for (const [id, work] of Object.entries(catalog.works)) {
    if (!record(work) || (work.subscribed !== undefined && typeof work.subscribed !== 'boolean') ||
        (work.excludedVariants !== undefined && (!Array.isArray(work.excludedVariants) ||
          work.excludedVariants.length > 500 || new Set(work.excludedVariants).size !== work.excludedVariants.length ||
          !work.excludedVariants.every(variant => typeof variant === 'string' && variant.length)))) {
      throw Error('OSS 作品 ' + JSON.stringify(id) + ' 的订阅字段无效');
    }
  }
  let previousIcons = [];
  const currentIcons = objects.get(ICONS);
  if (icons && currentIcons) {
    if (currentIcons.bytes < 1 || currentIcons.bytes > iconLimit) throw Error('OSS 图标清单大小无效');
    const bytes = await remote.readIcons();
    if (bytes.length !== currentIcons.bytes || digest(bytes, 'md5') !== currentIcons.etag) {
      throw Error('读取期间 OSS 图标清单发生变化，请重试');
    }
    const data = parseLibraryDocument(bytes, true);
    if (data?.version !== 1) throw Error('OSS 图标清单需要 v1 格式');
    previousIcons = normalizeIcons(data.icons);
  }
  return { objects, catalog, icons: previousIcons };
}

function remoteMedia(objects) {
  const groups = new Map();
  for (const [key, object] of objects) {
    const relative = key.slice(PREFIX.length);
    if (key.length > 600 || /[\\\p{Cc}]/u.test(relative) || relative.split('/').some(part => !part || part.startsWith('.')) ||
        !Object.hasOwn(allowed, path.posix.extname(relative).toLowerCase())) continue;
    const parts = workMedia.exec(relative);
    const structured = parts && relative.startsWith('works/') && idPattern.test(parts[1]);
    const workId = structured ? parts[1] : 'flat/' + relative;
    const variant = structured ? parts[2] : path.posix.parse(relative).name;
    if (!groups.has(workId)) groups.set(workId, new Map());
    const variants = groups.get(workId);
    if (!variants.has(variant)) variants.set(variant, []);
    variants.get(variant).push({ ...object, key, video: /\.mp4$/i.test(key), supported: Boolean(info({ ...object, key })) });
  }
  return groups;
}

function declared(work) {
  return new Set([...Object.keys(work.variants ?? {}), ...Object.keys(work.metadata ?? {}),
    ...(work.preferred ? [work.preferred] : [])]);
}

function available(workId, work, variant, excluded) {
  return !excluded.has(variant) && (workId.startsWith('flat/') || !stagedId.test(variant) || own(work.variants, variant) !== undefined);
}

function reconcileMedia(workId, row, before, previous, previouslyDeclared) {
  const incompatible = () => Error(row.key + ' 的媒体内容或版本 ID 与 OSS 冲突，请使用新版本 ID');
  if (previous?.length > 1 || (previous?.length && (previous[0].key !== row.key ||
      previous[0].bytes !== row.bytes || previous[0].etag !== row.etag))) throw incompatible();
  const metadata = own(before?.metadata, row.variant);
  if (metadata?.sha256 && cleanHash(metadata.sha256) !== row.sha256 || metadata?.etag && cleanHash(metadata.etag) !== row.etag) {
    throw incompatible();
  }
  const recovering = metadata && (cleanHash(metadata.sha256) === row.sha256 || cleanHash(metadata.etag) === row.etag);
  if (!previous?.length && previouslyDeclared.has(row.variant) && !recovering) throw incompatible();
  if (!previous?.length && !recovering && before && before.subscribed !== false && row.variant !== 'upl-' + row.sha256.slice(0, 20)) {
    throw Error(workId + ' 已订阅，新增版本请通过 import --id ' + workId + ' 生成 upl- 版本后重试');
  }
}

function updateWork(workId, input, before, online, local, include, changes) {
  if (include.size && (!before || input.subscribed === false || before.subscribed === false && input.subscribed !== true)) {
    throw Error(workId + ' 需要是 OSS 已订阅作品，恢复整件作品可在本地设置 subscribed: true');
  }
  if (input.subscribed === false) return before ? { ...before, subscribed: false } : before;
  if (before?.subscribed === false && input.subscribed !== true) return before;
  if (before && (before.variants !== undefined && !record(before.variants) || before.metadata !== undefined && !record(before.metadata) ||
      Object.values(before.variants ?? {}).some(label => typeof label !== 'string') ||
      Object.values(before.metadata ?? {}).some(entry => !record(entry)))) throw Error(workId + ' 的 OSS 版本字段无效');

  const excluded = new Set(before?.excludedVariants ?? []);
  for (const variant of input.excludedVariants ?? []) {
    if (include.has(variant)) throw Error(workId + '/' + variant + ' 同时指定了退订和恢复');
    if (!excluded.has(variant) && !online.has(variant) && !local.has(variant)) {
      throw Error(workId + '/' + variant + ' 不存在，无法退订');
    }
    excluded.add(variant);
  }
  for (const variant of include) excluded.delete(variant);
  if (excluded.size > 500) throw Error(workId + ' 的退订版本超过 500 项');

  const work = { ...before, ...pick(input, workFields) };
  if (!before || input.subscribed === true && before.subscribed === false) work.subscribed = true;
  if (excluded.size) work.excludedVariants = [...excluded];
  else if (include.size && before?.excludedVariants?.length) delete work.excludedVariants;
  const selected = new Set([...declared(input), ...include]);
  const previouslyDeclared = new Set([...declared(before ?? {}), ...(before?.excludedVariants ?? [])]);
  if (!before && [...online.keys()].some(id => !selected.has(id) && available(workId, work, id, excluded))) {
    throw Error(workId + ' 在 OSS 中有未登记的媒体。请先核对这些版本，再在本地明确订阅或退订');
  }
  const candidates = new Set();
  for (const [variant, rows] of online) {
    if (rows.some(row => row.supported) && available(workId, work, variant, excluded)) candidates.add(variant);
  }
  for (const variant of selected) {
    if (excluded.has(variant)) continue;
    const row = local.get(variant);
    const previous = online.get(variant);
    if (!row) {
      if (previous?.length > 1) throw Error(workId + '/' + variant + ' 在 OSS 中存在多个同名版本，请先核对对象');
      if (!candidates.has(variant)) throw Error(workId + '/' + variant + ' 在本地和 OSS 中都没有可订阅媒体');
      continue;
    }
    if (!MEDIA_KEY.test(row.key)) throw Error(row.key + ' 需要小写扩展名以便发布到 OSS');
    reconcileMedia(workId, row, before, previous, previouslyDeclared);
    const localDetails = own(input.metadata, variant) ?? {};
    const design = normalizeDesign(localDetails.design);
    const details = { ...own(before?.metadata, variant), ...pick(localDetails, mediaFields),
      etag: row.etag, sha256: row.sha256, ...(design ? { design } : {}) };
    work.variants = { ...work.variants, [variant]: own(input.variants, variant) ?? own(before?.variants, variant) ?? variant };
    work.metadata = { ...work.metadata, [variant]: details };
    candidates.add(variant);
    if (previous?.length) changes.reuse.push(row);
    else changes.upload.push(row);
  }

  if (!candidates.size) throw Error(workId + ' 没有可订阅版本，请保留至少一版或明确退订整件作品');
  const preferred = input.preferred;
  if (preferred && !candidates.has(preferred)) {
    throw Error(workId + '/' + preferred + ' 已退订或缺少可订阅媒体，请指定其他首选');
  }
  const fallback = candidates.has('original') ? 'original' : [...candidates].filter(id => idPattern.test(id)).sort()[0];
  if (preferred || !before || before.preferred && !candidates.has(before.preferred)) {
    if (!fallback) throw Error(workId + ' 没有可用的 v1 首选版本');
    work.preferred = preferred ?? fallback;
    if (before && before.preferred !== work.preferred) {
      work.preferenceRevision = digest(JSON.stringify([before.preferenceRevision, before.preferred, work.preferred])).slice(0, 16);
    }
  }
  return work;
}

function ensureTvLimits(objects, catalog) {
  let count = 0, images = 0, total = 0;
  for (const [id, variants] of remoteMedia(objects)) {
    const work = own(catalog.works, id);
    const excluded = new Set(work?.excludedVariants ?? []);
    for (const [variant, rows] of variants) {
      count += rows.length;
      if (!work || work.subscribed === false || !available(id, work, variant, excluded)) continue;
      for (const row of rows.filter(row => row.supported)) {
        if (!row.video) images += row.bytes;
        total += row.bytes;
      }
    }
  }
  if (count > 500 || images > GB || total > 6 * GB) throw Error('合并后超过电视图库限制，最多 500 个媒体对象、订阅图片 1 GiB、订阅媒体合计 6 GiB');
}

export async function planSync(root, remote, { icons = false, include = [] } = {}) {
  const inclusions = new Map();
  for (const entry of include) {
    const [id, variant, remainder] = entry.split('/');
    if (remainder !== undefined || !idPattern.test(id) || !variant || !idPattern.test(variant) ||
        ['constructor', 'prototype'].includes(id)) throw Error('--include 需要有效的作品 ID/版本 ID');
    if (!inclusions.has(id)) inclusions.set(id, new Set());
    inclusions.get(id).add(variant);
  }
  const local = await checkLibrary(root, { partial: true, icons });
  if (local.errors.length) throw Error('本地图库检查未通过  ' + local.errors[0]);
  const { catalog: input, icons: sourceIcons, media } = local.snapshot;
  const previous = await snapshot(remote, sourceIcons?.length > 0);
  const catalog = structuredClone(previous.catalog);
  const online = remoteMedia(previous.objects);
  const localByWork = new Map();
  for (const item of media) {
    if (!localByWork.has(item.workId)) localByWork.set(item.workId, new Map());
    localByWork.get(item.workId).set(item.variant, { ...item, key: PREFIX + item.key });
  }
  const changes = { upload: [], reuse: [], works: [], icons: [] };
  const workIds = new Set([...Object.keys(input.works), ...inclusions.keys()]);
  for (const workId of workIds) {
    const work = own(input.works, workId) ?? {};
    const before = own(previous.catalog.works, workId);
    const merged = updateWork(workId, work, before, online.get(workId) ?? new Map(), localByWork.get(workId) ?? new Map(),
      inclusions.get(workId) ?? new Set(), changes);
    if (isDeepStrictEqual(before, merged)) continue;
    catalog.works[workId] = merged;
    changes.works.push({ id: workId, action: merged.subscribed === false ? 'unsubscribe' : before ? 'update' : 'add',
      excluded: (merged.excludedVariants ?? []).filter(id => !before?.excludedVariants?.includes(id)),
      included: (before?.excludedVariants ?? []).filter(id => !merged.excludedVariants?.includes(id)) });
  }
  const objectsAfterUpload = new Map(previous.objects);
  for (const row of changes.upload) objectsAfterUpload.set(row.key, row);
  if (changes.works.length || changes.upload.length) ensureTvLimits(objectsAfterUpload, catalog);
  const catalogBytes = changes.works.length ? Buffer.from(JSON.stringify(catalog, null, 2) + '\n') : null;
  if (catalogBytes?.length > MB) throw Error('合并后的作品清单超过 1 MiB');

  const iconMap = new Map(previous.icons.map(icon => [icon.packageName, icon]));
  for (const icon of sourceIcons ?? []) {
    if (isDeepStrictEqual(iconMap.get(icon.packageName), icon)) continue;
    iconMap.set(icon.packageName, icon);
    changes.icons.push(icon.packageName);
  }
  const iconBytes = changes.icons.length ? encode(normalizeIcons([...iconMap.values()])) : null;
  return { changes, catalogBytes, iconBytes, objects: previous.objects, fingerprint: fingerprint(previous.objects) };
}

async function verifyInventory(remote, expected) {
  if (fingerprint(await remote.list()) !== expected) {
    throw Error('OSS 对象或清单发生变化，请重新预演并核对当前状态');
  }
}

export async function applySync(plan, remote) {
  await remote.verifyBucket();
  await verifyInventory(remote, plan.fingerprint);
  if (!plan.changes.upload.length && !plan.catalogBytes && !plan.iconBytes) return false;
  const dir = await mkdtemp(path.join(tmpdir(), 'cooltv-oss-sync-'));
  const temporary = path.join(dir, 'payload');
  const expected = new Map(plan.objects);
  let attempted = false;
  try {
    for (const row of plan.changes.upload) {
      if (!(await lstat(row.file)).isFile()) throw Error(row.key + ' 在预演后发生变化');
      await copyFile(row.file, temporary, constants.COPYFILE_EXCL);
      const { etag, sha256 } = await hashFile(temporary);
      if (etag !== row.etag || sha256 !== row.sha256) throw Error(row.key + ' 在预演后发生变化');
      attempted = true;
      await remote.put(row.key, temporary, allowed[row.ext], sha256, false);
      expected.set(row.key, row);
      await rm(temporary);
    }
    // Check the complete inventory, including each new object's single-part MD5 and byte count.
    await verifyInventory(remote, fingerprint(expected));
    for (const [key, data] of [[CATALOG, plan.catalogBytes], [ICONS, plan.iconBytes]]) {
      if (!data) continue;
      await writeFile(temporary, data, { flag: 'wx' });
      await verifyInventory(remote, fingerprint(expected));
      attempted = true;
      if (key === CATALOG) await remote.put(key, temporary, JSON_MIME, digest(data), true);
      else await remote.putIcons(temporary, digest(data), !expected.has(ICONS));
      expected.set(key, { etag: digest(data, 'md5'), bytes: data.length });
      await rm(temporary);
      await verifyInventory(remote, fingerprint(expected));
    }
    return true;
  } catch (error) {
    if (attempted) throw Error(error.message + '。OSS 可能已保留部分媒体或清单修改，请重新预演核对后再重试', { cause: error });
    throw error;
  } finally {
    await rm(temporary, { force: true });
    await rmdir(dir);
  }
}

export async function runSync(args) {
  const options = optionsFor(args);
  if (options.help) {
    console.log(usage);
    return;
  }
  const { remote, destination } = await settings({ config: options.config });
  const plan = await planSync(options.root, remote, { icons: options.icons, include: options.include });
  const changed = options.apply ? await applySync(plan, remote) : null;
  const { upload, reuse, works, icons } = plan.changes;
  const result = { mode: options.apply ? 'apply' : 'dry-run', changed, prefix: PREFIX, bucket: destination.bucket,
    fingerprint: plan.fingerprint, upload: upload.map(({ key, bytes }) => ({ key, bytes })), reuse: reuse.map(({ key }) => key), works, icons };
  if (options.json) {
    console.log(JSON.stringify(result, null, 2));
    return;
  }
  const actions = { add: '新增作品', update: '更新作品', unsubscribe: '退订作品' };
  console.log((options.apply ? changed ? '已同步并核验' : '无需修改' : '只读预演') + '  ' + PREFIX);
  for (const row of upload) console.log('上传媒体  ' + row.key + '  ' + row.bytes + ' 字节');
  for (const row of reuse) console.log('复用媒体  ' + row.key);
  for (const row of works) {
    console.log(actions[row.action] + '  ' + row.id);
    for (const variant of row.excluded) console.log('退订版本  ' + row.id + '/' + variant);
    for (const variant of row.included) console.log('恢复版本  ' + row.id + '/' + variant);
  }
  for (const id of icons) console.log('合并图标  ' + id);
  console.log('上传 ' + upload.length + '，复用 ' + reuse.length + '，变更作品 ' + works.length + '，变更图标 ' + icons.length);
}
