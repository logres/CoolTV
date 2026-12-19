import { createHash, randomBytes } from 'node:crypto';
import { setTimeout as sleep } from 'node:timers/promises';
import path from 'node:path';
import library from './core/library.cjs';
import { parseArgs } from 'node:util';
import { deviceOptions, planTv, runAdb, withVerifiedPayload } from './send-library.mjs';

const receiver = 'com.gathin.tvhome.WallpaperPairReceiver';
const tokenPattern = /^[a-f0-9]{32}$/;
function validIconId(id, remoteOnly = false) {
  if (!remoteOnly && (['builtin', 'original'].includes(id) || /^https@[a-f0-9]{64}$/.test(id))) return true;
  const [base, name, ...more] = id.split(':');
  return (base === 'local' && !remoteOnly || /^oss(?:@[0-9a-f]{64})?$/.test(base)) &&
    !more.length && (name === undefined || library.validLibraryName(name));
}

function kitName(arg) {
  const base = path.basename(path.resolve(arg)).replace(/\.(?:cooltv|coolicons)$/i, '');
  if (library.validLibraryName(base)) return base;
  const stem = base.replace(/[^A-Za-z0-9一-鿿 _-]/gu, ' ').replace(/^[ _-]+/u, '').trim().slice(0, 22);
  return (stem || '导入') + '-' + createHash('sha256').update(base).digest('hex').slice(0, 8);
}

const sources = new Set(['local', 'oss', 'https']);
const writes = new Set(['cleanup', 'icons', 'open', 'push', 'refresh', 'oss', 'use', 'preset', 'subscribe', 'unsubscribe']);
const commands = new Set(['devices', 'storage', 'status', 'dock', 'list', 'result', ...writes]);
const arity = new Map([['cleanup', 1], ['oss', 1], ['push', 1], ['subscribe', 1], ['unsubscribe', 1], ['use', 1], ['preset', 1], ['result', 1]]);
const inProgress = new Set(['queued', 'running']);

const help = `用法
  node tools/cooltv.mjs tv devices [--json]
  node tools/cooltv.mjs tv open --serial <序列号> [--apply]    在前台打开桌面
  node tools/cooltv.mjs tv storage --serial <序列号> [--json]
  node tools/cooltv.mjs tv cleanup <清单摘要> --serial <序列号> [--apply]
  node tools/cooltv.mjs tv status|dock|list --serial <序列号> [--json]
  node tools/cooltv.mjs tv icons [--app <应用包名>] --serial <序列号> [--json]
  node tools/cooltv.mjs tv icons --source <图标库 ID> --serial <序列号> [--apply]
  node tools/cooltv.mjs tv push <图库目录、.cooltv 或 .coolicons> [--name <名称>] --serial <序列号> [--apply] [--timeout <秒>] [--token <令牌>]
  node tools/cooltv.mjs tv subscribe <https://站点/目录/> [--source oss] --serial <序列号> [--apply] [--timeout <秒>] [--token <令牌>]
  node tools/cooltv.mjs tv subscribe <https://站点/pixel.coolicons> --icons [--source oss] --serial <序列号> [--apply]
  node tools/cooltv.mjs tv unsubscribe icons --scope <来源编号> --serial <序列号> [--apply]    停止单套图标订阅并保留本地副本
  node tools/cooltv.mjs tv unsubscribe https [--scope <来源编号>] --serial <序列号> [--apply]    保留缓存，OSS 不受影响
  node tools/cooltv.mjs tv oss <icons|wallpapers> --mode <once|sync|pause> --serial <序列号> [--library <图标库 ID>] [--replace] [--apply]
  node tools/cooltv.mjs tv oss icons --mode update [--library <图标库 ID>] --serial <序列号> [--apply]
  node tools/cooltv.mjs tv refresh [--source https|oss] --serial <序列号> [--apply] [--timeout <秒>] [--token <令牌>]
  node tools/cooltv.mjs tv use <作品 ID> [--variant <版本 ID>] [--source local|oss|https] [--scope <来源编号>] --serial <序列号> [--apply]
  node tools/cooltv.mjs tv preset <1–5> --serial <序列号> [--apply]
  node tools/cooltv.mjs tv result <令牌> --serial <序列号> [--json]

所有命令支持 --json、--adb <程序>、--adb-server-port <端口> 和 --package <包名>。
写入命令默认预演，长任务等待时间默认为 120 秒。
`;

