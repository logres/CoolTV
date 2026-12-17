import { createHash } from 'node:crypto';
import { lstat, link, mkdir, mkdtemp, open, readdir, realpath, rename, rm, unlink, writeFile } from 'node:fs/promises';
import path from 'node:path';
import { parseArgs } from 'node:util';
import { parseLibraryDocument } from './check-library.mjs';
import core from './core/library.cjs';
import iconCore from './core/icons.cjs';
import { crc32, planZip, writeChunk, writeZip } from './pack-zip.mjs';

const { allowed, CATALOG, ICONS, MB, GB, normalizeDesign, openVerifiedFile } = core;
const { normalizeIcons, encode } = iconCore;
const catalogName = path.posix.basename(CATALOG);
const iconsName = path.posix.basename(ICONS);
const iconLimit = 512 * 1024;
const commands = {
  pack: '<图库> --out <新文件.cooltv>',
  export: '<图库> --out <新站点目录>',
  'pack-icons': '<图库或 _icons.v1.json> --out <新文件.coolicons>',
};

const record = value => value !== null && typeof value === 'object' && !Array.isArray(value);
const reserved = /^(?:constructor|prototype|con|prn|aux|nul|com[0-9]|lpt[0-9])$/;
const validId = value => typeof value === 'string' && /^[a-z0-9][a-z0-9_-]{0,79}$/.test(value) && !reserved.test(value);
const count = (value, low, high) => Number.isInteger(value) && value >= low && value <= high;
const displayText = (value, limit, empty = false) => typeof value === 'string' &&
  value.length <= limit && (empty || value.trim().length > 0) && !/[\p{Cc}\p{Cs}]/u.test(value) &&
  !/^(?:[a-z]:[\\/]|[\\/]|file:)/i.test(value.trim());
const positive = value => Number.isFinite(value) && value > 0;
const workFields = {
  title: value => displayText(value, 150),
  number: value => typeof value === 'string' && /^\d+$/.test(value),
  collection: value => displayText(value, 40, true),
  order: value => count(value, 0, 2147483647),
  featured: value => typeof value === 'boolean',
};
const mediaFields = {
  width: value => count(value, 1, 16384),
  height: value => count(value, 1, 16384),
  audio: value => typeof value === 'boolean',
  seconds: positive,
  fps: positive,
  codec: value => displayText(value, 100),
  audioCodec: value => displayText(value, 100),
};

function check(ok, message) {
  if (!ok) throw Error(message);
}

async function stat(file) {
  try { return await lstat(file, { bigint: true }); }
  catch (error) { if (error.code === 'ENOENT') return null; throw error; }
}

function sameFile(first, second) {
  return sameIdentity(first, second) &&
    first.size === second.size && first.mtimeNs === second.mtimeNs && first.ctimeNs === second.ctimeNs;
}

function sameIdentity(first, second) {
  return !!(first?.isFile() && second?.isFile() && first.dev === second.dev && first.ino === second.ino);
}

