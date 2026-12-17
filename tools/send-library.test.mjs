import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdir, mkdtemp, readFile, realpath, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { optionsFor, planLibrary, sendLibrary } from './send-library.mjs';

const png = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jHwsAAAAASUVORK5CYII=', 'base64');
const digest = (data, algorithm = 'sha256') => createHash(algorithm).update(data).digest('hex');
const metadata = { etag: digest(png, 'md5'), sha256: digest(png) };
const serial = 'emulator-5554';
const app = 'io.github.logres.cooltv.debug';
const inbox = '/sdcard/Android/data/' + app + '/files/inbox';

async function fixture(t) {
  const base = await realpath(tmpdir());
  const root = await mkdtemp(path.join(base, 'cooltv-send-test-'));
  t.after(async () => {
    const actual = await realpath(root);
    assert.equal(path.dirname(actual), base);
    assert.match(path.basename(actual), /^cooltv-send-test-[a-z0-9]+$/i);
    await rm(actual, { recursive: true });
  });
  const live = path.join(root, 'tv', 'live');
  const works = path.join(live, 'works');
  const catalog = {
    version: 1, works: {
      'coastal-light': { variants: { original: 'Wallpaper', alt: 'Extra version' },
        preferred: 'original', excludedVariants: ['alt'], metadata: { original: metadata, alt: metadata } },
      archived: { subscribed: false, variants: { original: 'Archived media' }, metadata: { original: metadata } },
    },
  };
  await mkdir(path.join(works, 'coastal-light'), { recursive: true });
  await mkdir(path.join(works, 'archived'), { recursive: true });
  for (const relative of ['coastal-light/original.png', 'coastal-light/alt.png', 'archived/original.png', 'coastal-light/private.png']) {
    await writeFile(path.join(works, relative), png);
  }
  await writeFile(path.join(root, 'private-notes.txt'), 'Mock file outside the library');
  await writeFile(path.join(live, '_catalog.v1.json'), JSON.stringify(catalog));
  await writeFile(path.join(live, '_icons.v1.json'), '{"version":1,"icons":[]}');
  return { root, live, options: optionsFor([root, '--serial', serial, '--package', app, '--adb-server-port', '15037']) };
}

function tvMock() {
  const nodes = new Map();
  const calls = [];
  const lock = inbox + '/.cooltv-send.lock';
  const mkdir = value => {
    for (let current = value; current.startsWith(inbox); current = path.posix.dirname(current)) {
      if (!nodes.has(current)) nodes.set(current, null);
      assert.equal(nodes.get(current), null);
    }
  };
  async function adb(options, args) {
    assert.equal(options.serial, serial);
    assert.equal(options.port, '15037');
    calls.push(args);
    if (args[0] === 'push') {
      assert.equal(args.length, 3);
      assert.equal(nodes.get(path.posix.dirname(args[2])), null, 'Android external storage needs an existing directory');
      assert.match(args[2], /\/\.cooltv-send-[a-f0-9]{24}\.part$/);
      assert.ok(!nodes.has(args[2]), 'Temporary media must never overwrite an existing file');
      nodes.set(args[2], await readFile(args[1]));
      return '';
    }
    assert.equal(args[0], 'shell');
    assert.equal(args.length, 2);
    const command = args[1];
    const paths = [...command.matchAll(/'(\/sdcard[^']+)'/g)].map(match => match[1]);
    assert.ok(paths.every(file => file.startsWith(inbox) || file === path.posix.dirname(inbox)));
    if (command === 'pm path ' + app) return 'package:/data/app/fixture/base.apk\n';
    if (command.includes('find ')) {
      return [...nodes.keys()].filter(file => file.startsWith(inbox + '/')).join('\n');
    }
    if (command.includes('sha256sum ')) {
      const file = paths.at(-1);
      assert.ok(Buffer.isBuffer(nodes.get(file)));
      return digest(nodes.get(file)) + '  ' + file + '\n';
    }
    if (command.startsWith('mkdir -p ')) {
      mkdir(paths[0]);
      if (paths.at(-1) === lock) {
        assert.ok(!nodes.has(lock));
        nodes.set(lock, Buffer.from(/'([a-f0-9]{24})'/u.exec(command)[1] + '\n'));
      }
      return '';
    }
    if (command.startsWith('test ! -e ')) {
      assert.ok(!nodes.has(paths[0]), 'No file may be overwritten');
      if (command.includes('cat ')) {
        assert.ok(command.includes('set -C'), 'Final creation must use noclobber');
        assert.ok(Buffer.isBuffer(nodes.get(paths.at(-2))));
        nodes.set(paths.at(-1), Buffer.from(nodes.get(paths.at(-2))));
      }
      return '';
    }
    if (command.startsWith('test ! -L ')) {
      assert.equal(nodes.get(paths[0]), null);
      return '';
    }
    if (command.startsWith('rm -f ') || command.startsWith('test "$(cat ')) {
      const file = paths.at(-1);
      assert.match(file, /\/\.cooltv-send(?:-[a-f0-9]{24}\.part|\.lock)$/);
      nodes.delete(file);
      return '';
    }
    assert.fail('Unexpected operation: ' + command);
  }
  return { adb, nodes, calls };
}