function requireValue(condition, message) {
  if (!condition) throw Error(message);
}

export function subscriptionUrl(value, icons = false) {
  const fail = () => { throw Error(icons ? '请使用无账号、参数或片段的 HTTPS .coolicons 或 .json 图标链接' :
    '请使用不含账号、参数或片段的 HTTPS 静态目录或清单地址'); };
  if (typeof value !== 'string' || value.length > 600 ||
      !/^https:\/\/[a-zA-Z0-9.-]+(?::[0-9]{1,5})?(?:\/[a-zA-Z0-9./_~-]*)?$/i.test(value) ||
      value.slice(8).includes('//') || value.split('/').some(part => part === '..' || part === '.')) fail();
  let parsed;
  try { parsed = new URL(value); } catch { fail(); }
  if (parsed.port === '0' || !parsed.hostname || parsed.hostname.split('.').some(label =>
      !/^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/i.test(label))) fail();
  if (icons && !/[.](?:coolicons|json)$/.test(parsed.pathname)) fail();
  if (!icons && !parsed.pathname.endsWith('.json')) parsed.pathname += (parsed.pathname.endsWith('/') ? '' : '/') + 'index.json';
  if (parsed.href.length > 600) fail();
  return parsed.href;
}

function optionsFor(argv) {
  const definitions = { icons: { type: 'boolean' }, replace: { type: 'boolean' }, mode: { type: 'string' }, help: { type: 'boolean', short: 'h' }, apply: { type: 'boolean' }, json: { type: 'boolean' } };
  for (const name of ['serial', 'adb', 'adb-server-port', 'package', 'app', 'timeout', 'token', 'variant', 'source', 'scope', 'name', 'library']) {
    definitions[name] = { type: 'string' };
  }
  const { values, positionals, tokens } = parseArgs({ args: argv, options: definitions, allowPositionals: true, tokens: true });
  if (values.help || argv.length === 0) return { help: true };
  const supplied = new Set();
  for (const token of tokens) {
    if (token.kind !== 'option') continue;
    requireValue(!supplied.has(token.name), `请只指定一次 --${token.name}`);
    supplied.add(token.name);
  }
  const [command, arg] = positionals;
  requireValue(commands.has(command), '未知电视命令。运行 tv --help 查看用法');
  requireValue(positionals.length === 1 + (arity.get(command) ?? 0), `${command} 参数数量不正确`);
  requireValue(command === 'devices' ? values.serial === undefined : values.serial !== undefined,
    command === 'devices' ? 'devices 会列出所有设备，无需指定 --serial' : '必须使用 --serial 指定电视');
  requireValue(!values.apply || writes.has(command), '--apply 仅用于写操作');
  requireValue(!values.icons || command === 'subscribe', '--icons 仅用于 subscribe');
  requireValue(command === 'oss' || values.mode === undefined, '--mode 仅用于 oss');
  requireValue(!values.replace || (command === 'oss' && arg === 'icons' && values.mode === 'once'),
    '--replace 仅在明确替换本地图标包时与 oss icons --mode once 一同使用');
  requireValue(command === 'use' || values.variant === undefined, '--variant 仅用于 use');
  requireValue(['use','unsubscribe'].includes(command) || values.scope === undefined, '--scope 仅用于 use 或 unsubscribe');
  requireValue(values.name === undefined || command === 'push' && library.validLibraryName(values.name),
    '请给 push 指定 1 到 32 个字的名称，可用中文、字母、数字、空格、下划线和短横线');
  requireValue(values.library === undefined || command === 'oss' && arg === 'icons' &&
    ['update','once'].includes(values.mode) && validIconId(values.library,true), '--library 请指定 OSS 图标库 ID，用于 update 或 once');
  requireValue(command === 'icons' || values.app === undefined, '--app 仅用于 icons');
  requireValue(command === 'use' || command === 'icons' || values.source === undefined ||
    (command === 'subscribe' && values.source === 'oss') || (command === 'refresh' && ['https','oss'].includes(values.source)), '--source 仅用于 icons、use、subscribe 和 refresh');
  requireValue(values.scope === undefined || /^[a-f0-9]{64}$/.test(values.scope), '来源编号无效');
  const task = ['push','refresh','subscribe','oss'].includes(command) || (command === 'unsubscribe' && arg === 'icons');
  requireValue(values.token === undefined || task, '--token 仅用于恢复异步任务');
  requireValue(values.timeout === undefined || task || command === 'result', '--timeout 仅用于异步任务或 result');
  const timeout = values.timeout ?? '120';
  requireValue(/^\d{1,4}$/.test(timeout) && Number(timeout) >= 1 && Number(timeout) <= 3600, '--timeout 须为 1 至 3600 秒');
  const token = command === 'result' ? arg : values.token;
  requireValue(token === undefined || tokenPattern.test(token), '任务令牌须为 32 位小写十六进制字符');
  let request;
  if (command === 'cleanup') {
    requireValue(/^[0-9a-f]{64}$/.test(arg), '请先运行 tv storage 核对清单摘要');
    request = { op: 'cleanup', fingerprint: arg };
  } else if (command === 'icons') {
    const { app, source } = values;
    requireValue(app === undefined || (app.length <= 200 && /^[A-Za-z][A-Za-z0-9_]*(?:[.][A-Za-z][A-Za-z0-9_]*)+$/.test(app)), '应用包名无效');
    requireValue(!app || source === undefined, '每次只用一套图标库，--app 仅供查询');
    requireValue(source === undefined || validIconId(source), '请从 tv icons 复制图标库 ID');
    requireValue(!values.apply || source !== undefined, '查询图标时无需 --apply');
    request = { op: source ? 'setIcons' : 'icons', app, source };
  } else if (command === 'use') {
    const text = value => typeof value === 'string' && value === value.trim() && !/[\x00-\x1f\x7f\\]/u.test(value);
    const segment = value => text(value) && value.length > 0 && value.length <= 200 && !value.includes('/') && value !== '.' && value !== '..';
    const id = /^[a-z0-9][a-z0-9_-]{0,79}$/.test(arg) ||
      (text(arg) && arg.length <= 600 && arg.startsWith('flat/') && arg.slice(5).split('/').every(segment));
    requireValue(id, '作品 ID 无效，请从 tv list 复制');
    requireValue(values.variant === undefined || segment(values.variant), '版本 ID 无效，请从 tv list 复制');
    requireValue(values.source === undefined || sources.has(values.source), '--source 须为 local、oss 或 https');
    request = { op: 'use', id: arg, variant: values.variant, source: values.source };
    if (values.scope) request.scope = values.scope;
  } else if (command === 'oss') {
    requireValue((arg === 'icons' && values.mode === 'update') || ['icons','wallpapers'].includes(arg) && ['once','sync','pause'].includes(values.mode),
      '图标库可用 update，图标库与壁纸均可用 once、sync 或 pause');
    request = { op: 'oss', source: arg + '-' + (values.replace ? 'replace' : values.mode) };
    if (values.library) request.library = values.library;
  } else if (command === 'push') {
    request = { op: 'import', name: values.name ?? kitName(arg) };
  } else if (command === 'subscribe') {
    request = { op: values.icons ? 'subscribeIcons' : 'subscribe', url: subscriptionUrl(arg, values.icons) };
    if (values.source) request.source = values.source;
  } else if (command === 'unsubscribe') {
    requireValue(['https', 'icons'].includes(arg), '请用 unsubscribe https 停止壁纸订阅，或 unsubscribe icons 停止图标订阅');
    if (arg === 'icons') requireValue(values.scope, '请通过 --scope 指定 tv icons 列出的来源编号');
    request = arg === 'icons' ? { op: 'stopIcons' } : { op: 'unsubscribe', source: 'https' };
    if (values.scope) request.scope = values.scope;
  } else if (command === 'refresh') {
    request = { op: 'refresh' };
    if (values.source) request.source = values.source;
  } else if (command === 'preset') {
    requireValue(/^[1-5]$/.test(arg), '预设编号须为 1 至 5');
    request = { op: 'preset', number: Number(arg) };
  }
  return { ...deviceOptions(values, command === 'devices'), command, arg, request, token, explicitName: values.name !== undefined,
    apply: Boolean(values.apply), json: Boolean(values.json), timeout: Number(timeout) };
}

