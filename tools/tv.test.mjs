import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { afterEach, beforeEach, mock, test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { runTv } from './tv.mjs';

const source = fileURLToPath(new URL('../examples/library/', import.meta.url));
const serial = 'fixture-tv';
const options = ['--serial', serial, '--json'];
const token = 'a'.repeat(32);
const app = 'io.github.logres.cooltv';
const parent = `/sdcard/Android/data/${app}/files`;
const inbox = `${parent}/.cooltv-inbox`;
const tokenDir = `${inbox}/${token}`;
const legacyFile = `${parent}/inbox/must-keep`;
const digest = bytes => createHash('sha256').update(bytes).digest('hex');
const status = { ok: true, paired: true, busy: false, works: 4, versions: 5 };
const frame = body => `Broadcasting: Intent { ... }\r\nBroadcast completed: result=0, data="COOLTV1_${Buffer.from(JSON.stringify(body)).toString('base64url')}"\r\n`;

beforeEach(() => { mock.method(console, 'log', () => {}); });
afterEach(() => { mock.restoreAll(); });

function agentCalls(handle) {
  const requests = [];
  return {
    requests,
    async adb(config, args) {
      assert.equal(config.serial, serial);
      assert.equal(config.port, '5037');
      assert.equal(args[0], 'shell');
      assert.match(args[1], /^am broadcast --user current --include-stopped-packages -n io\.github\.logres\.cooltv\/com\.gathin\.tvhome\.WallpaperPairReceiver /);
      const encoded = / --es command agent-v1 --es request ([A-Za-z0-9_-]+)$/.exec(args[1])[1];
      const request = JSON.parse(Buffer.from(encoded, 'base64url').toString());
      requests.push(request);
      const result = await handle(request);
      return typeof result === 'string' ? result : frame(result);
    },
  };
}

test('OSS 单次导入保护本地包，订阅和暂停使用各自的回执', async () => {
  const agent = agentCalls(req => req.op === 'status' ? { ...status, localIcons: 2 } :
    { ok: true, state: 'done', token: req.token });
  const pull = ['oss', 'icons', '--mode', 'once', ...options];
  const dry = await runTv(pull, agent);
  assert.equal(dry.request.source, 'icons-once');
  assert.equal(agent.requests.length, 0);
  await assert.rejects(runTv([...pull,'--apply'], agent), /已有本地图标包/);
  assert.equal(agent.requests.length, 1);
  await runTv([...pull,'--replace','--apply'], agent);
  assert.equal(agent.requests.at(-1).source, 'icons-replace');
  for (const mode of ['sync','pause']) {
    await runTv(['oss','wallpapers','--mode',mode,'--apply',...options], agent);
    assert.equal(agent.requests.at(-1).source, 'wallpapers-' + mode);
  }
  await assert.rejects(runTv(['oss','wallpapers','--mode','once','--replace',...options],agent), /replace/);
});

test('devices 读取本地设备列表，无需选择设备', async () => {
  const result = await runTv(['devices', '--adb-server-port', '15037', '--json'], {
    async adb(config, args) {
      assert.equal(config.serial, undefined);
      assert.equal(config.port, '15037');
      assert.deepEqual(args, ['devices', '-l']);
      return 'List of devices attached\r\nfixture-tv\tdevice model:FixtureTV transport_id:7\r\nold\toffline\r\n';
    },
  });
  assert.deepEqual(result.devices, [{ serial, state: 'device', model: 'FixtureTV', transport_id: '7' }, { serial: 'old', state: 'offline' }]);
});

test('status 核对协议，list 分页收齐版本', async () => {
  const rows = Array.from({ length: 42 }, (_, i) => ({ id: `work-${i}`, variant: 'original', source: 'local',
    title: '电视作品', label: '静态', preferred: true, video: false, width: 1080, height: 1920 }));
  const tv = agentCalls(request => request.op === 'status' ? { ...status, active: { kind: 'preset', number: 1 } } :
    { ok: true, total: rows.length, items: rows.slice(request.offset, request.offset + request.limit) });
  assert.deepEqual((await runTv(['status', ...options], tv)).active, { kind: 'preset', number: 1 });
  const listed = await runTv(['list', '--serial', serial], tv);
  assert.deepEqual(listed.items, rows);
  assert.deepEqual(tv.requests.filter(row => row.op === 'list').map(row => row.offset), [0, 20, 40]);
  const old = agentCalls(() => 'Broadcast completed: result=0, data="READY"\n');
  await assert.rejects(runTv(['status', ...options], old), /Agent v1/);
});

test('写命令预演不会启动 ADB，参数错误会在设备调用前返回', async () => {
  const client = { adb() { assert.fail('unexpected device call'); } };
  const plan = await runTv(['push', source, ...options], client);
  assert.equal(plan.mode, 'dry-run');
  assert.equal(plan.files.length, 6);
  assert.equal(plan.request.name, 'library');
  assert.equal((await runTv(['push',source,'--name','画集',...options],client)).request.name,'画集');
  await assert.rejects(runTv(['push',source,'--name','../bad',...options],client));
  assert.equal(plan.files.some(row => row.key.endsWith('_icons.v1.json')), false);
  assert.ok(plan.files.every(file => file.key.startsWith('tv/live/') && /^[a-f0-9]{64}$/.test(file.sha256)));
  assert.equal((await runTv(['refresh', ...options], client)).request.op, 'refresh');
  assert.equal((await runTv(['preset', '2', ...options], client)).request.number, 2);
  assert.equal((await runTv(['use', 'star-watch', '--variant', 'motion', '--source', 'oss', ...options], client)).request.source, 'oss');
  await assert.rejects(runTv(['status'], client), /--serial/);
  await assert.rejects(runTv(['status', '--serial', 'bad;device'], client), /--serial/);
  await assert.rejects(runTv(['status', '--serial', 'other-tv', ...options], client), /只指定一次 --serial/);
  await assert.rejects(runTv(['push', source, '--token', '../unsafe', ...options], client), /令牌/);
  await assert.rejects(runTv(['refresh', '--timeout', '0', ...options], client), /--timeout/);
  await assert.rejects(runTv(['use', 'work; reboot', ...options], client), /作品 ID/);
  await assert.rejects(runTv(['preset', '6', ...options], client), /预设编号/);
  const target = agentCalls(() => ({ ok: true }));
  await runTv(['use', 'star-watch', '--variant', 'motion', '--source', 'oss', '--apply', ...options], target);
  assert.deepEqual(target.requests, [{ op: 'use', id: 'star-watch', variant: 'motion', source: 'oss' }]);
});

test('one primary library and read-only per-application inspection',async () => {
  const app = 'org.sample.player';
  const client = agentCalls(request => ({ ok:true,mode:'oss:墨线',app:request.app,
    available:['builtin','original','oss:墨线'],selected:'oss:墨线',effective:'original' }));
  const args = ['icons','--source','oss:墨线',...options];
  assert.equal((await runTv(args,client)).mode,'dry-run');
  await assert.rejects(runTv(['icons','--app',app,'--source','builtin',...options],client));
  for (const id of ['mix','auto','follow','oss:../bad']) await assert.rejects(runTv(['icons','--source',id,...options],client));
  const update = await runTv(['oss','icons','--mode','update','--library','oss:墨线',...options],client);
  assert.equal(update.request.library,'oss:墨线');
  assert.equal(client.requests.length,0);
  await runTv([...args,'--apply'],client);
  await runTv(['icons','--app',app,...options],client);
  assert.deepEqual(client.requests,[{op:'setIcons',source:'oss:墨线'},{op:'icons',app}]);
});

test('dock reads only visible positions and their sources', async () => {
  const slots = [{ label: '示例', package: 'org.cool.demo', reason: 'pinned' }];
  const client = agentCalls(() => ({ ok: true, slots }));
  assert.deepEqual((await runTv(['dock', ...options], client)).slots, slots);
  assert.deepEqual(client.requests, [{ op: 'dock' }]);
  await assert.rejects(runTv(['dock', '--apply', ...options], client), /--apply/);
  await assert.rejects(runTv(['dock', ...options], agentCalls(() => ({ ok: true, slots: Array(5).fill(slots[0]) }))), /桌面应用/);
});

test('HTTPS commands scope refresh and stop without changing OSS', async () => {
  const client = { adb() { assert.fail('dry run or validation must not call ADB'); } };
  const plan = await runTv(['subscribe', 'https://SITE.org:443/pictures', ...options], client);
  assert.equal(plan.request.url, 'https://site.org/pictures/index.json');
  assert.equal(plan.request.op, 'subscribe');
  assert.equal(plan.mode, 'dry-run');
  for (const url of ['http://site.org', 'https://user@site.org', 'https://host:0', 'https://site.org/a/../b',
    'https://site.org/a//b','https://site.org/?key=x','https://site.org/%2e/b','https://site.org/#fragment'])
    await assert.rejects(runTv(['subscribe', url, ...options], client), /HTTPS/);
  const scope = '9'.repeat(64);
  assert.equal((await runTv(['use', 'shore', '--source', 'https','--scope',scope, ...options], client)).request.scope,scope);
  assert.equal((await runTv(['refresh','--source','https', ...options], client)).request.source,'https');
  await assert.rejects(runTv(['refresh','--source','local', ...options], client), /source/);
  await assert.rejects(runTv(['unsubscribe','oss', ...options], client), /https/);
  const tv = agentCalls(() => ({ ok: true, paired: true, https: false }));
  await runTv(['unsubscribe', 'https', '--apply', ...options], tv);
  assert.deepEqual(tv.requests,[{ op: 'unsubscribe', source: 'https' }]);
});

test('icon subscriptions use direct files and a scoped asynchronous stop', async () => {
  const client = { adb() { assert.fail('dry run must not call ADB'); } };
  const scope = '3'.repeat(64);
  const url = 'https://site.org/pixel.coolicons';
  const plan = await runTv(['subscribe', url, '--icons', '--source', 'oss', ...options], client);
  assert.equal(plan.request.op, 'subscribeIcons');
  assert.equal(plan.request.url, url);
  assert.equal(plan.request.source, 'oss');
  const id = 'https@' + scope;
  assert.equal((await runTv(['icons', '--source', id, ...options], client)).request.source, id);
  await assert.rejects(runTv(['subscribe','https://site.org/folder/', '--icons', ...options], client), /coolicons/);
  await assert.rejects(runTv(['unsubscribe','icons', ...options], client), /scope/);
  await assert.rejects(runTv(['refresh','--icons', ...options], client), /icons/);
  const tv = deviceFixture();
  const result = await runTv(['unsubscribe','icons','--scope',scope,'--apply','--token',token,...options], tv);
  assert.equal(result.state, 'done');
  assert.deepEqual(tv.requests.find(row => row.op === 'stopIcons'), { op: 'stopIcons', scope, token });
});

test('open requires --apply and targets only CoolTV for the current user', async () => {
  let calls = 0;
  const client = { async adb(config, args) {
    calls++;
    assert.equal(config.serial, serial);
    assert.deepEqual(args, ['shell', 'am start -W --user current -n ' + app + '/com.gathin.tvhome.MainActivity']);
    return 'Starting: Intent\r\nStatus: ok\r\nComplete\r\n';
  } };
  assert.equal((await runTv(['open', ...options], client)).mode, 'dry-run');
  assert.equal(calls, 0);
  assert.equal((await runTv(['open', '--apply', ...options], client)).ok, true);
  assert.equal(calls, 1);
  await assert.rejects(runTv(['open', '--apply', ...options], { adb: async () => 'Error: denied' }), /无法打开/);
});

test('first launch reports a durable token and open hint without forcing the app into foreground', async () => {
  const tv = agentCalls(r => r.op === 'status' ? status : { ok: true, state: 'queued', token });
  const adb = async (config, args) => {
    if (args[1] === 'am get-standby-bucket --user current ' + app) return '50\n';
    return tv.adb(config, args);
  };
  await assert.rejects(runTv(['refresh', '--apply', '--token', token, ...options], { adb, delay: async () => {} }),
    error => error.next === 'open' && error.token === token && /tv open/.test(error.message));
});

function deviceFixture({ conflict = null, skip = 0, corrupt = false, resultError = null, failAtTransmission = 0, loseConnection = false } = {}) {
  const nodes = new Map([[legacyFile, Buffer.from('unmanaged')]]);
  const calls = [];
  const requests = [];
  let job;
  let operation;
  let transmissions = 0;
  const spools = new Set();
  let disconnected = false;
  if (conflict) {
    nodes.set(inbox, null);
    nodes.set(tokenDir, null);
    nodes.set(tokenDir + '/' + conflict, Buffer.from('other'));
  }
  const remoteAgent = agentCalls(request => {
    requests.push(request);
    if (request.op === 'status') return status;
    if (request.op === 'result') {
      if (!job) return { ok: false, error: '任务不存在' };
      if (resultError) return { ok: false, state: 'failed', token, error: resultError };
      if (job.state === 'queued') job = { ok: true, state: 'done', token, skipped: skip, ...(operation === 'import' ? { added: 5 } : {}) };
      return job;
    }
    assert.equal(request.token, token);
    if (operation && operation !== request.op) return { ok: false, error: '该令牌已用于其他操作' };
    operation = request.op;
    job ??= { ok: true, state: 'queued', token };
    return job;
  });
  return {
    nodes, calls, requests, delay: async () => {},
    async adb(config, args) {
      assert.equal(config.serial, serial);
      calls.push(args);
      if (args[0] === 'push') {
        const file = args.at(-1);
        const dir = file.slice(0, file.lastIndexOf('/'));
        assert.ok(spools.has(dir));
        assert.ok(!nodes.has(file));
        if (++transmissions === failAtTransmission) {
          disconnected = loseConnection;
          nodes.set(file, Buffer.from('partial scratch'));
          throw Error('测试传输中断');
        }
        nodes.set(file, corrupt ? Buffer.from('bad transmission') : await readFile(args[1]));
        return '';
      }
      if (args[1].startsWith('am ')) return remoteAgent.adb(config, args);
      const command = args.at(-1);
      const paths = [...command.matchAll(/'(\/sdcard[^']+)'/g)].map(row => row[1]);
      const spoolPattern = new RegExp('^' + inbox.replaceAll('.', '\\.') + `/\\.transfer-${token}-[a-f0-9]{32}(?:/payload\\.part)?$`);
      assert.ok(paths.every(file => [parent, inbox, '/sdcard/Android/data', '/sdcard/Android', `/sdcard/Android/data/${app}`].includes(file) ||
        file === tokenDir || file.startsWith(tokenDir + '/') || spoolPattern.test(file)));
      if (command.includes('find ')) {
        return nodes.has(tokenDir) ? '1\0' + [...nodes.keys()].filter(key => key.startsWith(tokenDir + '/')).map(key => key + '\0').join('') : '0\0';
      }
      if (command.includes('elif mv ')) {
        assert.match(command, /set -C; cat/);
        const [, partial, file] = /mv -nT '([^']+)' '([^']+)'/.exec(command);
        const hash = / != '([a-f0-9]{64})'/.exec(command)[1];
        if (digest(nodes.get(partial)) !== hash) return 'HASH_MISMATCH\n';
        assert.ok(!nodes.has(file));
        nodes.set(file, nodes.get(partial));
        nodes.delete(partial);
        return '';
      }
      const cleanup = /\brm '(\/sdcard[^']+\/payload\.part)'/.exec(command);
      if (cleanup) {
        if (disconnected) {
          disconnected = false;
          throw Error('设备断开，无法清理传输暂存目录');
        }
        nodes.delete(cleanup[1]);
        if (command.includes(' && rmdir ')) nodes.delete(paths.at(-1));
        return '';
      }
      if (command.includes(' && rm ')) {
        assert.doesNotMatch(command, /rm -/);
        assert.equal(job.state, 'done');
        const file = paths.at(-1);
        const hash = / = '([a-f0-9]{64})'/.exec(command)[1];
        assert.equal(digest(nodes.get(file)), hash);
        nodes.delete(file);
        return '';
      }
      if (command.includes(' && rmdir ')) {
        const dir = paths.at(-1);
        assert.ok(![...nodes.keys()].some(file => file.startsWith(dir + '/')));
        nodes.delete(dir);
        return '';
      }
      if (command.includes('sha256sum ')) {
        const file = paths.at(-1);
        return digest(nodes.get(file)) + '\n';
      }
      if (command.includes(' && mkdir ')) {
        if (command.includes('||')) nodes.set(inbox, null);
        const dir = paths.at(-1);
        assert.ok(!nodes.has(dir));
        nodes.set(dir, null);
        if (spoolPattern.test(dir)) spools.add(dir);
      }
      return '';
    },
  };
}

