import { createHash } from 'node:crypto';
import { createReadStream } from 'node:fs';
import { lstat, readFile, readdir } from 'node:fs/promises';
import { createRequire } from 'node:module';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

const require = createRequire(import.meta.url);
const { allowed, dimensions, normalizeDesign, MB, GB } = require('./core/library.cjs');
const { normalizeIcons } = require('./core/icons.cjs');

const catalogName = '_catalog.v1.json';
const iconsName = '_icons.v1.json';
const idPattern = /^[a-z0-9][a-z0-9_-]{0,79}$/;
const md5Pattern = /^(?:[0-9a-f]{32}(?:-[0-9]+)?|"[0-9a-f]{32}(?:-[0-9]+)?")$/i;
const shaPattern = /^[0-9a-f]{64}$/i;
const protectedNames = new Set(['constructor', 'prototype', '__proto__']);
const record = value => Boolean(value && typeof value === 'object' && !Array.isArray(value));
const id = value => typeof value === 'string' && idPattern.test(value);
const integer = (value, low, high) => Number.isInteger(value) && value >= low && value <= high;
const cleanText = value => typeof value === 'string' && !/[\x00-\x1f\x7f]/.test(value);
const caption = (value, max, allowEmpty = false) => cleanText(value) && value.trim().length <= max &&
  (allowEmpty || value.trim().length > 0);
const safeName = value => JSON.stringify(value);

async function stat(file) {
  try { return await lstat(file); }
  catch (error) {
    if (error.code === 'ENOENT') return null;
    throw error;
  }
}

async function directory(file) {
  return (await stat(file))?.isDirectory() ?? false;
}

async function liveRoot(root) {
  if (!await directory(root)) throw Error('请选择普通的图库目录或 tv/live 目录');
  const names = await readdir(root);
  if (names.includes(catalogName) || path.basename(root) === 'live') return root;
  const tv = path.join(root, 'tv');
  if (await directory(tv) && await directory(path.join(tv, 'live'))) return path.join(tv, 'live');
  if (names.includes('works') || names.includes(iconsName)) return root;
  throw Error('找不到 tv/live 或作品清单');
}

function checkJsonKeys(text, strictVersion) {
  const scopes = [];
  let previous, checkVersion = false;
  // JSON.parse validates structure first. This pass retains duplicate field names and the version token.
  for (const [token] of text.matchAll(/"(?:\\[\s\S]|[^"\\])*"|[{}\[\]:]|-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?|true|false|null/g)) {
    if (checkVersion && token !== '1') throw Error('图标清单 version 应写为整数 1');
    checkVersion = false;
    if (token === '{') scopes.push(new Set());
    if (token === '[') scopes.push(null);
    if (token === '}' || token === ']') scopes.pop();
    if (token === ':') {
      const key = JSON.parse(previous);
      const fields = scopes.at(-1);
      if (fields.has(key)) throw Error('JSON 含重复字段名');
      fields.add(key);
      checkVersion = strictVersion && scopes.length === 1 && key === 'version';
    }
    previous = token;
  }
}

export function parseLibraryDocument(bytes, strictVersion = false) {
  let text, data;
  try {
    text = new TextDecoder('utf-8', { fatal: true, ignoreBOM: true }).decode(bytes);
    data = JSON.parse(text);
  } catch {
    throw Error('需要有效的 UTF-8 JSON，且无 BOM');
  }
  checkJsonKeys(text, strictVersion);
  return data;
}

async function manifest(root, name, limit, strictVersion = false) {
  const file = path.join(root, name);
  const info = await stat(file);
  if (!info?.isFile() || !integer(info.size, 1, limit)) throw Error('清单缺失、非普通文件或超出大小限制');
  const bytes = await readFile(file);
  if (bytes.length !== info.size) throw Error('读取期间清单大小发生变化');
  return parseLibraryDocument(bytes, strictVersion);
}