function readFrame(output) {
  const rows = [...output.matchAll(/^Broadcast completed:.*?\bdata="COOLTV1_([A-Za-z0-9_-]{1,262144})"(?:,|\s|$)/gm)];
  requireValue(rows.length === 1, '电视未返回兼容的 CoolTV Agent v1 回执，请检查连接与电视端版本');
  const encoded = rows[0][1];
  let result;
  try {
    const bytes = Buffer.from(encoded, 'base64url');
    if (bytes.toString('base64url') !== encoded) throw Error('Invalid Base64url');
    result = JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(bytes));
  } catch { throw Error('电视返回的 Agent 回执格式无效'); }
  requireValue(result && typeof result === 'object' && !Array.isArray(result) && typeof result.ok === 'boolean',
    '电视返回的 Agent 回执格式无效');
  return result;
}

async function broadcast(options, request, adb, timeoutMs = 30_000) {
  const encoded = Buffer.from(JSON.stringify(request), 'utf8').toString('base64url');
  const command = `am broadcast --user current --include-stopped-packages -n ${options.app}/${receiver} --es command agent-v1 --es request ${encoded}`;
  const output = await adb({ ...options, timeoutMs }, ['shell', command]);
  return readFrame(output);
}

function requireOk(response) {
  if (response.ok) return response;
  const message = typeof response.error === 'string' ? response.error.replace(/[\x00-\x1f\x7f]/gu, ' ').slice(0, 300).trim() : '';
  throw Error(message || '电视拒绝了此操作');
}