async function ordinary(file) {
  const absolute = path.resolve(file);
  const root = path.parse(absolute).root;
  check(!/[\x00-\x1f\x7f]/.test(file) && !/^\\\\[.?]\\/.test(root), '不支持设备路径或带控制字符的路径');
  const parts = absolute.slice(root.length).split(path.sep).filter(Boolean);
  let current = await realpath(root);
  let info = await stat(current);
  for (const [index, part] of parts.entries()) {
    if (process.platform === 'win32') {
      check(!/[:<>"|?*]|[ .]$/.test(part) && !/^(?:con|prn|aux|nul|com[0-9¹²³]|lpt[0-9¹²³])(?:\.|$)/i.test(part),
        '不支持 Windows 设备名、备用数据流或特殊路径');
    }
    current = path.join(current, part);
    info = await stat(current);
    if (!info) return { file: path.join(current, ...parts.slice(index + 1)), info: null };
    check(!info.isSymbolicLink(), '导出路径不能包含符号链接或目录联接');
    if (index < parts.length - 1) check(info.isDirectory(), '导出路径的父级应是普通目录');
  }
  return { file: await realpath(current), info };
}

function within(file, directory) {
  const relative = path.relative(directory, file);
  return relative === '' || (!path.isAbsolute(relative) && relative !== '..' && !relative.startsWith('..' + path.sep));
}

function optionsFor(argv) {
  const [command, ...args] = argv;
  check(Object.hasOwn(commands, command), '未知导出命令');
  const usage = '用法 node tools/cooltv.mjs ' + command + ' ' + commands[command] + ' [--apply] [--json]';
  const { values, positionals, tokens } = parseArgs({ args, allowPositionals: true, tokens: true, options: {
    help: { type: 'boolean', short: 'h' }, out: { type: 'string' }, apply: { type: 'boolean' },
    json: { type: 'boolean' }, 'dry-run': { type: 'boolean' },
  } });
  if (values.help) return { usage };
  const names = tokens.filter(token => token.kind === 'option').map(token => token.name);
  check(new Set(names).size === names.length, '请勿重复传递导出参数');
  check(positionals.length === 1 && values.out?.trim(), usage);
  check(!values.apply || !values['dry-run'], '--apply 和 --dry-run 不能同时使用');
  const ext = command === 'pack' ? '.cooltv' : '.coolicons';
  check(command === 'export' || path.extname(values.out).toLowerCase() === ext, '输出文件扩展名应为 ' + ext);
  return { command, input: positionals[0], out: values.out, apply: values.apply, json: values.json };
}

async function manifestSource(input, name, directFile = false) {
  if (directFile && input.info?.isFile()) {
    check(path.basename(input.file) === name, '请选择 ' + name + ' 或图库目录');
    return input.file;
  }
  check(input.info?.isDirectory(), '请选择普通图库目录或 tv/live 目录');
  const direct = path.join(input.file, name);
  if (await stat(direct)) return direct;
  return path.join(input.file, 'tv', 'live', name);
}

async function readManifest(file, name, limit, strictVersion = false) {
  const source = await ordinary(file);
  const expected = Number(source.info?.size);
  check(source.info?.isFile() && count(expected, 1, limit), name + ' 缺失、非普通文件或超出大小限制');
  const handle = await openVerifiedFile(source.file, source.info);
  try {
    const bytes = Buffer.alloc(expected);
    for (let offset = 0; offset < expected;) {
      const next = await handle.read(bytes, offset, expected - offset, offset);
      check(next.bytesRead > 0, '读取期间清单发生变化');
      offset += next.bytesRead;
    }
    check(sameFile(source.info, await handle.stat({ bigint: true })), '读取期间清单发生变化');
    return { document: parseLibraryDocument(bytes, strictVersion), source };
  } finally { await handle.close(); }
}

async function checkManifestSnapshot(source) {
  const current = await ordinary(source.file);
  check(sameFile(source.info, current.info), '导出期间输入清单发生变化，请重新运行');
}

function pickValidated(item, validators, context) {
  return Object.fromEntries(Object.entries(validators).filter(([key]) => Object.hasOwn(item, key)).map(([key, valid]) => {
    check(valid(item[key]), context + ' 的 ' + key + ' 无效');
    return [key, item[key]];
  }));
}

function variantsFor(work, id) {
  const { preferred, variants = {}, metadata = {}, excludedVariants = [] } = work;
  check(record(variants) && Object.keys(variants).length <= 500 && record(metadata) && Object.keys(metadata).length <= 500,
    id + ' 的 variants 或 metadata 无效');
  check(Array.isArray(excludedVariants) && excludedVariants.length <= 500 && new Set(excludedVariants).size === excludedVariants.length &&
    excludedVariants.every(validId), id + ' 的 excludedVariants 无效');
  const declared = new Set([...Object.keys(variants), ...Object.keys(metadata)]);
  if (Object.hasOwn(work, 'preferred')) {
    check(validId(preferred) && !excludedVariants.includes(preferred), id + ' 的 preferred 无效或已退订');
    declared.add(preferred);
  }
  check([...declared].every(validId), id + ' 含有无效版本 ID');
  for (const variant of excludedVariants) declared.delete(variant);
  check(declared.size > 0, id + ' 缺少已订阅的清单版本');
  const selected = new Map();
  for (const variant of [...declared].sort()) {
    const label = Object.hasOwn(variants, variant) ? variants[variant] : variant;
    check(displayText(label, 70) && (!/^upl-[0-9a-f]{20}$/.test(variant) || Object.hasOwn(variants, variant)),
      id + '/' + variant + ' 缺少有效的版本名称');
    const details = Object.hasOwn(metadata, variant) ? metadata[variant] : {};
    check(record(details), id + '/' + variant + ' 的 metadata 应为对象');
    selected.set(variant, { label, details });
  }
  return selected;
}

function checkDeclaredFile(details, key, bytes) {
  if (Object.hasOwn(details, 'file')) {
    const declared = details.file;
    const dot = key.lastIndexOf('.');
    check(typeof declared === 'string' && declared.slice(0, dot) === key.slice(0, dot) &&
      declared.slice(dot).toLowerCase() === key.slice(dot), key + ' 的 metadata.file 必须指向对应的图库相对路径');
  }
  if (Object.hasOwn(details, 'bytes')) check(details.bytes === bytes, key + ' 与清单 bytes 不一致');
}

async function rowsFor(root, workId, selected) {
  const folder = await ordinary(path.join(root, 'works', workId));
  check(folder.info?.isDirectory(), workId + ' 缺少普通作品目录');
  const found = new Map();
  for (const entry of await readdir(folder.file, { withFileTypes: true })) {
    const ext = path.extname(entry.name).toLowerCase();
    const variant = entry.name.slice(0, entry.name.length - ext.length);
    if (!Object.hasOwn(allowed, ext) || !selected.has(variant)) continue;
    const key = 'works/' + workId + '/' + variant + ext;
    check(entry.isFile() && !found.has(variant), key + ' 不是普通文件或存在同名版本');
    const file = path.join(folder.file, entry.name);
    const info = await stat(file);
    const bytes = Number(info?.size);
    const video = ext === '.mp4';
    check(info?.isFile() && count(bytes, 1, (video ? 512 : 10) * MB), key + ' 文件为空、已变化或超出大小限制');
    const { details } = selected.get(variant);
    checkDeclaredFile(details, key, bytes);
    found.set(variant, { file, info, key, ext, bytes, video, workId, variant, details });
  }
  return [...selected.keys()].map(variant => {
    check(found.has(variant), workId + '/' + variant + ' 缺少已订阅的媒体文件');
    return found.get(variant);
  });
}

async function wallpaperPlan(input, command) {
  const catalogPath = await manifestSource(input, catalogName);
  const { document: catalog, source } = await readManifest(catalogPath, catalogName, MB);
  check(catalog?.version === 1 && record(catalog.works), '需要 version 为 1 和 works 对象');
  const root = path.dirname(catalogPath);
  const works = {};
  const rows = [];
  let bytes = 0;
  let images = 0;
  for (const [id, work] of Object.entries(catalog.works)) {
    check(validId(id) && record(work), '清单含有无效作品 ID 或作品项');
    check(!Object.hasOwn(work, 'subscribed') || typeof work.subscribed === 'boolean', id + ' 的 subscribed 无效');
    if (work.subscribed === false) continue;
    const selected = variantsFor(work, id);
    works[id] = {
      ...pickValidated(work, workFields, id), subscribed: true,
      preferred: work.preferred ?? (selected.has('original') ? 'original' : selected.keys().next().value),
      variants: Object.fromEntries([...selected].map(([variant, item]) => [variant, item.label])),
      metadata: {},
    };
    for (const row of await rowsFor(root, id, selected)) {
      bytes += row.bytes;
      if (!row.video) images += row.bytes;
      rows.push(row);
      check(rows.length <= 500 && images <= GB && bytes <= 6 * GB, '超出图库限制（500 个文件、图片 1 GiB、全部媒体 6 GiB）');
      check(command !== 'pack' || bytes < 0xffffffff, '.cooltv ZIP32 包必须小于 4 GiB。请拆分图库或使用 export');
    }
  }
  check(rows.length > 0, '图库没有已订阅的媒体，无法导出');
  return { works, rows, bytes, source };
}

function validHeader(ext, head) {
  if (ext === '.mp4') return head.toString('ascii', 4, 8) === 'ftyp';
  if (ext === '.png') return head.subarray(0, 8).toString('hex') === '89504e470d0a1a0a';
  if (ext === '.webp') return head.toString('ascii', 0, 4) === 'RIFF' && head.toString('ascii', 8, 12) === 'WEBP';
  return head.subarray(0, 3).toString('hex') === 'ffd8ff';
}

async function streamMedia(row, withCrc, write = null) {
  const current = await ordinary(row.file);
  const unchanged = row.key + ' 在导出期间发生变化，请重新运行';
  check(sameFile(row.info, current.info), unchanged);
  const handle = await openVerifiedFile(current.file, row.info);
  try {
    const md5 = createHash('md5');
    const sha256 = createHash('sha256');
    let crc = 0;
    let bytes = 0;
    for await (const chunk of handle.createReadStream({ autoClose: false, start: 0, end: row.bytes - 1 })) {
      if (!bytes) check(validHeader(row.ext, chunk), row.key + ' 的文件头与媒体类型不符');
      bytes += chunk.length;
      md5.update(chunk);
      sha256.update(chunk);
      if (withCrc) crc = crc32(chunk, crc);
      if (write) await write(chunk);
    }
    check(bytes === row.bytes && sameFile(row.info, await handle.stat({ bigint: true })), unchanged);
    return { etag: md5.digest('hex'), sha256: sha256.digest('hex'), crc };
  } finally { await handle.close(); }
}

function exportMetadata(row, actual) {
  const { details, bytes, key } = row;
  if (Object.hasOwn(details, 'etag')) {
    const etag = typeof details.etag === 'string' && details.etag.replace(/^"(.*)"$/, '$1').toLowerCase();
    check(etag === actual.etag || /^[a-f0-9]{32}-[1-9]\d*$/.test(etag), key + ' 与清单 ETag 不一致');
  }
  if (Object.hasOwn(details, 'sha256')) {
    check(typeof details.sha256 === 'string' && details.sha256.toLowerCase() === actual.sha256, key + ' 与清单 SHA-256 不一致');
  }
  const metadata = pickValidated(details, mediaFields, key);
  if (row.video) {
    check((!metadata.codec || ['h264', 'hevc'].includes(metadata.codec)) && !(metadata.width > 4096 || metadata.height > 2400),
      key + ' 的 MP4 编码或尺寸超出电视限制');
  }
  if (Object.hasOwn(details, 'design')) {
    const design = normalizeDesign(details.design);
    check(design && (!row.video || design.fit !== 'paper'), key + ' 的构图无效');
    metadata.design = design;
  }
  return { ...metadata, file: key, bytes, sha256: actual.sha256, etag: actual.etag };
}

export async function readIconSet(location) {
  const input = await ordinary(location);
  const file = input.info?.isFile() && input.file.toLowerCase().endsWith('.coolicons') ?
    input.file : await manifestSource(input, iconsName, true);
  const { document, source } = await readManifest(file, iconsName, iconLimit, true);
  check(document?.version === 1, '需要 version 为 1 的图标清单');
  const icons = normalizeIcons(document.icons);
  return { icons, data: encode(icons), source };
}

async function finishWallpaperPlan(plan, pack) {
  for (const row of plan.rows) {
    const actual = await streamMedia(row, pack);
    row.crc = actual.crc;
    row.sha256 = actual.sha256;
    plan.works[row.workId].metadata[row.variant] = exportMetadata(row, actual);
  }
  plan.data = Buffer.from(JSON.stringify({ version: 1, works: plan.works }) + '\n', 'utf8');
  check(plan.data.length <= MB, '输出作品清单超过 1 MiB');
  if (pack) {
    plan.zip = planZip([{ key: CATALOG, data: plan.data, bytes: plan.data.length, crc: crc32(plan.data) },
      ...plan.rows.map(row => ({ ...row, key: 'tv/live/' + row.key }))]);
  }
  return plan;
}

async function writeMedia(row, handle) {
  const result = await streamMedia(row, false, chunk => writeChunk(handle, chunk));
  check(result.sha256 === row.sha256, row.key + ' 在导出期间发生变化，请重新运行');
}

async function writeSite(folder, plan) {
  await mkdir(folder);
  for (const row of plan.rows) {
    const file = path.join(folder, row.key);
    await mkdir(path.dirname(file), { recursive: true });
    const handle = await open(file, 'wx');
    try { await writeMedia(row, handle); }
    finally { await handle.close(); }
  }
  await writeFile(path.join(folder, 'index.json'), plan.data, { flag: 'wx' });
}

async function writeArchive(file, plan) {
  const handle = await open(file, 'wx');
  try {
    await writeZip(handle, plan.zip, row => row.data ? writeChunk(handle, row.data) : writeMedia(row, handle));
  } finally { await handle.close(); }
}

async function copyExclusively(from, to, expectedBytes) {
  const source = await open(from, 'r');
  try {
    const target = await open(to, 'wx+');
    let identity;
    try {
      identity = await target.stat({ bigint: true });
      const hash = createHash('sha256');
      let bytes = 0;
      for await (const chunk of source.createReadStream({ autoClose: false })) {
        bytes += chunk.length;
        check(bytes <= expectedBytes, '暂存包大小与导出计划不符');
        hash.update(chunk);
        await writeChunk(target, chunk);
      }
      check(bytes === expectedBytes, '暂存包大小与导出计划不符');
      await target.sync();
      const copied = createHash('sha256');
      const written = await target.stat({ bigint: true });
      for await (const chunk of target.createReadStream({ autoClose: false, start: 0, end: expectedBytes - 1 })) {
        copied.update(chunk);
      }
      check(written.size === BigInt(expectedBytes) && copied.digest('hex') === hash.digest('hex') &&
        sameFile(written, await stat(to)), '复制包的大小或校验值不符');
      await target.close();
    } catch (error) {
      await target.close().catch(() => {});
      if (sameIdentity(identity, await stat(to))) await unlink(to);
      throw error;
    }
  } finally { await source.close(); }
}

export async function publishNewPackage(from, to, expectedBytes, linkFile = link) {
  try { await linkFile(from, to); }
  catch (error) {
    if (!['EPERM', 'ENOTSUP', 'EOPNOTSUPP', 'ENOSYS', 'EXDEV', 'EACCES'].includes(error.code)) throw error;
    // FAT/exFAT and some Windows app packages disallow hard links. Use exclusive creation there.
    await copyExclusively(from, to, expectedBytes);
  }
}

async function publish(out, directory, source, populate, expectedBytes) {
  const area = await mkdtemp(path.join(path.dirname(out), '.cooltv-export-'));
  const result = path.join(area, 'payload');
  try {
    await populate(result);
    await checkManifestSnapshot(source);
    check(!(await ordinary(out)).info, '输出目标已存在，请指定新路径');
    if (directory) {
      // A parallel completed export has an index and cannot be replaced by a directory rename.
      await rename(result, out);
    } else {
      try { await publishNewPackage(result, out, expectedBytes); }
      catch (error) {
        if (error.code === 'EEXIST') throw Error('输出目标已存在，请指定新路径');
        throw error;
      }
    }
  } finally { await rm(area, { recursive: true, force: true }); }
}

export async function runPack(argv) {
  const options = optionsFor(argv);
  if (options.usage) {
    console.log(options.usage + '\n默认预演，--apply 创建输出，--json 输出预演或执行结果。输出目标须为新路径，父目录须已存在。');
    return;
  }
  const input = await ordinary(options.input);
  const output = await ordinary(options.out);
  check(!output.info, '输出目标已存在，请指定新路径');
  const parent = await ordinary(path.dirname(output.file));
  check(parent.info?.isDirectory(), '输出父目录须已存在');
  if (input.info?.isDirectory()) check(!within(output.file, input.file), '输出目标须位于输入图库之外');
  const { command, apply, json } = options;
  const mode = apply ? 'apply' : 'dry-run';
  const report = { ok: true, command, mode, output: output.file };
  if (command === 'pack-icons') {
    const { icons, data, source } = await readIconSet(input.file);
    if (apply) await publish(output.file, false, source, file => writeFile(file, data, { flag: 'wx' }), data.length);
    else await checkManifestSnapshot(source);
    Object.assign(report, { icons: icons.length, bytes: data.length });
  } else {
    const pack = command === 'pack';
    const plan = await finishWallpaperPlan(await wallpaperPlan(input, command), pack);
    if (apply) await publish(output.file, !pack, plan.source,
      file => pack ? writeArchive(file, plan) : writeSite(file, plan), plan.zip?.size);
    else await checkManifestSnapshot(plan.source);
    Object.assign(report, {
      works: Object.keys(plan.works).length, media: plan.rows.length, bytes: plan.bytes,
      manifestBytes: plan.data.length, outputBytes: plan.zip?.size ?? plan.bytes + plan.data.length,
    });
  }
  const summary = report.icons !== undefined ? `图标 ${report.icons}` : `作品 ${report.works}，媒体 ${report.media}`;
  console.log(json ? JSON.stringify(report) : `${apply ? '已导出' : '预演'} ${JSON.stringify(report.output)}，${summary}，${report.bytes} 字节`);
  return report;
}
