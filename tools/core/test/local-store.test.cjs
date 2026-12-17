'use strict';
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');
const { LocalStore } = require('../local-store.cjs');
const { initializeManifests } = require('../setup.cjs');
const { Aliyun, Library, PREFIX, CATALOG, ICONS, digest } = require('../library.cjs');

async function scratch(t) {
  const dir = await fs.mkdtemp(path.join(os.tmpdir(), 'cooltv-store-'));
  t.after(() => fs.rm(dir, { recursive: true, force: true }));
  return dir;
}

test('initialization preserves existing files and rejects unsafe writes', async t => {
  const dir = await scratch(t), root = path.join(dir, 'library'), tmp = path.join(dir, 'scratch');
  const live = path.join(root, 'tv', 'live');
  await fs.mkdir(live, { recursive: true });
  await fs.writeFile(path.join(live, 'desktop.ini'), 'settings');
  await fs.writeFile(path.join(live, 'Thumbs.db'), 'cache');
  const store = new LocalStore(root);
  assert.deepEqual(await initializeManifests(store, tmp, await store.list()), [CATALOG, ICONS]);
  assert.deepEqual(await initializeManifests(store, tmp, await store.list()), []);
  assert.equal(await fs.readFile(path.join(live, 'desktop.ini'), 'utf8'), 'settings');
  assert.equal(await fs.readFile(path.join(live, 'Thumbs.db'), 'utf8'), 'cache');
  assert.equal((await store.list()).size, 2);
  const source = path.join(dir, 'source.jpg'), data = Buffer.from('synthetic image');
  const key = PREFIX + 'works/demo/original.jpg';
  await fs.writeFile(source, data);
  await store.put(key, source, 'image/jpeg', digest(data));
  await assert.rejects(store.put(key, source, 'image/jpeg', digest(data)), /同名/);
  await assert.rejects(store.put(PREFIX + '../escape.jpg', source, 'image/jpeg', digest(data)), /目录无效/);
  const object = (await store.list()).get(key);
  const copy = path.join(dir, 'copy.jpg');
  await store.download(object, copy);
  assert.deepEqual(await fs.readFile(copy), data);
  await fs.writeFile(path.join(root, ...key.split('/')), 'changed');
  await assert.rejects(store.removeStaged(object), /发生变化/);
  await fs.unlink(path.join(root, ...CATALOG.split('/')));
  await assert.rejects(initializeManifests(store, tmp, await store.list()), /已有文件/);
});

test('local writes verify checksums and preserve original bytes on failure', async t => {
  const dir = await scratch(t), root = path.join(dir, 'library');
  const store = new LocalStore(root);
  await initializeManifests(store, path.join(dir, 'scratch'), await store.list());
  const source = path.join(dir, 'source.jpg'), data = Buffer.from('image bytes');
  const key = PREFIX + 'works/demo/original.jpg';
  await fs.writeFile(source, data);
  await assert.rejects(store.put(key, source, 'image/jpeg', digest('wrong')), /发生变化/);
  assert.equal((await store.list()).has(key), false);
  await store.put(key, source, 'image/jpeg', digest(data));
  await fs.writeFile(source, 'replacement');
  await assert.rejects(store.put(key, source, 'image/jpeg', digest('replacement')), /同名/);
  assert.deepEqual(await fs.readFile(path.join(root, ...key.split('/'))), data);
});

test('separate library instances serialize publication and reject stale revisions', async t => {
  const dir = await scratch(t), root = path.join(dir, 'library');
  const store = new LocalStore(root), other = new LocalStore(root);
  await initializeManifests(store, path.join(dir, 'scratch'), await store.list());
  const source = path.join(dir, 'source.jpg'), data = Buffer.from('synthetic image');
  await fs.writeFile(source, data);
  await store.put(PREFIX + 'works/demo/original.jpg', source, 'image/jpeg', digest(data));
  const first = new Library(store, path.join(dir, 'first'));
  const second = new Library(other, path.join(dir, 'second'));
  const revision = (await first.state()).revision;
  const edit = title => ({ revision, edits: [{ id: 'demo', title }] });
  let release, enter;
  const gate = new Promise(resolve => { enter = resolve; });
  const put = store.put.bind(store);
  store.put = async (...args) => {
    if (args[0] === CATALOG) await new Promise(resolve => {
      release = resolve;
      enter();
    });
    return put(...args);
  };
  const writing = first.publish(edit('First'));
  await Promise.race([gate, writing.then(() => { throw new Error('Publish skipped the gate'); })]);
  try {
    await assert.rejects(second.publish(edit('Second')), /另一个进程写入/);
    await assert.rejects(first.state(), /正在发布/);
  } finally {
    release();
  }
  await writing;
  await assert.rejects(second.publish(edit('Second')), /已变化/);
  const current = await second.state();
  assert.equal(current.works[0].title, 'First');
  const final = await second.publish({ revision: current.revision, edits: [{ id: 'demo', title: 'Refreshed' }] });
  assert.equal(final.works[0].title, 'Refreshed');
});

test('OSS manifest initialization uses only missing objects with an explicit profile', async t => {
  const dir = await scratch(t);
  const remote = new Aliyun({ bucket: 'example-test-bucket', region: 'cn-shanghai', profile: 'test-profile' });
  assert.equal(remote.args('list-objects-v2', [])[1], 'test-profile');
  const existing = Buffer.from('{"version":1,"works":{}}\n');
  const memory = new Map([[CATALOG, existing]]), writes = [];
  let grant = 'private', versioning = '<VersioningConfiguration/>';
  remote.cli = async (op, ...args) => {
    const key = args[args.indexOf('--key') + 1];
    if (op === 'get-bucket-acl') return Buffer.from(JSON.stringify({ AccessControlList: { Grant: grant } }));
    if (op === 'get-bucket-versioning') return Buffer.from(versioning);
    if (op === 'list-objects-v2') {
      const Contents = [...memory].map(([Key, data]) => ({ Key, Size: data.length, ETag: digest(data, 'md5') }));
      return Buffer.from(JSON.stringify({ Prefix: PREFIX, IsTruncated: 'false', Contents }));
    }
    if (op === 'get-object') return memory.get(key);
    if (op === 'put-object') {
      assert.ok(args.includes('--forbid-overwrite=true'));
      assert.ok(!memory.has(key));
      memory.set(key, await fs.readFile(args[args.indexOf('--body') + 1].slice('file://'.length)));
      writes.push(key);
      return Buffer.alloc(0);
    }
    assert.fail('Unexpected operation ' + op);
  };
  await remote.verifyBucket();
  assert.deepEqual(await initializeManifests(remote, dir, await remote.list()), [ICONS]);
  assert.deepEqual(await initializeManifests(remote, dir, await remote.list()), []);
  assert.deepEqual(writes, [ICONS]);
  assert.equal(memory.get(CATALOG), existing);
  grant = 'public-read';
  await assert.rejects(remote.verifyBucket(), /私有/);
  grant = 'private';
  versioning = '<VersioningConfiguration><Status>Suspended</Status></VersioningConfiguration>';
  await assert.rejects(remote.verifyBucket(), /版本控制/);
});