test('push 校验 token 目录和每个文件，只在成功后清理，重复同任务不重传', async () => {
  const tv = deviceFixture();
  const args = ['push', source, '--apply', '--token', token, ...options];
  const result = await runTv(args, tv);
  assert.deepEqual(result, { ok: true, state: 'done', token, skipped: 0, added: 5 });
  const requests = tv.requests.filter(r => r.op === 'import');
  assert.match(requests[0].fingerprint, /^[a-f0-9]{64}$/);
  assert.equal(requests[0].fingerprint, (await runTv(['push', source, ...options], tv)).request.fingerprint);
  const writes = tv.calls.filter(args => args[0] === 'push').length;
  assert.ok(writes >= 5);
  assert.equal(tv.nodes.has(tokenDir), false);
  assert.equal(tv.nodes.has(inbox), true);
  assert.equal(tv.nodes.get(legacyFile).toString(), 'unmanaged');
  assert.deepEqual(await runTv(args, tv), result);
  assert.equal(tv.calls.filter(args => args[0] === 'push').length, writes);
  assert.deepEqual(await runTv(['result', token, ...options], tv), result);
  await assert.rejects(runTv(['refresh', '--apply', '--token', token, ...options], tv), /已用于其他操作/);
});

test('未知条目、摘要不匹配和跳过都以失败报告并保留令牌目录', async () => {
  const args = ['push', source, '--apply', '--token', token, ...options];
  const conflict = deviceFixture({ conflict: 'other-file.txt' });
  await assert.rejects(runTv(args, conflict), new RegExp('非预期文件.*' + token));
  assert.ok(!conflict.calls.some(args => args[0] === 'push'));
  assert.ok(conflict.nodes.has(tokenDir + '/other-file.txt'));
  const corrupt = deviceFixture({ corrupt: true });
  await assert.rejects(runTv(args, corrupt), new RegExp('SHA-256.*' + token));
  assert.ok(corrupt.nodes.has(tokenDir));
  assert.ok(!corrupt.requests.some(request => request.op === 'import'));
  const partial = deviceFixture({ skip: 2 });
  await assert.rejects(runTv(args, partial), new RegExp('跳过 2.*' + token));
  const reply = JSON.parse(console.log.mock.calls.at(-1).arguments[0]);
  assert.equal(reply.ok, false);
  assert.equal(reply.skipped, 2);
  assert.ok(!partial.calls.some(args => args.at(-1).includes(' && rm ' + "'" + tokenDir)));
  assert.ok(partial.nodes.has(tokenDir));
});