function count(value) { return Number.isSafeInteger(value) && value >= 0; }

async function status(options, adb) {
  const reply = requireOk(await broadcast(options, { op: 'status' }, adb));
  requireValue(typeof reply.paired === 'boolean' && typeof reply.busy === 'boolean' && count(reply.works) && count(reply.versions),
    '电视返回的状态字段无效');
  return reply;
}

async function openDesktop(options, adb) {
  const component = options.app + '/com.gathin.tvhome.MainActivity';
  if (!options.apply) return { mode: 'dry-run', serial: options.serial, request: { op: 'open', component } };
  const output = await adb({ ...options, timeoutMs: 30_000 }, ['shell', 'am start -W --user current -n ' + component]);
  requireValue(/^Status:\s*ok\s*$/m.test(output) && !/^Error:/m.test(output), '无法打开 CoolTV，请核对安装包和系统限制');
  return { ok: true, serial: options.serial, component };
}

// A newly installed app may remain in Android's NEVER standby bucket. Do not
// change that policy or steal focus. Report a separate, explicit launch action.
async function isUnlaunched(options, adb, time) {
  try {
    const text = await adb({ ...options, timeoutMs: Math.min(4000, time) },
      ['shell', 'am get-standby-bucket --user current ' + options.app]);
    return text.trim() === '50';
  } catch {
    return false; // Old or vendor builds may not expose standby buckets.
  }
}

async function list(options, adb) {
  const items = [];
  const seen = new Set();
  let total;
  do {
    const page = requireOk(await broadcast(options, { op: 'list', offset: items.length, limit: 20 }, adb));
    requireValue(count(page.total) && page.total <= 2000 && Array.isArray(page.items) && page.items.length <= 20 &&
      page.items.length + items.length <= page.total && (page.items.length > 0 || items.length === page.total),
    '电视返回的列表分页数据无效');
    requireValue(total === undefined || total === page.total, '电视图库在分页期间发生变化，请重新读取');
    total = page.total;
    for (const item of page.items) {
      requireValue(item && typeof item.id === 'string' && typeof item.variant === 'string' && sources.has(item.source) &&
        typeof item.title === 'string' && typeof item.label === 'string' && typeof item.preferred === 'boolean' &&
        typeof item.video === 'boolean' && count(item.width) && count(item.height), '电视返回的作品或版本字段无效');
      if (item.scope != null) requireValue(/^[a-f0-9]{64}$/.test(item.scope), '电视返回的来源编号无效');
      const key = JSON.stringify([item.source, item.scope, item.id, item.variant]);
      requireValue(!seen.has(key), '电视在分页中返回重复版本，请重新读取');
      seen.add(key);
      items.push(item);
    }
  } while (items.length < total);
  return { ok: true, items, total };
}

async function devices(options, adb) {
  const output = await adb(options, ['devices', '-l']);
  requireValue(/^List of devices attached\s*$/m.test(output), 'ADB 未返回有效的设备列表');
  const items = [];
  for (const line of output.split(/\r?\n/)) {
    const match = /^(\S+)\s+(device|offline|unauthorized|recovery|rescue|sideload|bootloader|host|connecting|authorizing|no permissions)(?:\s+(.*))?$/u.exec(line);
    if (!match) continue;
    const details = {};
    for (const field of ['product', 'model', 'device', 'transport_id']) {
      const value = new RegExp(`(?:^|\\s)${field}:(\\S+)`).exec(match[3] ?? '')?.[1];
      if (value) details[field] = value;
    }
    items.push({ serial: match[1], state: match[2], ...details });
  }
  return { ok: true, devices: items };
}