test('custom application IDs require explicit configuration and an exact safe package', () => {
  const saved = process.env.COOLTV_APPLICATION_ID;
  const parse = value => optionsFor(['sample', '--serial', serial, '--package', value]);
  try {
    process.env.COOLTV_APPLICATION_ID = 'org.example.home';
    assert.equal(parse('org.example.home').app, 'org.example.home');
    assert.equal(optionsFor(['sample', '--serial', serial]).app, 'io.github.logres.cooltv');
    assert.throws(() => parse('org.example.other'), /包名/);
    for (const invalid of ['org..test', 'org.example;id', 'org.a/b', 'x', 'org.' + 'a'.repeat(200)]) {
      process.env.COOLTV_APPLICATION_ID = invalid;
      assert.throws(() => parse(invalid), /包名/);
    }
  } finally {
    if (saved === undefined) delete process.env.COOLTV_APPLICATION_ID;
    else process.env.COOLTV_APPLICATION_ID = saved;
  }
});

test('requires explicit serial and limits the target, package, and server port', () => {
  assert.throws(() => optionsFor(['sample', '--dry-run']), /--serial/);
  assert.throws(() => optionsFor(['sample', '--serial', 'bad;other']), /--serial/);
  assert.throws(() => optionsFor(['sample', '--serial', serial, '--package', app + '.other']), /包名/);
  assert.throws(() => optionsFor(['sample', '--serial', serial, '--adb-server-port', '65536']), /端口/);
  assert.equal(optionsFor(['sample', '--serial', '[::1]:5555']).serial, '[::1]:5555');
});

test('plans only declared subscribed media and the v1 manifests, and dry run never starts ADB', async t => {
  const { root, live } = await fixture(t);
  const plan = await planLibrary(root);
  assert.deepEqual(plan.files.map(file => file.key), [
    'tv/live/works/coastal-light/original.png', 'tv/live/_icons.v1.json', 'tv/live/_catalog.v1.json',
  ]);
  assert.deepEqual(await planLibrary(live), plan);
  const cli = fileURLToPath(new URL('./send-library.mjs', import.meta.url));
  const output = spawnSync(process.execPath,
    [cli, root, '--serial', serial, '--dry-run', '--adb', path.join(root, 'nonexistent-do-not-run.exe')], { encoding: 'utf8' });
  assert.equal(output.status, 0, output.stderr);
  assert.match(output.stdout, /coastal-light\/original\.png/);
  assert.doesNotMatch(output.stdout, /private|alt\.png|archived/);
});

test('creates the remote work directory before sending and verifies identical reruns without writing', async t => {
  const { root, options } = await fixture(t);
  const plan = await planLibrary(root);
  const tv = tvMock();
  assert.equal(await sendLibrary(plan, options, tv.adb), false);
  const remoteFiles = [...tv.nodes.entries()].filter(([, bytes]) => bytes !== null).map(([file]) => file);
  assert.deepEqual(remoteFiles, plan.files.map(file => inbox + '/' + file.key));
  for (const row of plan.files) assert.equal(digest(tv.nodes.get(inbox + '/' + row.key)), row.hash);
  const complete = tv.calls.length;
  assert.equal(await sendLibrary(plan, options, tv.adb), true);
  assert.ok(tv.calls.slice(complete).every(args => args[0] === 'shell' && !/mkdir|cat |rm -f/.test(args[1])));
});

test('other, modified, or partial inbox content is kept without starting a write', async t => {
  const { root, options } = await fixture(t);
  const plan = await planLibrary(root);
  const tv = tvMock();
  tv.nodes.set(inbox + '/existing.txt', Buffer.from('Other library'));
  await assert.rejects(sendLibrary(plan, options, tv.adb), /已经|已有/);
  assert.equal(tv.nodes.get(inbox + '/existing.txt').toString(), 'Other library');
  assert.ok(tv.calls.every(args => args[0] === 'shell' && !/mkdir|cat |rm -f/.test(args[1])));
  tv.nodes.clear();
  tv.nodes.set(inbox + '/tv/live/_icons.v1.json', await readFile(plan.files.find(row => row.key.endsWith('_icons.v1.json')).source));
  await assert.rejects(sendLibrary(plan, options, tv.adb), /未完成/);
  tv.nodes.clear();
  for (const row of plan.files) tv.nodes.set(inbox + '/' + row.key, Buffer.from('Modified content'));
  await assert.rejects(sendLibrary(plan, options, tv.adb), /已经|已有/);
  assert.ok(tv.calls.every(args => args[0] === 'shell' && !/mkdir|cat |rm -f/.test(args[1])));
});

test('a changed source file is rejected before its bytes can reach ADB', async t => {
  const { root, options } = await fixture(t);
  const plan = await planLibrary(root);
  await writeFile(plan.files[0].source, 'Changed bytes after validation');
  const tv = tvMock();
  await assert.rejects(sendLibrary(plan, options, tv.adb), /已发生变化/);
  assert.ok(tv.calls.every(args => args[0] !== 'push'));
  assert.ok([...tv.nodes.values()].every(bytes => bytes === null));
  await assert.rejects(planLibrary(root), /本地图库检查未通过/);
});
