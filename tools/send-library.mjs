import { execFile } from 'node:child_process';
import { createHash, randomBytes } from 'node:crypto';
import { constants, createReadStream } from 'node:fs';
import { copyFile, lstat, mkdtemp, readFile, readdir, rm, rmdir } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { pathToFileURL } from 'node:url';
import { parseArgs, promisify } from 'node:util';
import { checkLibrary } from './check-library.mjs';

const execute = promisify(execFile);
const release = 'io.github.logres.cooltv';
const catalogName = '_catalog.v1.json';
const iconsName = '_icons.v1.json';
const id = /^[a-z0-9][a-z0-9_-]{0,79}$/;
const mediaName = /^([a-z0-9][a-z0-9_-]{0,79})\.(jpe?g|png|webp|mp4)$/i;
const usage = '用法 node tools/send-library.mjs <图库根目录或 tv/live> --serial <序列号> [--dry-run] [--adb <程序>] [--adb-server-port <端口>] [--package <包名>]';
const nextStep = '请在电视选择「图库 → 来源 → 本地导入 → 扫描导入目录」。';
const occupied = '电视 inbox 已有其他文件或未完成的图库。请手动整理 inbox，或改用 U 盘目录选择或 OSS。';

export function optionsFor(args) {
  let parsed;
  try {
    parsed = parseArgs({ args, allowPositionals: true, options: {
      help: { type: 'boolean', short: 'h' },
      serial: { type: 'string' },
      'dry-run': { type: 'boolean' },
      adb: { type: 'string' },
      'adb-server-port': { type: 'string' },
      package: { type: 'string' },
    } });
  } catch { throw Error('启动参数无效'); }
  const { values, positionals } = parsed;
  if (values.help) return { help: true };
  if (positionals.length !== 1) throw Error('请传入一个图库目录');
  return { root: positionals[0], ...deviceOptions(values), dryRun: Boolean(values['dry-run']) };
}