function task(response, token) {
  requireOk(response);
  requireValue(response.token === token && (inProgress.has(response.state) || response.state === 'done') &&
    ['added', 'updated', 'reused', 'skipped'].every(key => response[key] === undefined || count(response[key])),
  '电视返回的任务状态、计数或令牌无效');
  return response;
}

async function taskResult(options, token, adb, timeoutMs, optional = false) {
  const response = await broadcast(options, { op: 'result', token }, adb, timeoutMs);
  if (optional && !response.ok && response.error === '任务不存在') return null;
  return task(response, token);
}

async function waitTask(options, first, token, adb, delay) {
  const deadline = performance.now() + options.timeout * 1000;
  let latest = task(first, token);
  let queued = 0;
  while (inProgress.has(latest.state)) {
    const remaining = Math.floor(deadline - performance.now());
    requireValue(remaining > 0, '等待电视任务超时，可以继续查询任务状态');
    await delay(Math.min(750, remaining));
    const callTime = Math.floor(deadline - performance.now());
    requireValue(callTime > 0, '等待电视任务超时，可以继续查询任务状态');
    latest = await taskResult(options, token, adb, Math.min(callTime, 30_000));
    if (latest.state === 'queued' && ++queued === 3 && await isUnlaunched(options, adb, callTime)) {
      const error = Error('系统尚未允许首次后台任务。请运行 tv open --serial ' + options.serial +
        ' --apply 打开桌面，再用同一令牌重试');
      error.next = 'open';
      throw error;
    }
  }
  return latest;
}

