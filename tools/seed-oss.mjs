import { constants } from 'node:fs';
import { copyFile, mkdtemp, rm, rmdir, writeFile } from 'node:fs/promises';
import { createRequire } from 'node:module';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { pathToFileURL } from 'node:url';
import { parseArgs } from 'node:util';
import { planLibrary } from './send-library.mjs';

const require = createRequire(import.meta.url);
const { allowed, CATALOG, ICONS, PREFIX, MEDIA_KEY, MB, digest, hashFile, normalizeDesign } =
  require('./core/library.cjs');
const { decode, encode } = require('./core/icons.cjs');
const { settings } = require('./core/setup.cjs');
const usage = '用法 node tools/seed-oss.mjs <图库根目录或 tv/live> --config <OSS 配置文件> [--icons] [--apply]';

function optionsFor(args) {
  let parsed;
  try {
    parsed = parseArgs({ args, allowPositionals: true, options: {
      config: { type: 'string' }, icons: { type: 'boolean' }, apply: { type: 'boolean' }, help: { type: 'boolean', short: 'h' },
    } });
  } catch { throw Error('启动参数无效'); }
  if (parsed.values.help) return { help: true };
  if (parsed.positionals.length !== 1 || !parsed.values.config?.trim()) {
    throw Error('请指定一个本地图库和 --config 文件');
  }
  return { root: parsed.positionals[0], config: parsed.values.config, icons: parsed.values.icons === true, apply: parsed.values.apply === true };
}

function pick(fields, keys) {
  return Object.fromEntries(keys.filter(key => Object.hasOwn(fields, key)).map(key => [key, fields[key]]));
}

function manifest(key, data) {
  return { key, data, bytes: data.length, etag: digest(data, 'md5'), sha256: digest(data) };
}

export async function planSeed(root, { includeIcons = false } = {}) {
  const { files } = await planLibrary(root, { includeIcons });
  const source = JSON.parse(files.find(file => file.key === CATALOG).data);
  const iconFile = files.find(file => file.key === ICONS);
  const icons = iconFile ? decode(Buffer.from(iconFile.data)) : [];
  const catalog = { version: 1, works: {} };
  const media = [];
  for (const file of files) {
    if (file.key === CATALOG || file.key === ICONS) continue;
    if (!MEDIA_KEY.test(file.key)) {
      throw Error(file.key + ' 不符合 OSS 媒体路径，请使用小写扩展名并重新检查图库');
    }
    const [, workId, filename] = file.key.slice(PREFIX.length).split('/');
    const ext = path.posix.extname(filename);
    const variant = filename.slice(0, -ext.length);
    const { etag, sha256 } = await hashFile(file.source);
    if (sha256 !== file.hash) throw Error(file.key + ' 发生变化，请检查文件并重试');
    const work = source.works[workId];
    if (!Object.hasOwn(catalog.works, workId)) {
      catalog.works[workId] = {
        ...pick(work, ['title', 'number', 'collection', 'order', 'featured']),
        subscribed: true, variants: {}, metadata: {},
      };
    }
    const entry = catalog.works[workId];
    entry.variants[variant] = Object.hasOwn(work.variants ?? {}, variant) ? work.variants[variant] : variant;
    const original = Object.hasOwn(work.metadata ?? {}, variant) ? work.metadata[variant] : {};
    const details = pick(original, ['width', 'height', 'audio', 'seconds', 'fps']);
    for (const field of ['codec', 'audioCodec']) {
      if (typeof original[field] === 'string' && /^[a-z0-9][a-z0-9_.-]{0,63}$/i.test(original[field])) {
        details[field] = original[field];
      }
    }
    const design = normalizeDesign(original.design);
    entry.metadata[variant] = { ...details, etag, sha256, ...(design ? { design } : {}) };
    media.push({ key: file.key, source: file.source, bytes: file.bytes, mime: allowed[ext], etag, sha256 });
  }
  for (const [workId, work] of Object.entries(catalog.works)) {
    const preferred = source.works[workId].preferred;
    work.preferred = typeof preferred === 'string' && Object.hasOwn(work.variants, preferred) ? preferred
      : Object.hasOwn(work.variants, 'original') ? 'original' : Object.keys(work.variants).sort()[0];
    const revision = source.works[workId].preferenceRevision;
    if (typeof revision === 'string' && /^[a-f0-9]{16}$/.test(revision)) work.preferenceRevision = revision;
  }
  if (!media.length && !icons.length) throw Error('没有可发布的订阅媒体或图标。只需创建空清单时，请运行 node tools/cooltv.mjs init');
  const catalogBytes = Buffer.from(JSON.stringify(catalog, null, 2) + '\n', 'utf8');
  if (catalogBytes.length > MB) throw Error('生成的作品清单超过 1 MiB，请分出一个较小的图库');
  return { media, icons: iconFile ? manifest(ICONS, encode(icons)) : null, catalog: manifest(CATALOG, catalogBytes) };
}