export function deviceOptions(values, allowNoSerial = false) {
  if ((!allowNoSerial || values.serial !== undefined) && !/^[A-Za-z0-9\[][A-Za-z0-9._:%\[\]-]{0,191}$/.test(values.serial ?? '')) {
    throw Error('必须通过 --serial 指定 adb devices 显示的电视序列号');
  }
  const app = values.package ?? release;
  const custom = app === process.env.COOLTV_APPLICATION_ID && app.length <= 200 &&
    /^[A-Za-z][A-Za-z0-9_]*(?:[.][A-Za-z][A-Za-z0-9_]*)+$/.test(app);
  if (!custom && ![release, release + '.debug'].includes(app)) throw Error('不支持该应用包名');
  const port = values['adb-server-port'] ?? '5037';
  if (!/^[0-9]{1,5}$/.test(port) || Number(port) < 1 || Number(port) > 65535) throw Error('ADB 端口无效');
  const adb = values.adb ?? 'adb';
  if (!adb.trim() || /[\x00-\x1f\x7f]/.test(adb)) throw Error('ADB 程序路径无效');
  return { app, port, adb, serial: values.serial };
}

async function stat(file) {
  try { return await lstat(file); }
  catch (error) { if (error.code === 'ENOENT') return null; throw error; }
}

async function sha256(file) {
  const hash = createHash('sha256');
  for await (const chunk of createReadStream(file)) hash.update(chunk);
  return hash.digest('hex');
}

async function manifestFile(root, filename, optional = false) {
  const source = path.join(root, filename);
  const info = await stat(source);
  if (!info && optional) return null;
  const limit = filename === catalogName ? 1024 * 1024 : 512 * 1024;
  if (!info?.isFile() || info.size < 1 || info.size > limit) throw Error(filename + ' 缺失或文件无效');
  const bytes = await readFile(source);
  return {
    key: 'tv/live/' + filename, source, bytes: bytes.length,
    hash: createHash('sha256').update(bytes).digest('hex'), data: bytes.toString('utf8'),
  };
}

export async function planLibrary(input, { includeIcons = true } = {}) {
  const absolute = path.resolve(input);
  if (!(await stat(absolute))?.isDirectory()) throw Error('图库目录无效');
  const tv = path.join(absolute, 'tv');
  const root = (await stat(path.join(absolute, catalogName))) ? absolute : path.join(tv, 'live');
  if (root !== absolute && (!(await stat(tv))?.isDirectory() || !(await stat(root))?.isDirectory())) {
    throw Error('找不到普通的 tv/live 目录');
  }
  const catalog = await manifestFile(root, catalogName);
  const icons = includeIcons ? await manifestFile(root, iconsName, true) : null;
  const report = await checkLibrary(root, { icons: includeIcons });
  if (report.errors.length) throw Error('本地图库检查未通过  ' + report.errors[0]);
  for (const manifest of [catalog, icons].filter(Boolean)) {
    if (await sha256(manifest.source) !== manifest.hash) throw Error('检查期间清单发生变化，请重试');
  }
  const { works } = JSON.parse(catalog.data);
  const files = [];
  const directories = ['tv/live'];
  for (const [workId, work] of Object.entries(works)) {
    if (work.subscribed === false) continue;
    const workDir = path.join(root, 'works', workId);
    const relative = 'tv/live/works/' + workId;
    if (!id.test(workId) || !(await stat(workDir))?.isDirectory()) throw Error('作品目录发生变化，请重试');
    const selected = new Set([...Object.keys(work.variants ?? {}), ...Object.keys(work.metadata ?? {}),
      ...(work.preferred ? [work.preferred] : [])]);
    const excluded = new Set(work.excludedVariants ?? []);
    for (const variant of excluded) selected.delete(variant);
    if (!selected.size) throw Error(workId + ' 缺少订阅版本，请在 variants 中列出至少一个要发送的版本');
    const entries = await readdir(workDir, { withFileTypes: true });
    for (const entry of entries) {
      const matched = mediaName.exec(entry.name);
      if (!entry.isFile() || !matched || !selected.has(matched[1])) continue;
      selected.delete(matched[1]);
      const source = path.join(workDir, entry.name);
      const info = await stat(source);
      if (!info?.isFile()) throw Error(relative + ' 下的版本文件刚刚变化');
      const hash = await sha256(source);
      const expected = work.metadata?.[matched[1]]?.sha256;
      if (expected && hash !== expected.toLowerCase()) throw Error(relative + ' 下的版本文件刚刚变化');
      files.push({ key: relative + '/' + entry.name, source, bytes: info.size, hash });
    }
    if (selected.size) throw Error(relative + ' 缺少要发送的版本文件');
    directories.push(relative);
  }
  if (icons) files.push(icons);
  files.push(catalog);
  return { files, directories };
}

/** A token directory carries one wallpaper set OR exactly one explicitly chosen icon pack. */
export async function planTv(input) {
  const source = path.resolve(input);
  const info = await stat(source);
  if (info?.isDirectory()) return planLibrary(source, { includeIcons: false });
  const ext = path.extname(source).toLowerCase();
  const icons = ext === '.coolicons';
  if (!info?.isFile() || (!icons && ext !== '.cooltv') || info.size < 1 ||
      info.size > (icons ? 512 * 1024 : 6 * 1024 ** 3 + 8 * 1024 ** 2)) {
    throw Error('请选择 v1 图库目录、.cooltv 壁纸包或 .coolicons 图标包');
  }
  if (icons) {
    const { default: library } = await import('./core/icons.cjs');
    library.decode(await readFile(source));
  } else {
    const header = createReadStream(source, { start: 0, end: 3 });
    const bytes = [];
    for await (const chunk of header) bytes.push(chunk);
    if (Buffer.concat(bytes).toString('hex') !== '504b0304') throw Error('壁纸包头无效');
  }
  const key = 'tv/live/' + (icons ? 'icons.coolicons' : 'wallpapers.cooltv');
  return { single: true, files: [{ key, source, bytes: info.size, hash: await sha256(source) }], directories: ['tv/live'] };
}

export async function runAdb(options, args) {
  const env = { ...process.env };
  const blocked = new Set(['ADB_SERVER_SOCKET', 'ANDROID_ADB_SERVER_ADDRESS', 'ANDROID_ADB_SERVER_PORT',
    'COOLTV_OSS_KEY_ID', 'COOLTV_OSS_KEY_SECRET']);
  for (const name of Object.keys(env)) if (blocked.has(name.toUpperCase())) delete env[name];
  try {
    const selected = options.serial ? ['-s', options.serial] : [];
    const timeout = options.timeoutMs ?? (args[0] === 'push' ? 900000 : 300000);
    const result = await execute(options.adb, ['-H', 'localhost', '-P', options.port, ...selected, ...args],
      { env, windowsHide: true, timeout, maxBuffer: 2 * 1024 * 1024 });
    return result.stdout;
  } catch (error) {
    const operation = args[0] === 'push' ? '文件发送' : '设备检查或写入';
    if (error.code === 'ENOENT') throw Error('找不到 ADB，请安装 Platform-Tools 或指定 --adb');
    throw Error(operation + '失败，请确认设备已授权、ADB 端口正确且电视仍有可用空间');
  }
}

async function copyVerifiedPayload(row, payload) {
  if (!(await stat(row.source))?.isFile()) throw Error(row.key + ' 已发生变化');
  await copyFile(row.source, payload, constants.COPYFILE_EXCL);
  if (await sha256(payload) !== row.hash) throw Error(row.key + ' 已发生变化');
}

export async function withVerifiedPayload(row, send) {
  const temporary = await mkdtemp(path.join(tmpdir(), 'cooltv-send-'));
  const payload = path.join(temporary, 'payload');
  try {
    await copyVerifiedPayload(row, payload);
    return await send(payload);
  } finally {
    try { await rm(payload, { force: true }); }
    finally { await rmdir(temporary); }
  }
}

function quoted(absolute) {
  const id = absolute.split('/')[4];
  const configured = id === process.env.COOLTV_APPLICATION_ID && id?.length <= 200 &&
    /^[A-Za-z][A-Za-z0-9_]*(?:[.][A-Za-z][A-Za-z0-9_]*)+$/.test(id);
  if ((!configured && ![release, release+'.debug'].includes(id)) ||
      !/^\/sdcard\/Android\/data\/[A-Za-z0-9_.]+\/files(?:\/inbox(?:\/[A-Za-z0-9._-]+)*)?$/.test(absolute)
      || absolute.split('/').some(part => part === '.' || part === '..')) throw Error('内部目标路径无效');
  return "'" + absolute + "'";
}

export async function sendLibrary(plan, options, adb = runAdb) {
  if (options.dryRun) return false;
  if (![release, release + '.debug'].includes(options.app)) throw Error('不支持该应用包名');
  const parent = '/sdcard/Android/data/' + options.app + '/files';
  const inbox = parent + '/inbox';
  const lock = inbox + '/.cooltv-send.lock';
  const token = randomBytes(12).toString('hex');
  const shell = script => adb(options, ['shell', script]);
  const remote = key => inbox + '/' + key;
  const expected = new Map(plan.files.map(file => [remote(file.key), file.hash]));
  const directories = new Set();
  for (const relative of plan.directories) {
    const parts = relative.split('/');
    for (let i = 1; i <= parts.length; i++) directories.add(remote(parts.slice(0, i).join('/')));
  }
  async function digest(deviceFile) {
    const file = quoted(deviceFile);
    const output = await shell('test ! -L ' + file + ' && test -f ' + file + ' && sha256sum ' + file);
    const match = /^([a-f0-9]{64})[ \t]/i.exec(output);
    if (!match) throw Error('电视返回了无效的文件校验结果');
    return match[1].toLowerCase();
  }
  async function inventory(ownedLock = false) {
    const root = quoted(inbox);
    const files = quoted(parent);
    const output = await shell('test ! -L ' + files + ' && test ! -L ' + root +
      ' && if test -e ' + root + '; then test -d ' + root + ' && find ' + root + ' -mindepth 1 -print; fi');
    const paths = output.split(/\r?\n/).filter(Boolean).filter(file => !ownedLock || file !== lock);
    if (new Set(paths).size !== paths.length || paths.some(file => !expected.has(file) && !directories.has(file))) {
      throw Error(occupied);
    }
    const existing = paths.filter(file => expected.has(file));
    if (existing.length && existing.length !== expected.size) throw Error(occupied);
    if (existing.length) {
      for (const file of existing) if (await digest(file) !== expected.get(file)) throw Error(occupied);
      return true;
    }
    for (const dir of paths) {
      const file = quoted(dir);
      await shell('test ! -L ' + file + ' && test -d ' + file);
    }
    return false;
  }
  const installed = await shell('pm path ' + options.app);
  if (!/^package:/m.test(installed)) throw Error('此设备当前用户没有安装指定的 CoolTV');
  if (await inventory()) return true;
  const owned = quoted(lock);
  await shell('mkdir -p ' + quoted(inbox) + " && (set -C; printf '%s\\n' '" + token + "' > " + owned + ')');
  let temporary, failure;
  try {
    if (await inventory(true)) return true;
    for (const relative of plan.directories) await shell('mkdir -p ' + quoted(remote(relative)));
    temporary = await mkdtemp(path.join(tmpdir(), 'cooltv-send-'));
    for (const row of plan.files) {
      const from = path.join(temporary, 'payload');
      const to = remote(row.key);
      const part = path.posix.join(path.posix.dirname(to), '.cooltv-send-' + token + '.part');
      let attempted = false, fileFailure;
      try {
        await copyVerifiedPayload(row, from);
        await shell('test ! -e ' + quoted(part) + ' && test ! -L ' + quoted(part));
        attempted = true;
        await adb(options, ['push', from, part]);
        if (await digest(part) !== row.hash) throw Error(row.key + ' 传输校验失败');
        const target = quoted(to);
        await shell('test ! -e ' + target + ' && test ! -L ' + target + ' && (set -C; cat ' + quoted(part) + ' > ' + target + ')');
        if (await digest(to) !== row.hash) throw Error(row.key + ' 写入校验失败');
      } catch (error) {
        fileFailure = error;
        throw error;
      } finally {
        await rm(from, { force: true });
        if (attempted) {
          try { await shell('rm -f ' + quoted(part)); }
          catch (error) { if (!fileFailure) throw error; }
        }
      }
    }
    return false;
  } catch (error) {
    failure = error;
    throw error;
  } finally {
    try {
      if (temporary) await rmdir(temporary);
    } finally {
      try { await shell('test "$(cat ' + owned + ')" = ' + "'" + token + "' && rm -f " + owned); }
      catch (error) { if (!failure) throw Error('未能清理电视 inbox 中的传输锁，请检查传输结果'); }
    }
  }
}

async function main(args) {
  try {
    const options = optionsFor(args);
    if (options.help) {
      console.log(usage);
      return;
    }
    const plan = await planLibrary(options.root, { includeIcons: false });
    if (options.dryRun) {
      console.log('仅检查发送计划  ' + plan.files.length + ' 个文件');
      for (const { key, bytes } of plan.files) console.log(key + '  ' + bytes + ' 字节');
      return;
    }
    const unchanged = await sendLibrary(plan, options);
    console.log(unchanged ? '同一批图库已在电视 inbox，文件校验通过。' : '已发送并校验 ' + plan.files.length + ' 个文件。');
    console.log(nextStep);
  } catch (error) {
    console.error(error.code ? '读写失败（' + error.code + '）' : error.message);
    console.error(usage);
    process.exitCode = 1;
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) await main(process.argv.slice(2));