function transfer(plan, options, token, adb) {
  const base = '/sdcard/Android/data';
  const appDir = `${base}/${options.app}`;
  const filesDir = `${appDir}/files`;
  const inbox = `${filesDir}/.cooltv-inbox`;
  const root = `${inbox}/${token}`;
  const spool = `${inbox}/.transfer-${token}-${randomBytes(16).toString('hex')}`;
  const partial = `${spool}/payload.part`;
  const folderKeys = ['tv', 'tv/live', ...plan.directories.filter(key => key !== 'tv/live')];
  if (folderKeys.length > 2) folderKeys.splice(2, 0, 'tv/live/works');
  const directories = new Set(folderKeys.map(key => root + '/' + key));
  const expected = new Map(plan.files.map(row => [root + '/' + row.key, row]));
  const knownDirs = new Set(['/sdcard/Android', base, appDir, filesDir, inbox, root, spool, ...directories]);
  const quote = file => {
    requireValue((knownDirs.has(file) || expected.has(file) || file === partial) && /^\/[A-Za-z0-9_./-]+$/.test(file) &&
      !file.split('/').some(part => part === '.' || part === '..'), '内部 ADB 路径无效');
    return "'" + file + "'";
  };
  const shell = (script, timeoutMs = 30_000) => adb({ ...options, timeoutMs }, ['shell', script]);
  const dirChecks = dir => [...knownDirs].filter(candidate => candidate === dir || dir.startsWith(candidate + '/'))
    .map(candidate => `test ! -L ${quote(candidate)} && test -d ${quote(candidate)}`).join(' && ');
  const absent = file => `test ! -e ${quote(file)} && test ! -L ${quote(file)}`;
  const parentOf = file => file.slice(0, file.lastIndexOf('/'));
  const ensureDir = dir => `${dirChecks(parentOf(dir))} && test ! -L ${quote(dir)} && ` +
    `(test -d ${quote(dir)} || (${absent(dir)} && mkdir ${quote(dir)}))`;
  const remoteHash = file => `sha256sum ${quote(file)} | cut -d ' ' -f 1`;
  const verifyExpression = file => `test ! -L ${quote(file)} && test -f ${quote(file)} && test "$(${remoteHash(file)})" = '${expected.get(file).hash}'`;

  async function inventory() {
    const descend = [appDir, filesDir, inbox, root].reduceRight((script, dir) =>
      `test ! -L ${quote(dir)} && if test -e ${quote(dir)}; then test -d ${quote(dir)} && ${script}; else printf '0\\000'; fi`,
    `printf '1\\000' && find ${quote(root)} -mindepth 1 -print0`);
    const output = await shell(`${dirChecks(base)} && ${descend}`);
    const [state, ...paths] = output.split('\0');
    requireValue(paths.pop() === '' && (state === '1' || (state === '0' && paths.length === 0)), '电视返回的传输目录清单无效');
    requireValue(new Set(paths).size === paths.length && paths.every(file => directories.has(file) || expected.has(file)),
      '电视令牌目录含有非预期文件，已停止');
    const checks = paths.filter(file => directories.has(file)).map(file => `test ! -L ${quote(file)} && test -d ${quote(file)}`);
    for (let offset = 0; offset < checks.length; offset += 24) await shell(checks.slice(offset, offset + 24).join(' && '));
    return { exists: state === '1', paths: new Set(paths) };
  }

  async function inspectHash(file) {
    const result = await shell(`${dirChecks(parentOf(file))} && test ! -L ${quote(file)} && test -f ${quote(file)} && ${remoteHash(file)}`, 180_000);
    requireValue(result.trim() === expected.get(file).hash, '电视文件 SHA-256 不匹配 ' + expected.get(file).key);
  }

  async function sendFiles(files) {
    if (!files.length) return;
    await shell(`${dirChecks(inbox)} && ${absent(spool)} && mkdir ${quote(spool)}`);
    const ordinaryPartial = `test ! -L ${quote(partial)} && test -f ${quote(partial)}`;
    const removePartial = `${dirChecks(spool)} && test ! -L ${quote(partial)} && ` +
      `if test -e ${quote(partial)}; then test -f ${quote(partial)} && rm ${quote(partial)}; fi`;
    let failure;
    try {
      for (const [file, row] of files) {
        try {
          await withVerifiedPayload(row, async payload => {
            await shell(`${dirChecks(spool)} && ${absent(partial)}`);
            await adb(options, ['push', payload, partial]);
          });
          const target = quote(file);
          const safe = `${dirChecks(parentOf(file))} && ${dirChecks(spool)} && ${absent(file)} && ${ordinaryPartial}`;
          const published = await shell(`${safe} && if test "$(${remoteHash(partial)})" != '${row.hash}'; then printf 'HASH_MISMATCH\\n'; ` +
            `elif mv -nT ${quote(partial)} ${target}; then ${absent(partial)}; ` +
            `else ${safe} && (set -C; cat ${quote(partial)} > ${target}); fi`, 180_000);
          requireValue(published.trim() === '', '传输暂存文件 SHA-256 不匹配');
          await inspectHash(file);
          await shell(removePartial);
        } catch (error) {
          throw Error(`${row.key} ${error.message}`, { cause: error });
        }
      }
    } catch (error) {
      failure = error;
      throw error;
    } finally {
      try { await shell(`${removePartial} && ${dirChecks(spool)} && rmdir ${quote(spool)}`); }
      catch (error) {
        if (!failure) throw Error('未能清理本次专属传输暂存目录', { cause: error });
      }
    }
  }

  return {
    async send(resume) {
      const current = await inventory();
      requireValue(!current.exists || resume, '随机令牌冲突，请重新预演并生成新的任务令牌');
      // Verify every existing payload before modifying any of the tree.
      for (const file of expected.keys()) if (current.paths.has(file)) await inspectHash(file);
      if (!current.exists) {
        await shell([appDir, filesDir, inbox].map(ensureDir).join(' && ') +
          ` && ${dirChecks(inbox)} && ${absent(root)} && mkdir ${quote(root)}`);
      }
      for (const dir of directories) {
        if (current.paths.has(dir)) continue;
        await shell(`${dirChecks(parentOf(dir))} && ${absent(dir)} && mkdir ${quote(dir)}`);
      }
      await sendFiles([...expected].filter(([file]) => !current.paths.has(file)));
      const final = await inventory();
      requireValue(final.exists && final.paths.size === directories.size + expected.size, '电视上的传输目录不完整');
      for (const file of expected.keys()) await inspectHash(file);
    },
    async clean() {
      const current = await inventory();
      if (!current.exists) return;
      for (const file of expected.keys()) if (current.paths.has(file)) await inspectHash(file);
      for (const file of expected.keys()) {
        if (!current.paths.has(file)) continue;
        await shell(`${dirChecks(parentOf(file))} && ${verifyExpression(file)} && rm ${quote(file)}`, 180_000);
      }
      for (const dir of [...directories].reverse()) {
        if (current.paths.has(dir)) await shell(`${dirChecks(dir)} && rmdir ${quote(dir)}`);
      }
      await shell(`${dirChecks(root)} && rmdir ${quote(root)}`);
      requireValue(!(await inventory()).exists, '传输目录仍然存在');
    },
  };
}