function validPage(value) {
  if (!cleanText(value) || !/^https?:\/\//i.test(value)) return false;
  try {
    const url = new URL(value);
    return !url.username && !url.password;
  } catch { return false; }
}

function checkMetadata(details, fail) {
  if (!record(details)) return fail('metadata 的版本项应是对象');
  const rules = {
    etag: value => typeof value === 'string' && md5Pattern.test(value),
    sha256: value => typeof value === 'string' && shaPattern.test(value),
    width: value => integer(value, 1, 16384),
    height: value => integer(value, 1, 16384),
    audio: value => typeof value === 'boolean',
    seconds: value => Number.isFinite(value) && value > 0,
    fps: value => Number.isFinite(value) && value > 0,
    codec: cleanText,
    audioCodec: cleanText,
    source: cleanText,
    page: validPage,
  };
  for (const [field, valid] of Object.entries(rules)) {
    if (Object.hasOwn(details, field) && !valid(details[field])) fail('metadata.' + field + ' 格式无效');
  }
  if (Object.hasOwn(details, 'design')) {
    if (!normalizeDesign(details.design) || !['#FFFFFF', '#161C2C'].includes(details.design?.foreground)) {
      fail('design 构图参数无效');
    }
    if (!Object.hasOwn(details, 'etag')) fail('design 需要对应原文件的 metadata.etag');
  }
}

function checkWork(work, fail) {
  const rules = {
    title: value => caption(value, 150),
    number: value => typeof value === 'string' && /^\d+$/.test(value),
    collection: value => caption(value, 40, true),
    order: value => integer(value, 0, 2147483647),
    preferred: id,
    preferenceRevision: cleanText,
    subscribed: value => typeof value === 'boolean',
    featured: value => typeof value === 'boolean',
    source: cleanText,
    original: cleanText,
    alias: cleanText,
    page: validPage,
    excludedVariants: value => Array.isArray(value) && value.length <= 500 &&
      value.every(id) && new Set(value).size === value.length,
  };
  for (const [field, valid] of Object.entries(rules)) {
    if (Object.hasOwn(work, field) && !valid(work[field])) fail(field + ' 格式无效');
  }
  for (const field of ['variants', 'metadata']) {
    if (!Object.hasOwn(work, field)) continue;
    const items = work[field];
    if (!record(items) || Object.keys(items).length > 500) {
      fail(field + ' 应是最多含 500 个版本的对象');
      continue;
    }
    for (const [variant, item] of Object.entries(items)) {
      if (!id(variant)) {
        fail(field + ' 含有无效版本 ID');
      } else if (field === 'metadata') {
        checkMetadata(item, message => fail(variant + ' 的 ' + message));
      } else if (!caption(item, 70)) {
        fail(variant + ' 的版本名无效');
      }
    }
  }
  if (Array.isArray(work.excludedVariants) && work.excludedVariants.includes(work.preferred)) {
    fail('preferred 指向了已退订版本');
  }
}

function jpegSize(bytes) {
  if (bytes[0] !== 0xff || bytes[1] !== 0xd8) return null;
  for (let i = 2; i + 3 < bytes.length;) {
    if (bytes[i++] !== 0xff) return null;
    while (bytes[i] === 0xff) i++;
    const marker = bytes[i++];
    if (marker === 0xda || marker === 0xd9 || i + 2 > bytes.length) return null;
    const size = bytes.readUInt16BE(i);
    if (size < 2 || i + size > bytes.length) return null;
    if (marker >= 0xc0 && marker <= 0xcf && ![0xc4, 0xc8, 0xcc].includes(marker) && size >= 8) {
      return { width: bytes.readUInt16BE(i + 5), height: bytes.readUInt16BE(i + 3) };
    }
    i += size;
  }
  return null;
}

function imageSize(bytes, ext) {
  if (ext === '.jpg' || ext === '.jpeg') return jpegSize(bytes);
  if (ext === '.png') {
    if (bytes.length < 33 || bytes.subarray(0, 8).toString('hex') !== '89504e470d0a1a0a' ||
        bytes.readUInt32BE(8) !== 13 || bytes.toString('ascii', 12, 16) !== 'IHDR') return null;
    return { width: bytes.readUInt32BE(16), height: bytes.readUInt32BE(20) };
  }
  if (bytes.length < 25 || bytes.toString('ascii', 0, 4) !== 'RIFF' ||
      bytes.toString('ascii', 8, 12) !== 'WEBP') return null;
  const chunk = bytes.toString('ascii', 12, 16);
  if (chunk === 'VP8X' && bytes.length >= 30) {
    return { width: bytes.readUIntLE(24, 3) + 1, height: bytes.readUIntLE(27, 3) + 1 };
  }
  if (chunk === 'VP8L' && bytes[20] === 0x2f) {
    const size = bytes.readUInt32LE(21);
    return { width: (size & 0x3fff) + 1, height: ((size >> 14) & 0x3fff) + 1 };
  }
  if (chunk === 'VP8 ' && bytes.length >= 30 && bytes.subarray(23, 26).toString('hex') === '9d012a') {
    return { width: bytes.readUInt16LE(26) & 0x3fff, height: bytes.readUInt16LE(28) & 0x3fff };
  }
  return null;
}

async function verifyMedia(row, details, report) {
  const fail = message => report.errors.push(row.key + '  ' + message);
  const warn = message => report.warnings.push(row.key + '  ' + message);
  const { file, ext, bytes, video } = row;
  if (!integer(bytes, 1, (video ? 512 : 10) * MB)) return fail(video ? 'MP4 上限 512 MiB' : '图片上限 10 MiB');
  const md5 = createHash('md5');
  const sha256 = createHash('sha256');
  if (video) {
    let head, read = 0;
    for await (const chunk of createReadStream(file)) {
      head ??= chunk.subarray(0, 16);
      read += chunk.length;
      if (read > bytes) return fail('读取期间文件大小发生变化');
      md5.update(chunk);
      sha256.update(chunk);
    }
    if (read !== bytes) return fail('读取期间文件大小发生变化');
    if (head?.toString('ascii', 4, 8) !== 'ftyp') fail('MP4 文件头无效');
    if (details?.codec && !['h264', 'hevc'].includes(details.codec)) fail('MP4 codec 应为 h264 或 hevc');
    if (details?.width > 4096 || details?.height > 2400) fail('MP4 不得超过 4096 × 2400');
    if (details?.design?.fit === 'paper') fail('视频不能使用 paper 构图');
  } else {
    const buffer = await readFile(file);
    if (buffer.length !== bytes) return fail('读取期间文件大小发生变化');
    md5.update(buffer);
    sha256.update(buffer);
    const size = imageSize(buffer, ext);
    if (!size) fail('图片文件头与扩展名不符，或无法读取尺寸');
    if (size && !dimensions(size)) fail('图片解码尺寸超出电视限制');
    if (size && ['width', 'height'].some(key => Number.isInteger(details?.[key]) && size[key] !== details[key])) {
      fail('metadata 声明的尺寸与图片不符');
    }
  }
  const actual = { etag: md5.digest('hex'), sha256: sha256.digest('hex') };
  for (const [field, hash] of Object.entries(actual)) {
    if (!details || !Object.hasOwn(details, field)) continue;
    if (typeof details[field] === 'string' && details[field].replace(/^"|"$/g, '').toLowerCase() !== hash) {
      fail(field + ' 与文件内容不符');
    }
  }
  if (!details?.etag || !details?.sha256) warn('清单未提供完整的 MD5 和 SHA-256');
  return actual;
}

async function scanMedia(root, report) {
  const folder = path.join(root, 'works');
  const summary = new Map();
  const info = await stat(folder);
  if (!info) return summary;
  if (!info.isDirectory()) {
    report.errors.push('works 应是普通目录');
    return summary;
  }
  for (const work of await readdir(folder, { withFileTypes: true })) {
    if (work.name.startsWith('.')) continue;
    if (!work.isDirectory() || !id(work.name) || protectedNames.has(work.name)) {
      report.errors.push('works 中的作品目录无效  ' + safeName(work.name));
      continue;
    }
    const files = new Map();
    summary.set(work.name, files);
    const workFolder = path.join(folder, work.name);
    for (const row of await readdir(workFolder, { withFileTypes: true })) {
      if (row.name.startsWith('.')) continue;
      const key = 'works/' + work.name + '/' + row.name;
      if (!row.isFile()) {
        report.errors.push(safeName(key) + ' 应是普通文件');
        continue;
      }
      const ext = path.extname(row.name).toLowerCase();
      if (!Object.hasOwn(allowed, ext)) {
        report.warnings.push('已忽略其他文件  ' + safeName(key));
        continue;
      }
      const variant = row.name.slice(0, -ext.length);
      if (!id(variant) || files.has(variant)) {
        report.errors.push(safeName(key) + ' 的版本 ID 无效或重复');
        continue;
      }
      const file = path.join(workFolder, row.name);
      const fileInfo = await stat(file);
      if (!fileInfo?.isFile()) {
        report.errors.push(safeName(key) + ' 已变化，请重新检查');
        continue;
      }
      files.set(variant, { key, file, ext, bytes: fileInfo.size, video: ext === '.mp4' });
    }
  }
  return summary;
}

export async function checkLibrary(input, { partial = false, icons = true } = {}) {
  const root = await liveRoot(path.resolve(input));
  const report = { errors: [], warnings: [], works: 0, media: 0, icons: 0, bytes: 0 };
  if (partial) report.snapshot = { catalog: null, icons: null, media: [] };
  let catalog;
  try {
    catalog = await manifest(root, catalogName, MB);
    if (!record(catalog) || catalog.version !== 1 || !record(catalog.works)) throw Error('需要 version 为 1 和 works 对象');
  } catch (error) {
    report.errors.push(catalogName + '  ' + error.message);
    return report;
  }
  if (partial) report.snapshot.catalog = catalog;
  if (icons && await stat(path.join(root, iconsName))) {
    try {
      const list = await manifest(root, iconsName, 512 * 1024, true);
      if (!record(list) || Object.keys(list).length !== 2 || list.version !== 1 || !Array.isArray(list.icons) ||
          list.icons.some(icon => !record(icon) || Object.keys(icon).length !== 4)) {
        throw Error('图标清单或图标项字段无效');
      }
      const normalized = normalizeIcons(list.icons);
      report.icons = normalized.length;
      if (partial) report.snapshot.icons = normalized;
    } catch (error) { report.errors.push(iconsName + '  ' + error.message); }
  }
  const found = await scanMedia(root, report);
  let pictureBytes = 0;
  for (const [workId, work] of Object.entries(catalog.works)) {
    if (!record(work) || !id(workId) || protectedNames.has(workId)) {
      report.errors.push(catalogName + ' 含有无效作品 ID 或作品项');
      continue;
    }
    report.works++;
    const fail = message => report.errors.push(workId + '  ' + message);
    checkWork(work, fail);
    const expected = new Set([
      ...Object.keys(record(work.variants) ? work.variants : {}),
      ...Object.keys(record(work.metadata) ? work.metadata : {}),
      ...(Array.isArray(work.excludedVariants) ? work.excludedVariants.filter(id) : []),
      ...(id(work.preferred) ? [work.preferred] : []),
    ]);
    const files = found.get(workId);
    const missing = [...expected].filter(variant => id(variant) && !files?.has(variant));
    if (!partial && (missing.length || !files?.size)) {
      const message = missing.length ? '缺少文件 ' + missing.join('、') : '没有媒体文件';
      if (work.subscribed === false) report.warnings.push(workId + '  未订阅作品' + message + '（无需恢复订阅时可忽略）');
      else fail(message);
    }
    if (!partial && work.subscribed !== false && files?.size && Array.isArray(work.excludedVariants) &&
        [...files.keys()].every(variant => work.excludedVariants.includes(variant))) fail('已订阅作品至少应保留一版');
  }
  for (const [workId, files] of found) {
    if (files.size && !Object.hasOwn(catalog.works, workId)) report.errors.push(workId + '  缺少作品清单记录，电视导入会跳过');
    const work = Object.hasOwn(catalog.works, workId) ? catalog.works[workId] : null;
    for (const [variant, row] of files) {
      report.media++;
      report.bytes += row.bytes;
      if (!row.video) pictureBytes += row.bytes;
      if (report.media > 500 || pictureBytes > GB || report.bytes > 6 * GB) {
        report.errors.push('图库超出 500 个媒体、图片 1 GiB 或全部媒体 6 GiB 的上限');
        return report;
      }
      if (/^upl-[0-9a-f]{20}$/.test(variant) && (!record(work?.variants) || !Object.hasOwn(work.variants, variant))) {
        report.errors.push(row.key + '  上传版本缺少 variants 标签，电视会当作待发布');
      }
      const details = record(work?.metadata) && Object.hasOwn(work.metadata, variant) ? work.metadata[variant] : null;
      try {
        const hashes = await verifyMedia(row, details, report);
        if (partial && hashes) report.snapshot.media.push({ ...row, ...hashes, workId, variant });
      }
      catch (error) { report.errors.push(row.key + '  文件读取失败' + (error.code ? '（' + error.code + '）' : '')); }
    }
  }
  return report;
}

async function main(args) {
  if (args.length === 1 && ['-h', '--help'].includes(args[0])) {
    console.log('用法 node tools/check-library.mjs <图库根目录或 tv/live>');
    return;
  }
  if (args.length !== 1) {
    console.error('用法 node tools/check-library.mjs <图库根目录或 tv/live>');
    process.exitCode = 2;
    return;
  }
  try {
    const report = await checkLibrary(args[0]);
    for (const line of report.errors.slice(0, 50)) console.error('错误 ' + line);
    for (const line of report.warnings.slice(0, 50)) console.log('提示 ' + line);
    console.log('作品 ' + report.works + '，媒体 ' + report.media + '，图标 ' + report.icons +
      '，媒体合计 ' + (report.bytes / MB).toFixed(2) + ' MiB');
    console.log((report.errors.length ? '检查未通过' : '检查通过') + '，错误 ' + report.errors.length + '，提示 ' + report.warnings.length);
    if (report.errors.length) process.exitCode = 1;
  } catch (error) {
    console.error('检查失败 ' + (error.code || error.message));
    process.exitCode = 1;
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) await main(process.argv.slice(2));
