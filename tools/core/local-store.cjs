'use strict';

const fs = require('node:fs/promises');
const path = require('node:path');
const { constants, createWriteStream } = require('node:fs');
const { pipeline } = require('node:stream/promises');
const { CATALOG, ICONS, PREFIX, MEDIA_KEY, MB, check, digest, hashFile, info, mark, openVerifiedFile } = require('./library.cjs');
const folderMetadata = /^(?:desktop\.ini|thumbs\.db)$/i;
const unavailableLinks = new Set(['ENOSYS', 'ENOTSUP', 'EOPNOTSUPP', 'EPERM']);

async function lstat(file) {
  try {
    return await fs.lstat(file, { bigint: true });
  } catch (error) {
    if (error.code !== 'ENOENT') throw error;
    return null;
  }
}

function signature(stat) {
  return [stat.ino, stat.size, stat.mtimeNs, stat.ctimeNs].join('-');
}

class LocalStore {
  constructor(root) {
    this.root = path.resolve(root);
    this.hashes = new Map();
  }

  async withWriteLock(write) {
    const root = await this.directory([], true);
    const lock = path.join(root, '.cooltv-write-lock');
    try {
      await fs.mkdir(lock);
    } catch (error) {
      if (error.code === 'EEXIST') check(false, '本地图库正由另一个进程写入，请稍后刷新。若之前异常退出，请参照说明处理写入锁', 409);
      throw error;
    }
    try {
      return await write();
    } finally {
      await fs.rmdir(lock);
    }
  }

  async directory(parts, create = false) {
    let dir = this.root;
    if (create) await fs.mkdir(dir, { recursive: true });
    for (const part of [...parts, '']) {
      const stat = await lstat(dir);
      if (!stat) return null;
      check(stat.isDirectory() && !stat.isSymbolicLink(), '本地图库路径不是普通目录', 409);
      if (!part) return dir;
      dir = path.join(dir, part);
      if (create) {
        await fs.mkdir(dir).catch(error => {
          if (error.code !== 'EEXIST') throw error;
        });
      }
    }
  }

  async objectFile(key, create = false) {
    const parts = key.split('/');
    check(key.startsWith(PREFIX) && parts.every(part => part && !part.startsWith('.') &&
      !/[\u0000-\u001f\u007f\\:<>"|?*]/u.test(part)), '本地图库文件路径无效');
    const name = parts.pop();
    const dir = await this.directory(parts, create);
    check(dir, '本地图库文件已移除', 409);
    const file = path.join(dir, name);
    const stat = await lstat(file);
    check(!stat || (stat.isFile() && !stat.isSymbolicLink()), '本地图库对象不是普通文件', 409);
    return { file, stat };
  }

  async list() {
    const objects = new Map();
    const hashes = new Map();
    const root = await this.directory(['tv', 'live']);
    if (!root) return objects;
    const scan = async (dir, prefix) => {
      for (const entry of await fs.readdir(dir, { withFileTypes: true })) {
        if (entry.name.startsWith('.') || entry.isSymbolicLink()) continue;
        if (entry.isFile() && folderMetadata.test(entry.name)) continue;
        const file = path.join(dir, entry.name);
        const key = prefix + entry.name;
        if (entry.isDirectory()) await scan(file, key + '/');
        if (!entry.isFile()) continue;
        const stat = await lstat(file);
        if (!stat?.isFile() || stat.isSymbolicLink()) continue;
        const modified = new Date(Number(stat.mtimeMs)).toISOString();
        const bytes = Number(stat.size);
        const stamp = signature(stat);
        const checkHash = (key === CATALOG || key === ICONS) ? bytes <= MB : info({ key, bytes, etag: 'available' });
        let etag = 'ignored-' + digest(stamp, 'md5');
        if (checkHash) {
          const cached = this.hashes.get(key);
          etag = cached?.stamp === stamp ? cached.etag : (await hashFile(file)).etag;
          check(signature(await lstat(file) || {}) === stamp, '读取期间本地文件发生变化，请刷新', 409);
          hashes.set(key, { stamp, etag });
        }
        objects.set(key, { key, bytes, etag, modified });
        check(objects.size <= 1000, '本地图库文件超过 1000 个，已暂停读取', 409);
      }
    };
    await scan(root, PREFIX);
    this.hashes = hashes;
    return objects;
  }

  async readManifest(key, maxBytes) {
    const { file, stat } = await this.objectFile(key);
    check(stat?.size > 0 && stat.size <= maxBytes, '本地清单缺失或大小无效', 409);
    return fs.readFile(file);
  }

  async readCatalog(object) {
    const data = await this.readManifest(CATALOG, MB);
    check(object?.bytes === data.length && object.etag === digest(data, 'md5'), '本地作品目录发生变化，请刷新', 409);
    return data;
  }

  readIcons() {
    return this.readManifest(ICONS, 512 * 1024);
  }

  async write(key, source, sha256, create) {
    const { file, stat } = await this.objectFile(key, true);
    check(!create || !stat, '本地图库已有同名文件，请刷新', 409);
    const temp = path.join(path.dirname(file), '.' + mark() + '.tmp');
    try {
      await fs.copyFile(source, temp, constants.COPYFILE_EXCL);
      check((await hashFile(temp)).sha256 === sha256, '待发布文件发生变化', 409);
      if (create) {
        try {
          await fs.link(temp, file).catch(error => {
            if (!unavailableLinks.has(error.code)) throw error;
            return fs.copyFile(temp, file, constants.COPYFILE_EXCL);
          });
        } catch (error) {
          if (error.code === 'EEXIST') check(false, '本地图库已有同名文件，请刷新', 409);
          throw error;
        }
      } else {
        await fs.rename(temp, file);
      }
    } finally {
      await fs.unlink(temp).catch(() => {});
    }
  }

  createCatalog(file, sha256) {
    return this.write(CATALOG, file, sha256, true);
  }

  putIcons(file, sha256, create) {
    return this.write(ICONS, file, sha256, create);
  }

  async put(key, file, mime, sha256, overwrite = false) {
    check((key === CATALOG && overwrite) || (!overwrite && MEDIA_KEY.test(key)), '写入目录无效');
    return this.write(key, file, sha256, !overwrite);
  }

  async download(object, target) {
    check(info(object), '文件不可读取');
    const { file, stat } = await this.objectFile(object.key);
    check(stat && Number(stat.size) === object.bytes, '原文件发生变化，请刷新', 409);
    const handle = await openVerifiedFile(file, stat);
    try {
      await pipeline(handle.createReadStream({ autoClose: false, end: object.bytes - 1 }),
        createWriteStream(target, { flags: 'wx' }));
    } finally {
      await handle.close();
    }
    check((await hashFile(target)).etag === object.etag, '原文件发生变化，请刷新', 409);
  }

  async removeStaged(object) {
    check(info(object) && MEDIA_KEY.test(object.key), '只支持撤回本次导入已验证的壁纸文件');
    const { file, stat } = await this.objectFile(object.key);
    check(stat && Number(stat.size) === object.bytes && (await hashFile(file)).etag === object.etag,
      '原文件发生变化，请刷新', 409);
    await fs.unlink(file);
  }
}

module.exports = { LocalStore };