function display(options, data) {
  if (options.json) { console.log(JSON.stringify(data, null, 2)); return; }
  if (data.mode === 'dry-run') {
    console.log(`预演 ${options.command}，电视 ${options.serial}。执行时请加 --apply。`);
    if (data.request) console.log(JSON.stringify(data.request));
    for (const row of data.files ?? []) console.log(`${row.key}  ${row.bytes} 字节`);
    return;
  }
  if (options.command === 'devices') {
    if (!data.devices.length) console.log('未找到 ADB 设备');
    for (const item of data.devices) console.log(`${item.serial}  ${item.state}${item.model ? '  ' + item.model : ''}`);
  } else if (options.command === 'storage') {
    console.log('壁纸文件 '+data.mediaBytes+' 字节，缩略图 '+data.thumbnailBytes+' 字节');
    console.log('可清理 '+data.managed.length+' 个退订文件，共 '+data.reclaimable+' 字节');
    console.log('清单摘要 '+data.fingerprint);
  } else if (options.command === 'cleanup') {
    console.log('已释放 '+data.freed+' 字节');
  } else if (options.command === 'dock') {
    const reasons = { pinned: '固定', star: '旧版星标', recent: '最近使用', fallback: '补位' };
    data.slots.forEach((slot, i) => console.log((i+1)+'  '+reasons[slot.reason]+'  '+JSON.stringify(slot.label)+'  '+slot.package));
  } else if (options.command === 'list') {
    for (const item of data.items) console.log(`${item.source}  ${item.id}  ${item.variant}  ${JSON.stringify(item.title)}  ${JSON.stringify(item.label)}`);
    console.log(`共 ${data.total} 个版本`);
  } else if (options.command === 'status') {
    console.log(`配对 ${data.paired ? '已完成' : '未配对'}，任务 ${data.busy ? '运行中' : '空闲'}，作品 ${data.works}，版本 ${data.versions}`);
    if (data.scheduled !== undefined) {
      if (data.paired) console.log('OSS 壁纸 ' + (data.ossWallpapers ? '持续同步' : '手动导入') +
        '，图标 ' + (data.ossIcons ? (data.iconsFailed ? '待重试' : '持续同步') : '已暂停'));
      console.log(data.scheduled ? '后台检查间隔 ' + data.intervalMinutes + ' 分钟' : '无后台任务');
    }
    if (data.httpsFeeds) for (const feed of data.httpsFeeds)
      console.log((feed.oss ? '公开 OSS ' : 'HTTPS 订阅 ') + JSON.stringify(feed.host) + '  ' + feed.scope);
    else if (data.https) console.log('HTTPS 订阅 ' + JSON.stringify(data.httpsHost));
    for (const feed of data.iconSubscriptions ?? [])
      console.log((feed.oss ? '公开 OSS 图标 ' : 'HTTPS 图标 ') + JSON.stringify(feed.name) + '  ' + feed.scope);
    if (data.localIcons !== undefined) console.log('本地图标 ' + data.localIcons + ' 枚');
    if (data.active) console.log('当前选择 ' + JSON.stringify(data.active));
    for (const preset of data.presets ?? []) console.log('预设 ' + preset.number + '  ' + JSON.stringify(preset.name) + '  ' + preset.count + ' 项');
    if (data.last) console.log('最近任务 ' + JSON.stringify(data.last));
  } else {
    console.log(JSON.stringify(data));
  }
}

function checkSkipped(options, data) {
  if (!data.skipped) return;
  const error = `电视跳过 ${data.skipped} 个媒体，请检查导入回执`;
  display(options, { ...data, ok: false, error });
  throw Error(error);
}

