'use strict';

const fs = require('node:fs/promises');
const path = require('node:path');
const { Aliyun, CATALOG, ICONS, check, digest, fail, mark } = require('./library.cjs');
const { decode, encode } = require('./icons.cjs');
const { LocalStore } = require('./local-store.cjs');

function executable(name, base) {
  return typeof name === 'string' && /[\\/]/.test(name) ? path.resolve(base, name) : name;
}

async function readConfig(file) {
  const absolute = path.resolve(file);
  let config;
  try {
    config = JSON.parse(await fs.readFile(absolute, 'utf8').then(text => text.replace(/^\uFEFF/, '')));
  } catch (error) {
    fail(error.code === 'ENOENT' ? '找不到指定的 OSS 配置文件' : '无法读取 OSS 配置文件，请检查 JSON 格式');
  }
  const fields = ['bucket', 'region', 'profile', 'prefix', 'aliyun', 'ffmpeg', 'ffprobe'];
  check(config && !Array.isArray(config) && typeof config === 'object' &&
    Object.entries(config).every(([key, value]) => fields.includes(key) && typeof value === 'string' && value.trim()),
  '配置文件仅接受 bucket、region、profile、prefix、aliyun、ffmpeg 和 ffprobe。凭据由阿里云 CLI 管理');
  const dir = path.dirname(absolute);
  for (const name of ['aliyun', 'ffmpeg', 'ffprobe']) config[name] = executable(config[name], dir);
  return config;
}

// Only explicit targets are valid. No implicit library, persistent cache, or
// default remote. Each command owns the lifetime of its scratch directory.
async function settings({ config: file, library, scratch, ffmpeg, ffprobe }) {
  check(Boolean(file) !== Boolean(library), '请指定一个本地图库或 OSS 配置文件');
  const config = file ? await readConfig(file) : {};
  config.profile ??= 'cooltv';
  const remote = file ? new Aliyun(config) : new LocalStore(library);
  const destination = file ? { mode: 'oss', bucket: config.bucket, region: config.region } :
    { mode: 'local', root: path.resolve(library) };
  const dataDir = scratch ? path.join(scratch, 'work') : undefined;
  if (library && dataDir) {
    const relative = path.relative(path.join(library, 'tv', 'live'), dataDir);
    check(relative.startsWith('..' + path.sep) || relative === '..' || path.isAbsolute(relative),
      '缓存目录必须位于本地图库的 tv/live/ 目录之外');
  }
  const mediaTools = { ffmpeg: executable(ffmpeg, process.cwd()) || config.ffmpeg || 'ffmpeg',
    ffprobe: executable(ffprobe, process.cwd()) || config.ffprobe || 'ffprobe' };
  return { remote, destination, dataDir, mediaTools };
}

async function planManifests(store, objects) {
  check(objects.has(CATALOG) || [...objects.keys()].every(key => key === ICONS),
    '图库中已有文件但缺少作品目录。请恢复原目录，或使用空的 tv/live/ 前缀', 409);
  const existing = objects.get(CATALOG);
  if (existing) {
    let data;
    try {
      data = JSON.parse((await store.readCatalog(existing)).toString('utf8').replace(/^\uFEFF/, ''));
    } catch (error) {
      if (error.status) throw error;
      fail('已有作品目录无效，初始化已停止', 409);
    }
    check(data?.version === 1 && data.works && typeof data.works === 'object' && !Array.isArray(data.works) &&
      Object.values(data.works).every(row => row && typeof row === 'object' && !Array.isArray(row)),
      '已有作品目录无效，初始化已停止', 409);
  }
  if (objects.has(ICONS)) {
    const previous = objects.get(ICONS);
    check(previous.bytes > 0 && previous.bytes <= 512*1024, '已有图标库大小无效，初始化已停止', 409);
    const icons = await store.readIcons();
    check(icons.length === previous.bytes && digest(icons, 'md5') === previous.etag, '图标库发生变化，请重试', 409);
    decode(icons);
  }
  return [
    { key: CATALOG, data: Buffer.from('{"version":1,"works":{}}\n'), create: (file, hash) => store.createCatalog(file, hash) },
    { key: ICONS, data: encode([]), create: (file, hash) => store.putIcons(file, hash, true) },
  ].filter(({ key }) => !objects.has(key));
}

async function initializeManifests(store, tmp, objects) {
  const defaults = await planManifests(store, objects);
  const created = [];
  for (const { key, data, create } of defaults) {
    await fs.mkdir(tmp, { recursive: true });
    const file = path.join(tmp, mark() + '.json');
    await fs.writeFile(file, data, { flag: 'wx' });
    try {
      await create(file, digest(data));
    } finally {
      await fs.unlink(file);
    }
    created.push({ key, data });
  }
  if (created.length) {
    const result = await store.list();
    check(created.every(({ key, data }) => result.get(key)?.etag === digest(data, 'md5')),
      '未能确认已初始化的清单，请重新运行 init 或检查图库', 409);
  }
  return created.map(({ key }) => key);
}

module.exports = { settings, planManifests, initializeManifests };
