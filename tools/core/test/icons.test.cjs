'use strict';
const {test}=require('node:test'),assert=require('node:assert/strict'),p=require('node:path'),fs=require('node:fs'),os=require('node:os');
const {Library,Aliyun,digest,ICONS,PREFIX,CATALOG,revision}=require('../library.cjs');
const {IconLibrary,normalizeIcons,encode,decode,vector}=require('../icons.cjs');
const svg='<svg viewBox="0 0 24 24"><path d="M2 18 L12 2 L22 18Z"/></svg>';
const entry={packageName:'com.test.App_1',label:'画报',enabled:true,paths:vector(svg,true)};
const file=PREFIX+'works/wall/blue.jpg';
function fixture(t){
 const root=fs.mkdtempSync(p.join(os.tmpdir(),'tvicon-'));
 const files=new Map([[file,Buffer.from('image')],[CATALOG,Buffer.from(JSON.stringify({version:1,works:{wall:{title:'海边',preferred:'blue',variants:{blue:'白天'}}}}))]]);
 let writes=0,reads=0;
 const remote={
   list:async()=>new Map([...files].map(([key,data])=>[key,{key,bytes:data.length,etag:digest(data,'md5')}])),
   readCatalog:async()=>files.get(CATALOG),readIcons:async()=>{reads++;return files.get(ICONS)},
   putIcons:async(f,sha,create)=>{writes++;const b=fs.readFileSync(f);assert.equal(sha,digest(b));assert.equal(create,!files.has(ICONS));files.set(ICONS,b)},
   put:async(key,f)=>{assert.equal(key,CATALOG);files.set(key,fs.readFileSync(f))}
 };
 const lib=new Library(remote,root),icons=new IconLibrary(lib);
 t.after(()=>{for(const f of [lib.cachePath])if(fs.existsSync(f))fs.unlinkSync(f);fs.rmdirSync(lib.temp);fs.rmdirSync(lib.thumbDir);fs.rmdirSync(root)});
 return {remote,files,lib,icons,stats:()=>({writes,reads})};
}
test('icon revisions are isolated from wallpaper changes and the first PUT never overwrites',async t=>{
 const {lib,icons,files,stats}=fixture(t),s=await lib.state(),catalog=files.get(CATALOG);
 const initial=await icons.state();assert.deepEqual(initial,{icons:[],revision:'missing',bytes:0});
 const request={revision:'missing',icons:[entry]},added=await icons.publish(request);
 assert.deepEqual(added.icons,[entry]);assert.equal(files.get(CATALOG),catalog);
 const fresh=await lib.state();assert.equal(fresh.ignored,0);assert.equal(s.revision,fresh.revision);
 assert.equal(fresh.bytes-s.bytes,added.bytes);assert.equal(fresh.works.length,1);
 const retry=await icons.publish(request);assert.deepEqual(added,retry);
 await icons.state();assert.deepEqual(stats(),{writes:1,reads:1});
 const edited=await lib.publish({revision:s.revision,edits:[{id:'wall',featured:true}]});
 assert(edited.works[0].featured);assert.equal((await icons.state()).revision,added.revision);
 const off=await icons.publish({revision:added.revision,icons:[{...entry,enabled:false}]});
 assert.equal(off.icons[0].enabled,false);
 const cleared=await icons.publish({revision:off.revision,icons:[]});
 assert.equal(cleared.icons.length,0);assert.deepEqual(decode(files.get(ICONS)),[]);assert.equal(files.size,3);
 assert.equal(files.get(file).toString(),'image');
});
test('invalid icons, duplicate names and stale publishers cannot replace live artwork',async t=>{
 const {lib,icons,files,stats}=fixture(t);
 const open=await icons.publish({revision:'missing',icons:[entry]});
 const before=Buffer.from(files.get(ICONS));
 const bad=[null,{},[entry,entry],Array(257).fill(entry),...[{enabled:1},{label:'\n'},{label:'\u0000a'},{packageName:'../a'},{packageName:'a'},{paths:[]},{paths:[{...entry.paths[0],d:'M 1 2 <tag>'}]}].map(v=>[{...entry,...v}])];
 for(const list of bad)await assert.rejects(icons.publish({revision:open.revision,icons:list}));
 await assert.rejects(icons.publish({revision:'missing',icons:[]}),/刷新/);
 assert.equal(lib.busy,false);assert.deepEqual(before,files.get(ICONS));assert.equal(stats().writes,1);
});
test('a second process changing icons during local staging aborts this PUT',async t=>{
 const {icons,remote,files,stats}=fixture(t);
 const list=remote.list;let n=0;
 remote.list=async()=>{if(++n===2)files.set(ICONS,encode([{...entry,label:'变更'}]));return list()};
 await assert.rejects(icons.publish({revision:'missing',icons:[entry]}),/发生变化/);
 assert.equal(stats().writes,0);assert.equal((await icons.state()).icons[0].label,'变更');
});
test('corruption or an interrupted upload preserves all wallpaper objects and frees the lock',async t=>{
 const {icons,lib,remote,files}=fixture(t);const s=await lib.state();
 files.set(ICONS,Buffer.from('{"version":7}'));
 await assert.rejects(icons.publish({revision:'missing',icons:[entry]}),/格式异常/);
 files.set(ICONS,Buffer.alloc(512*1024+1));await assert.rejects(icons.state(),/大小/);
 files.delete(ICONS);remote.putIcons=async()=>{throw new Error('failed')};
 await assert.rejects(icons.publish({revision:'missing',icons:[entry]}),/failed/);
 assert.equal(lib.busy,false);assert.deepEqual(fs.readdirSync(lib.temp),[]);
 assert.equal(revision(await remote.list()),s.revision);
 files.set(ICONS,encode([entry]));remote.readIcons=async()=>Buffer.from('wrong');
 await assert.rejects(icons.state(),/发生变化/);
});
test('cloud writes have a fixed destination and never use wallpaper write access',async()=>{
 const cli=Object.create(Aliyun.prototype);let args;
 cli.cli=async(...a)=>args=a;
 await cli.putIcons('safe.json','a'.repeat(64),true);
 assert.equal(args[0],'put-object');assert.equal(args[args.indexOf('--key')+1],ICONS);assert(args.includes('--forbid-overwrite=true'));
 await cli.readIcons();assert.deepEqual(args,['get-object','--key',ICONS]);
 await assert.rejects(cli.put(ICONS,'test','image/svg+xml','',true));
 assert.throws(()=>normalizeIcons([{...entry,paths:[{...entry.paths[0],onclick:'not valid'}]}]));
});