export async function runTv(argv, { adb = runAdb, delay = sleep } = {}) {
  const options = optionsFor(argv);
  if (options.help) { console.log(help); return; }
  const { command, serial } = options;
  let data;
  if (command === 'devices') data = await devices(options, adb);
  else if (command === 'open') data = await openDesktop(options, adb);
  else if (command === 'status') data = await status(options, adb);
  else if (command === 'icons') {
    if (!options.apply && options.request.source) data = { mode: 'dry-run', serial, request: options.request };
    else {
      data = requireOk(await broadcast(options,options.request,adb));
      requireValue(Array.isArray(data.available) && typeof data.mode === 'string' && typeof data.selected === 'string' &&
        data.app === options.request.app && (!options.request.source || data.selected === options.request.source),
        '图标回执与目标不符，请用 tv icons 重新查询');
    }
  }
  else if (command === 'dock') {
    data = requireOk(await broadcast(options, { op: 'dock' }, adb));
    requireValue(Array.isArray(data.slots) && data.slots.length <= 4 && data.slots.every(slot =>
      slot && ['pinned','star','recent','fallback'].includes(slot.reason) && typeof slot.label === 'string' &&
      typeof slot.package === 'string' && /^[a-zA-Z0-9_.]+$/.test(slot.package)), '无法读取桌面应用');
  }
  else if (command === 'storage') data = requireOk(await broadcast(options, { op: 'storage' }, adb));
  else if (command === 'list') data = await list(options, adb);
  else if (command === 'result') {
    data = await taskResult(options, options.token, adb, Math.min(options.timeout * 1000, 30_000));
    checkSkipped(options, data);
  }
  else if (command === 'cleanup' || command === 'use' || command === 'preset' || (command === 'unsubscribe' && options.request.op !== 'stopIcons')) {
    data = options.apply ? requireOk(await broadcast(options, options.request, adb)) :
      { mode: 'dry-run', serial, request: options.request };
  } else {
    const plan = command === 'push' ? await planTv(options.arg) : null;
    const job = options.request ?? { op: 'import' };
    const publicFiles = plan?.files.map(({ key, bytes, hash }) => ({ key, bytes, sha256: hash }));
    const fingerprint = publicFiles && createHash('sha256').update(JSON.stringify(
      [...publicFiles].sort((a, b) => a.key < b.key ? -1 : a.key > b.key ? 1 : 0))).digest('hex');
    if (!options.apply) {
      data = { mode: 'dry-run', serial, request: { ...job, token: options.token, fingerprint },
        files: publicFiles, bytes: publicFiles?.reduce((total, row) => total + row.bytes, 0) };
    } else {
      const deviceState = await status(options, adb);
      const connected = job.source === 'https' ? deviceState.https || deviceState.iconFeeds > 0 :
        job.source === 'oss' ? deviceState.paired : deviceState.paired || deviceState.https || deviceState.iconFeeds > 0;
      if (command === 'refresh' && !options.token) requireValue(connected, '电视尚未完成 OSS 配对或没有所选 HTTPS 订阅');
      if (command === 'oss' && !options.token) {
        requireValue(deviceState.paired, '请先在「添加 OSS」中配置访问凭证或用 PairTv 配对');
        requireValue(job.source !== 'icons-once' || deviceState.iconLibraries || !deviceState.localIcons, '已有本地图标包，确认替换后加 --replace');
      }
      if (job.name && !deviceState.iconLibraries) {
        requireValue(!options.explicitName, '命名导入需要 CoolTV 1.7 或更高版本');
        delete job.name;
      }
      if (plan?.single) requireValue(deviceState.packages, '请先升级到 CoolTV 1.2 再发送资源包');
      if (deviceState.busy && deviceState.last?.token && deviceState.last.token !== options.token &&
        inProgress.has(deviceState.last.state)) throw Error('电视正在处理另一批任务，请稍后重试');
      const token = options.token ?? randomBytes(16).toString('hex');
      let submitted = false;
      try {
        const prior = options.token ? await taskResult(options, token, adb, 30_000, true) : null;
        if (command === 'refresh') requireValue(connected || prior, '未配置所选订阅');
        const channel = plan ? transfer(plan, options, token, adb) : null;
        if (channel && !prior) await channel.send(Boolean(options.token));
        submitted = true;
        const reply = await broadcast(options, { ...job, token, fingerprint }, adb);
        data = await waitTask(options, reply, token, adb, delay);
        checkSkipped(options, data);
        if (channel) {
          try { await channel.clean(); }
          catch (error) {
            const message = '电视已完成导入，未能确认传输目录清理。' + error.message;
            display(options, { ...data, ok: false, error: message });
            throw Error(message, { cause: error });
          }
        }
      } catch (error) {
        const hint = submitted ? `可用 tv result ${token} --serial ${serial} 查询` : '核对后用同一令牌和原始参数重试';
        const failure = Error(`${error.message}。任务令牌 ${token}，${hint}。`, { cause: error });
        failure.token = token;
        if (error.next) failure.next = error.next;
        throw failure;
      }
    }
  }
  display(options, data);
  return data;
}