async function verifyList(remote, expected) {
  const actual = await remote.list();
  if (actual.size !== expected.length || expected.some(row => {
    const object = actual.get(row.key);
    return object?.etag !== row.etag || object.bytes !== row.bytes;
  })) {
    throw Error('OSS 对象与发布计划不一致，请检查 tv/live/ 中的对象');
  }
}

export async function applySeed(plan, remote) {
  await remote.verifyBucket();
  if ((await remote.list()).size) {
    throw Error('目标 tv/live/ 前缀已有对象。请使用全新空前缀，已有图库请用 sync 更新');
  }
  const dir = await mkdtemp(path.join(tmpdir(), 'cooltv-oss-seed-'));
  const temporary = path.join(dir, 'payload');
  let started = false;
  try {
    for (const row of plan.media) {
      try {
        await copyFile(row.source, temporary, constants.COPYFILE_EXCL);
        const { etag, sha256 } = await hashFile(temporary);
        if (etag !== row.etag || sha256 !== row.sha256) throw Error(row.key + ' 发生变化，请重新检查本地图库');
        started = true;
        await remote.put(row.key, temporary, row.mime, row.sha256, false);
      } finally {
        await rm(temporary, { force: true });
      }
    }
    started = true;
    if (plan.icons) {
      await writeFile(temporary, plan.icons.data, { flag: 'wx' });
      await remote.putIcons(temporary, plan.icons.sha256, true);
      await rm(temporary);
    }
    await verifyList(remote, [...plan.media, plan.icons].filter(Boolean));
    await writeFile(temporary, plan.catalog.data, { flag: 'wx' });
    await remote.createCatalog(temporary, plan.catalog.sha256);
    await verifyList(remote, [...plan.media, plan.icons, plan.catalog].filter(Boolean));
  } catch (error) {
    if (started) throw Error(error.message + '。请检查 OSS 中是否已创建部分对象，工具会保留这些文件');
    throw error;
  } finally {
    await rm(temporary, { force: true });
    await rmdir(dir);
  }
}

async function main(args) {
  try {
    const options = optionsFor(args);
    if (options.help) {
      console.log(usage);
      return;
    }
    const plan = await planSeed(options.root, { includeIcons: options.icons });
    if (!options.apply) {
      console.log('本地预演  ' + plan.media.length + ' 个媒体' + (plan.icons ? '，含独立图标清单' : ''));
      for (const { key, bytes } of [...plan.media, plan.icons, plan.catalog].filter(Boolean)) console.log(key + '  ' + bytes + ' 字节');
      return;
    }
    const { remote, destination } = await settings({ config: options.config });
    await applySeed(plan, remote);
    console.log('已发布并校验 oss://' + destination.bucket + '/' + PREFIX + '  ' + plan.media.length + ' 个媒体' + (plan.icons ? '，含独立图标清单' : ''));
  } catch (error) {
    console.error(error.status ? error.message : error.code ? '读写失败（' + error.code + '）' : error.message);
    process.exitCode = 1;
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) await main(process.argv.slice(2));