test('提交前传输中断后，同令牌重用摘要一致的文件并补齐缺失文件', async () => {
  const tv = deviceFixture({ failAtTransmission: 2, loseConnection: true });
  const args = ['push', source, '--apply', '--token', token, ...options];
  await assert.rejects(runTv(args, tv), new RegExp('测试传输中断.*' + token));
  assert.ok(!tv.requests.some(request => request.op === 'import'));
  const sent = [...tv.nodes].find(([file, bytes]) => file.startsWith(tokenDir + '/') && Buffer.isBuffer(bytes))[0];
  const orphan = [...tv.nodes.keys()].find(file => file.endsWith('/payload.part'));
  assert.ok(orphan);
  const before = tv.calls.length;
  assert.equal((await runTv(args, tv)).state, 'done');
  assert.ok(!tv.calls.slice(before).some(row => row.at(-1).includes('elif mv ') && row.at(-1).includes(`'${sent}'`)));
  assert.ok(!tv.nodes.has(tokenDir));
  assert.ok(tv.nodes.has(orphan));
});

test('不为未配对的刷新分配虚假回执，忙时不开始传输', async () => {
  const noAccount = agentCalls(() => ({ ...status, paired: false }));
  await assert.rejects(runTv(['refresh', '--apply', ...options], noAccount),
    e => !e.token && /未完成 OSS 配对/.test(e.message));
  const occupied = agentCalls(() => ({ ...status, busy: true, last: { token, state: 'running' } }));
  await assert.rejects(runTv(['push', source, '--apply', ...options], occupied), /另一批/);
  assert.deepEqual(occupied.requests, [{ op: 'status' }]);
});

test('超时和电视任务失败保留可查询的令牌', async () => {
  const tv = agentCalls(request => request.op === 'status' ? status : { ok: true, token, state: 'running' });
  await assert.rejects(runTv(['refresh', '--apply', '--timeout', '1', '--token', token, ...options], tv), new RegExp('超时.*' + token));
  assert.ok(tv.requests.some(request => request.op === 'result'));
  const failed = deviceFixture({ resultError: '测试任务失败' });
  await assert.rejects(runTv(['refresh', '--apply', '--token', token, ...options], failed), new RegExp('测试任务失败.*' + token));
});
