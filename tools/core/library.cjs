'use strict';
const fs = require('node:fs'), p = require('node:path');
const fsp = fs.promises, crypto = require('node:crypto');
const {execFile} = require('node:child_process');
const {promisify} = require('node:util');
const run = promisify(execFile);
const {videoTone,sampleVideo}=require('./tone.cjs');
const MB = 1024**2, GB = 1024**3;
const PREFIX='tv/live/', CATALOG=PREFIX+'_catalog.v1.json';
const ICONS=PREFIX+'_icons.v1.json';
function validLibraryName(name) {
  return typeof name==='string' && /^[A-Za-z0-9一-鿿][A-Za-z0-9一-鿿 _-]{0,31}$/u.test(name) && name===name.trim();
}
function iconKey(name) {
  if(name===undefined)return ICONS;
  check(validLibraryName(name),'图标库名称无效');
  return PREFIX+'icons/'+name+'.coolicons';
}
function isIconKey(key) {
  return key===ICONS || (typeof key==='string' && key.startsWith(PREFIX+'icons/') &&
    key.endsWith('.coolicons') && validLibraryName(key.slice((PREFIX+'icons/').length,-'.coolicons'.length)));
}
const MEDIA_KEY=/^tv\/live\/works\/[a-z0-9][a-z0-9_-]{0,79}\/[a-z0-9][a-z0-9_-]{0,79}\.(?:mp4|jpe?g|webp|png)$/;
const JSON_MIME='application/json; charset=utf-8';
const allowed={'.jpg':'image/jpeg','.jpeg':'image/jpeg','.webp':'image/webp','.png':'image/png','.mp4':'video/mp4'};
const GOOD_ID=/^[a-z0-9][a-z0-9_-]{0,79}$/;
const layouts=['left','right','bottom-left','bottom-right'];
const foregrounds=['#FFFFFF','#161C2C'];
const fits=['cover','contain','paper'];
const mark = () => crypto.randomBytes(16).toString('hex');
const digest = (data,alg='sha256') => crypto.createHash(alg).update(data).digest('hex');
function fail(message, status=400) { const e=new Error(message); e.status=status; throw e }
function check(ok, message, status) { if(!ok) fail(message,status) }
function plain(v) { return !!(v && typeof v==='object' && !Array.isArray(v)); }
function normalizeDesign(input) {
  if(!plain(input))return null;
  const {layout,accent,shade,fit,mode}=input;
  const foreground=typeof input.foreground==='string'?input.foreground.toUpperCase():'';
  if(!layouts.includes(layout)||!foregrounds.includes(foreground)||typeof accent!=='string'||!/^#[a-f0-9]{6}$/i.test(accent)||
      !Number.isInteger(shade)||shade<0||shade>90||!fits.includes(fit)||!['auto','manual'].includes(mode))return null;
  const result={layout,foreground,accent:accent.toUpperCase(),shade,fit,mode};
  if(input.tone!==undefined){
    if(!Number.isInteger(input.tone)||input.tone<20||input.tone>100)return null;
    result.tone=input.tone;
  }
  if(input.desktopScale!==undefined){
    if(!Number.isInteger(input.desktopScale)||input.desktopScale<70||input.desktopScale>100)return null;
    result.desktopScale=input.desktopScale;
  }
  return result;
}
function designEdits(recommendations) {
  const groups=new Map();
  for(const {id,variant,design} of recommendations){
    if(!groups.has(id))groups.set(id,[]);
    groups.get(id).push([variant,design]);
  }
  return [...groups].map(([id,values])=>({id,designs:Object.fromEntries(values)}));
}
function value(v,max=100,empty=false) {
  check(typeof v==='string' && (empty||v.trim()) && v.trim().length<=max && !/[\x00-\x1F\x7F]/.test(v),'名称为空、过长或含有换行');
  return v.trim();
}
function cleanUrl(s) {
  if(!s) return '';
  let url; try {url=new URL(s)} catch {return ''}
  return (url.protocol==='https:'||url.protocol==='http:') && !url.username && !url.password ? url.href : '';
}
function info(obj) {
  const {key,etag,bytes}=obj, ext=p.posix.extname(key).toLowerCase();
  const rel=key.slice(PREFIX.length), parts=rel.split('/'), variant=p.posix.parse(key).name;
  const video=ext==='.mp4', id=parts.length===3 && parts[0]==='works' && GOOD_ID.test(parts[1]) ? parts[1] : 'flat/'+rel;
  if(!key.startsWith(PREFIX)||key.length>600||!/^[a-zA-Z0-9_-]{1,128}$/.test(etag)
      ||/[\x00-\x1f\x7F\\]/.test(key)||parts.some(x=>!x||x.startsWith('.'))
      ||!Object.hasOwn(allowed,ext)||bytes<=0||bytes>(video?512:10)*MB) return null;
  return {id,key:rel,variant,ext,etag,video,bytes};
}
function revision(items){
  // The two manifests share a LIST, but a glyph edit must not invalidate a wallpaper draft.
  return digest(JSON.stringify([...items].filter(([key])=>!isIconKey(key)).map(([k,v])=>[k,v.etag,v.bytes]).sort((a,b)=>a[0]<b[0]?-1:a[0]>b[0]?1:0)));
}
function checkMedia(files) {
  check(files.length<=500,'电视最多可管理 500 个文件');
  let size=0,images=0;
  for(const f of files){
    size+=f.bytes;
    if(!f.video)images+=f.bytes;
  }
  check(images<=GB && size<=6*GB,'超出电视图库限制，图片限 1 GiB，全部文件限 6 GiB');
}
async function hashFile(path){
  const a=crypto.createHash('md5'), b=crypto.createHash('sha256');
  for await(const chunk of fs.createReadStream(path)){a.update(chunk);b.update(chunk)}
  return {etag:a.digest('hex'),sha256:b.digest('hex')};
}
async function openVerifiedFile(path,stat){
  const handle=await fsp.open(path,fs.constants.O_RDONLY|(fs.constants.O_NOFOLLOW||0)|(fs.constants.O_NONBLOCK||0));
  try{
    const current=await handle.stat({bigint:true});
    check(current.isFile()&&current.dev===stat.dev&&current.ino===stat.ino&&current.size===stat.size&&
      current.mtimeNs===stat.mtimeNs&&current.ctimeNs===stat.ctimeNs,'本机文件已变化，请刷新',409);
    return handle;
  }catch(error){await handle.close();throw error}
}
async function atomic(path,data) {
  const file=path+'.'+mark()+'.tmp';
  try{await fsp.writeFile(file,data,{flag:'wx'});await fsp.rename(file,path)}
  finally {await fsp.unlink(file).catch(()=>{})}
}
function publicFile(f,meta={}) {
  meta=plain(meta)?meta:{};
  const verified=meta.etag===f.etag;
  return {...f,width:verified?meta.width:0,height:verified?meta.height:0,
    audio:verified?!!meta.audio:null, seconds:verified?(meta.seconds||0):0,fps:verified?(meta.fps||0):0,
    codec:verified?meta.codec||'':'',audioCodec:verified?meta.audioCodec||'':'',sha256:verified?meta.sha256||'':'',
    page:cleanUrl(meta.page), source:meta.source||'',design:verified?normalizeDesign(meta.design):null,
    staleMetadata:!verified&&!!(meta.etag||meta.sha256)};
}
class Aliyun {
  constructor(config) {
    check(typeof config.region==='string' && /^[a-z][a-z0-9]*(?:-[a-z0-9]+)+$/.test(config.region),'阿里云地域无效');
    check(typeof config.bucket==='string' && /^[a-z0-9][a-z0-9-]{1,61}[a-z0-9]$/.test(config.bucket),'OSS 桶名称无效');
    check(typeof config.profile==='string' && /^[a-zA-Z0-9_][a-zA-Z0-9_.-]{0,127}$/.test(config.profile),'阿里云 CLI profile 无效');
    check(!Object.hasOwn(config,'prefix') || config.prefix===PREFIX,'OSS 前缀必须是 '+PREFIX);
    this.config=config;
    this.bin=config.aliyun||'aliyun';
    this.endpoint='https://oss-'+config.region+'.aliyuncs.com';
  }
  args(op,args) {
    return ['--profile',this.config.profile,'ossutil','api',op,'--bucket',this.config.bucket,'--region',this.config.region,'--endpoint',this.endpoint,...args];
  }
  async cli(op,...args) {
    try {
      const r=await run(this.bin,this.args(op,args),{encoding:'buffer',windowsHide:true,timeout:op==='put-object'?600000:60000,maxBuffer:5*MB});
      return r.stdout;
    } catch(e) {
      const m=String(e.stderr||'').match(/Error Code:\s*([a-zA-Z0-9._-]{1,60})/);
      fail(e.code==='ENOENT'?'未找到本机阿里云 CLI':'OSS 请求失败，请检查网络和本机阿里云登录状态'+(m?'（'+m[1]+'）':''),502);
    }
  }
  async list(){
    const data=await this.json('list-objects-v2','--prefix',PREFIX,'--max-keys','1000');
    check(String(data?.IsTruncated)==='false' && data.Prefix===PREFIX,'OSS 清单不完整，已暂停发布',502);
    const contents=data.Contents==null?[]:Array.isArray(data.Contents)?data.Contents:[data.Contents];
    const items=new Map();
    for(const o of contents){
      check(typeof o?.Key==='string' && o.Key.startsWith(PREFIX) && !items.has(o.Key) && o.Size!==null &&
        Number.isSafeInteger(+o.Size) && +o.Size>=0 && typeof o.ETag==='string','OSS 文件记录异常',502);
      items.set(o.Key,{key:o.Key,bytes:+o.Size,etag:o.ETag.replace(/^"|"$/g,'').toLowerCase(),modified:o.LastModified});
    }
    return items;
  }
  async json(op,...args){
    const raw=await this.cli(op,...args,'--output-format','json');
    try{return JSON.parse(raw.toString('utf8').replace(/^\uFEFF/,'').replace(/\s+[\d.]+\(s\) elapsed\s*$/u,''))}
    catch{fail('无法读取 OSS 响应，请检查阿里云 CLI 版本',502)}
  }
  async verifyBucket(){
    const acl=await this.json('get-bucket-acl');
    check(acl?.AccessControlList?.Grant==='private','请先将 OSS 桶设置为私有',409);
    const raw=await this.cli('get-bucket-versioning','--output-format','raw');
    check(/<VersioningConfiguration(?:\s[^>]*)?(?:\s*\/>|>\s*<\/VersioningConfiguration>)/u.test(raw.toString('utf8')),
      '请使用从未启用版本控制的 OSS 桶，以保证初始化绝不覆盖已有文件',409);
  }
  async readCatalog(object){
    check(object && object.bytes<=MB && object.bytes>0,'未找到完整的作品目录，已停止写入',409);
    const bytes=await this.cli('get-object','--key',CATALOG);
    check(object.bytes===bytes.length && digest(bytes,'md5')===object.etag,'目录刚刚发生变化，请刷新',409);
    return bytes;
  }
  async readIcons(key=ICONS){
    check(isIconKey(key),'图标库地址无效');
    return this.cli('get-object','--key',key);
  }
  async putIcons(file,sha256,create,key=ICONS){
    check(isIconKey(key),'图标库地址无效');
    await this.write(key,file,JSON_MIME,sha256,create);
  }
  async createCatalog(file,sha256){
    await this.write(CATALOG,file,JSON_MIME,sha256,true);
  }
  async put(key,file,mime,sha256,overwrite=false){
    check((key===CATALOG && overwrite) || (!overwrite && MEDIA_KEY.test(key)),'写入目录无效');
    await this.write(key,file,mime,sha256,!overwrite);
  }
  async write(key,file,mime,sha256,create){
    await this.cli('put-object','--key',key,'--body','file://'+p.resolve(file),'--content-type',mime,
        '--cache-control','private, no-cache','--metadata','sha256='+sha256,...(create?['--forbid-overwrite=true']:[]));
  }
}
const mediaTools={ffmpeg:'ffmpeg',ffprobe:'ffprobe'};
const dimensions = ({width:w,height:h}) => {
  if(w<1 || h<1 || w>16384 || h>16384 || w*h>64000000)return false;
  let sample=1; while(Math.floor(w/(sample*2))>=1920 && Math.floor(h/(sample*2))>=1080)sample*=2;
  return Math.floor(w/sample)*Math.floor(h/sample)<=8400000;
};
async function inspect(path,ext,poster,tools=mediaTools) {
  const video=ext==='.mp4';
  check(Object.hasOwn(allowed,ext),'文件格式不支持');
  const fd=await fsp.open(path,'r'), head=Buffer.alloc(16);
  try{await fd.read(head,0,head.length,0)}finally{await fd.close()}
  const isJpeg=head[0]===255&&head[1]===216&&head[2]===255;
  check(video?head.toString('ascii',4,8)==='ftyp':ext==='.png'?head.subarray(0,8).toString('hex')==='89504e470d0a1a0a':
    ext==='.webp'?head.toString('ascii',0,4)==='RIFF'&&head.toString('ascii',8,12)==='WEBP':isJpeg,'文件内容与后缀不匹配');
  const input=['-protocol_whitelist','file','-threads','2','-f',video?'mov':ext==='.webp'?'webp_pipe':ext==='.png'?'png_pipe':'jpeg_pipe',...(video?['-enable_drefs','0','-use_absolute_path','0']:[])];
  let v,a,seconds=0;
  try{
    const r=await run(tools.ffprobe,['-loglevel','error',...input,'-show_entries','stream=codec_type,codec_name,width,height,avg_frame_rate:format=duration','-of','json',path],
      {windowsHide:true,timeout:30000,maxBuffer:MB});
    const data=JSON.parse(r.stdout);
    v=data.streams.find(x=>x.codec_type==='video');a=data.streams.find(x=>x.codec_type==='audio');
    seconds=video?Number(data.format?.duration)||0:0;
  }catch(e){
    if(e.code==='ENOENT')fail('找不到本机 ffprobe',503);
    fail('媒体解析失败，请检查文件');
  }
  check(v && v.width>0 && v.height>0,'没有可用的画面');
  if(video){
    check(['h264','hevc'].includes(v.codec_name)&&v.width<=4096&&v.height<=2400&&seconds>0,'请使用不超过 4096 × 2400 的 H.264 或 H.265 MP4');
  }else check(dimensions(v),'图片解码尺寸超过电视限制，请用 4K 版本');
  const [n,d]=String(v.avg_frame_rate||'').split('/').map(Number);
  const tmp=poster+'.'+mark()+'.jpg';
  try{
    await run(tools.ffmpeg,['-hide_banner','-nostdin','-loglevel','error','-filter_threads','2',
      ...(video?['-ss',String(Math.min(1,seconds*.25))]:[]),...input,'-i',path,'-map','0:v:0','-an','-sn','-dn',
      '-vf','scale=1024:768:force_original_aspect_ratio=decrease:force_divisible_by=2:flags=lanczos,setsar=1',
      '-frames:v','1','-threads','2','-q:v','3','-map_metadata','-1','-y',tmp],{windowsHide:true,timeout:90000,maxBuffer:MB});
    check((await fsp.stat(tmp)).size>0,'无法生成预览');
    await fsp.rename(tmp,poster);
  }catch(e){
    if(e.code==='ENOENT')fail('找不到本机 FFmpeg',503);
    fail('文件无法解码，请检查格式');
  }
  finally{await fsp.unlink(tmp).catch(()=>{})}
  return {width:v.width,height:v.height,video,audio:!!a,codec:v.codec_name,audioCodec:a?.codec_name||'',
    seconds:Math.round(seconds*100)/100,fps:video&&n&&d?Math.round(n/d*100)/100:0};
}
function view(snapshot) {
  const {catalog,objects}=snapshot, entries=new Map(), other=[];
  let bytes=0, highest=Math.max(0,...Object.values(catalog.works).map(w=>Number(w.number)||0));
  for(const o of objects.values()) {
    bytes+=o.bytes;
    if(o.key===CATALOG||isIconKey(o.key))continue;
    const file=info(o);
    if(!file){other.push(o.key.slice(PREFIX.length));continue}
    const {id,variant,etag}=file;
    const w=Object.hasOwn(catalog.works,id)?catalog.works[id]:{};
    if(!entries.has(id))entries.set(id,{id,title:w.title||((id.startsWith('flat/'))?variant:id),
      number:w.number||String(++highest).padStart(2,'0'),collection:w.collection||'',source:w.source||'',
      original:w.original||'',alias:w.alias||'',page:cleanUrl(w.page),preferred:w.preferred||'',
      order:Number.isInteger(w.order)?w.order:2147483647,subscribed:w.subscribed!==false,featured:w.featured===true,files:[]});
    const group=entries.get(id);
    const pending=!id.startsWith('flat/') && /^upl-[0-9a-f]{20}$/.test(variant) && !Object.hasOwn(w.variants||{},variant);
    if(pending && !w.title){group.subscribed=false;group.title='待发布作品 '+group.number}
    group.files.push({...publicFile(file,w.metadata?.[variant]),pending,excluded:Array.isArray(w.excludedVariants)&&w.excludedVariants.includes(variant),label:w.variants?.[variant]||(pending?'待发布版本':variant),modified:o.modified});
  }
  for(const g of entries.values()){
    if(!g.files.some(x=>x.variant===g.preferred))g.preferred=g.files.find(x=>x.variant==='original')?.variant||g.files[0].variant;
    g.files.sort((x,y)=>Number(y.variant===g.preferred)-Number(x.variant===g.preferred));
  }
  return {revision:snapshot.revision,modified:objects.get(CATALOG)?.modified,bytes,highest,ignored:other.length,
    works:[...entries.values()].sort((a,b)=>a.order-b.order||Number(a.number)-Number(b.number))};
}
function metadata(row) {
  const result={};
  for(const key of ['etag','sha256','width','height','audio','seconds','fps','codec','audioCodec','source','page'])
    if(row[key]!==undefined && row[key]!==null && row[key]!=='' && (row[key]!==0 || key==='audio')) result[key]=row[key];
  const design=normalizeDesign(row.design);
  if(design)result.design=design;
  return result;
}
function changes(existing,changes,active,list,marks=[]) {
  check(Array.isArray(changes) && changes.length<=500,'无效的作品列表');
  const byId=new Map(active.map(g=>[g.id,g])), seen=new Set();
  const copy=structuredClone(existing);
  const allFiles=[...active.flatMap(g=>g.files),...list];
  checkMedia(allFiles);
  let maxNo=Math.max(0,...active.map(w=>Number(w.number)||0),...Object.values(copy.works).map(w=>Number(w.number)||0));
  for(const edit of changes) {
    const id=edit?.id,g=byId.get(id), fresh=list.filter(f=>f.id===id);
    check(plain(edit) && !seen.has(id) && (g || (GOOD_ID.test(id) && fresh.length && !Object.hasOwn(existing.works,id))),'作品已变更或重复',409);
    seen.add(id);
    const before=Object.hasOwn(existing.works,id)?existing.works[id]:{};
    const w={...before,number:g?.number||String(++maxNo).padStart(2,'0'),variants:{...before.variants},metadata:{...before.metadata}};
    const files=[...(g?.files||[]),...fresh];
    check(new Set(files.map(f=>f.variant)).size===files.length,'该作品有同名版本，请先核对文件');
    const preferred=edit.preferred??g?.preferred??fresh[0]?.variant;
    check(files.some(f=>f.variant===preferred),'没有找到电视首选版本');
    w.title=value(edit.title??g?.title,150);
    w.collection=value(edit.collection??g?.collection??'',40,true);
    check(!/[·•]/u.test(w.collection) && (!/[·•]/u.test(w.title) || w.title===g?.title),'请使用作品原名，版本写在规格里');
    if(g && g.preferred!==preferred)w.preferenceRevision=mark().slice(0,16);
    w.preferred=preferred;
    w.subscribed=edit.subscribed??g?.subscribed??true;
    check(typeof w.subscribed==='boolean','订阅状态无效');
    if(edit.excludedVariants!==undefined){
      const excluded=edit.excludedVariants;
      check(Array.isArray(excluded) && excluded.length<files.length && new Set(excluded).size===excluded.length
        && excluded.every(v=>typeof v==='string'&&files.some(f=>f.variant===v)),'无效的退订版本，请保留至少一版或取消整件订阅');
      if(excluded.length)w.excludedVariants=excluded.slice().sort();else delete w.excludedVariants;
    }
    check(!w.excludedVariants?.includes(w.preferred),'电视首选不能是已退订的版本');
    if(edit.featured!==undefined){
      check(typeof edit.featured==='boolean','首页精选状态无效');
      if(edit.featured) w.featured=true;
      else delete w.featured;
    }
    w.order=edit.order??g?.order??2147483647;
    check(Number.isInteger(w.order)&&w.order>=0&&w.order<=2147483647,'排序无效');
    for(const f of files){
      const label=edit.labels && Object.hasOwn(edit.labels,f.variant)?edit.labels[f.variant]:f.label;
      Object.defineProperty(w.variants,f.variant,{value:value(label,70),enumerable:true,writable:true,configurable:true});
    }
    for(const f of fresh)w.metadata[f.variant]=metadata(f);
    if(edit.designs!==undefined){
      check(plain(edit.designs) && Object.keys(edit.designs).length<=files.length,'构图清单无效');
      for(const [variant,input] of Object.entries(edit.designs)){
        const f=files.find(x=>x.variant===variant), design=normalizeDesign(input);
        check(f && design,'存在无效的版本构图');
        check(!f.video||design.fit!=='paper','只有白底图片可使用纸面构图');
        const previous=Object.hasOwn(w.metadata,variant)?w.metadata[variant]:null;
        check(!f.staleMetadata,'原文件与目录校验值不一致，请先核对原件',409);
        const entry={...previous,etag:f.etag};
        Object.defineProperty(w.metadata,variant,{value:{...entry,design},enumerable:true,writable:true,configurable:true});
      }
    }
    if(!g)w.source='个人上传';
    copy.works[id]=w;
  }
  for(const row of list)check(seen.has(row.id),'有文件尚未归入作品');
  for(const id of marks)check(seen.has(id),'作品记录不完整');
  return copy;
}
class Library {
  constructor(remote,dir,options={}){
    this.remote=remote;
    this.dir=dir;
    this.thumbDir=options.thumbDir||p.join(dir,'thumbs');
    this.mediaTools={...mediaTools,...options.mediaTools};
    this.temp=p.join(dir,'staging');
    for(const path of [dir,this.thumbDir,this.temp]) fs.mkdirSync(path,{recursive:true});
    this.cachePath=p.join(dir,'_catalog.v1.json');
    this.staged=new Map();
    this.busy=false;
    this.last=null;
    this.compositions=new Map();
    this.activeStages=0;
    this.bytesReserved=0;
    // Sweep only expired random scratch files owned by this process family.
    for(const f of fs.readdirSync(this.temp)){
      if(!/^(?:preview-)?[a-f0-9]{32}\.(jpg|jpeg|png|webp|mp4|json|tmp)$/.test(f))continue;
      const path=p.join(this.temp,f),s=fs.lstatSync(path);
      if(s.isFile()&&Date.now()-s.mtimeMs>86400000)fs.unlinkSync(path);
    }
  }
  poster(etag){
    check(/^[a-zA-Z0-9_-]{1,128}$/.test(etag),'找不到预览',404);
    return p.join(this.thumbDir,etag+'.jpg')
  }
  async snapshot(){
    const objects=await this.remote.list(), c=objects.get(CATALOG);
    check(c && c.bytes<=MB && c.bytes>0,'图库目录丢失或过大，已暂停写入',409);
    let bytes=await fsp.readFile(this.cachePath).catch(()=>null);
    if(!bytes || digest(bytes,'md5')!==c.etag){
      bytes=await this.remote.readCatalog(c);
      check(digest(bytes,'md5')===c.etag,'目录变化，请刷新',409);
      await atomic(this.cachePath,bytes);
    }
    const catalog=JSON.parse(bytes.toString('utf8').replace(/^\uFEFF/,''));
    check(catalog.version===1 && plain(catalog.works) && Object.values(catalog.works).every(plain),'无法识别当前作品目录',409);
    const snap={objects,catalog,revision:revision(objects)};
    this.last=snap;
    return snap;
  }
  async state(){check(!this.busy,'正在发布，请稍后再刷新',409);return view(await this.snapshot())}
  async mutate(write){
    this.busy=true;
    try{
      return await (this.remote.withWriteLock ? this.remote.withWriteLock(write) : write());
    }finally{this.busy=false}
  }
  async movieTone(etag,poster,source){
    const cache=this.poster(etag)+'.tone-v1';
    try {
      const stored=Number(await fsp.readFile(cache,'utf8'));
      if([85,90,95,100].includes(stored))return stored;
    }catch{}
    if(!source?.path || !(source.seconds>0))return poster;
    const {ffmpeg}=this.mediaTools;
    let count=0;
    const result=await videoTone(poster,source.seconds,async seconds=>{
      const rgb=await sampleVideo(ffmpeg,source.path,seconds);
      count++;
      return rgb;
    });
    if(count===4)await atomic(cache,String(result)).catch(()=>{});
    return result;
  }
  async analyzePreview(path,etag,video=false,original){
    const source=original;
    const key=etag+(video?(source?':movie':':video'):':image');
    let result=this.compositions.get(key);
    if(!result){
      result=(async()=>{
        const {analyze}=require('./composition.cjs');
        const result=await analyze(path,{allowPaper:!video,ffmpeg:this.mediaTools.ffmpeg});
        const design=normalizeDesign(result.design||result);
        if(!design || design.mode!=='auto' || (design.fit==='paper'&&!result.paperEligible))
          throw new Error('Invalid composition result');
        if(video)design.tone=await this.movieTone(etag,design.tone,source);
        const {palette=[],scores={},regions=[],paperEligible=false}=result;
        return {design,analysis:{palette,scores,regions,paperEligible:!video&&paperEligible===true}};
      })();
      this.compositions.set(key,result);
      if(this.compositions.size>512)this.compositions.delete(this.compositions.keys().next().value);
    }
    try{return await result}
    catch(e){
      if(this.compositions.get(key)===result)this.compositions.delete(key);
      console.error('Composition analysis failed',e.code||e.name);
      fail('无法分析这张预览，请重新尝试',422);
    }
  }
  async stage(input,ext,bytes) {
    check(Object.hasOwn(allowed,ext) && Number.isSafeInteger(bytes) && bytes>0 && bytes<=(ext==='.mp4'?512:10)*MB,'仅支持 10 MiB 内的 JPG、PNG、WebP，或 512 MiB 内的 MP4');
    check(!this.busy && this.activeStages<3 && this.staged.size<60 && bytes+this.bytesReserved<=6*GB,'待上传的文件较多，请先发布或取消',409);
    const token=mark(),path=p.join(this.temp,token+ext),preview=p.join(this.temp,'preview-'+token+'.jpg');
    this.activeStages++;this.bytesReserved+=bytes;
    let fd;
    try{
      fd=await fsp.open(path,'wx');
      let n=0;
      for await(const chunk of input){n+=chunk.length;check(n<=bytes,'文件过大');await fd.writeFile(chunk)}
      await fd.close();fd=null;
      check(n===bytes,'文件不完整，请重新选择');
      const hashes=await hashFile(path);
      const details=await inspect(path,ext,preview,this.mediaTools);
      const composition=await this.analyzePreview(preview,hashes.etag,details.video,{path,seconds:details.seconds}).catch(()=>null);
      const record={...hashes,...details,...composition,bytes,ext,token,path,preview};
      this.staged.set(token,record);
      const {path:unused,preview:unpublished,...shown}=record;
      return shown;
    }catch(e){await fd?.close().catch(()=>{});this.bytesReserved-=bytes;await fsp.unlink(path).catch(()=>{});await fsp.unlink(preview).catch(()=>{});throw e}
    finally{this.activeStages--}
  }
  async discard(token){
    const item=this.staged.get(token);
    if(!item)return;
    this.staged.delete(token);this.bytesReserved-=item.bytes;
    await fsp.unlink(item.path).catch(()=>{});
    if(item.preview)await fsp.unlink(item.preview).catch(()=>{});
  }
  async publish(request) {
    check(!this.busy && !this.activeStages,'请等待其他发布或导入完成',409);
    return this.mutate(async()=>{
      const {uploads=[],edits=[],revision:before}=request;
      check(Array.isArray(uploads) && uploads.length<=60 && Array.isArray(edits) && edits.length>0,'没有待发布的修改');
      let snap=await this.snapshot();
      const resumed=new Set();
      if(snap.revision!==before && uploads.length){
        // Permit an exact retry only if the sole difference is our own verified,
        // not-yet-indexed upload. Never bypass a concurrent metadata edit.
        const prior=new Map(snap.objects);
        for(const item of uploads) {
          const s=this.staged.get(item?.token);
          if(!s || !GOOD_ID.test(item.id) || item.variant!=='upl-'+s.sha256.slice(0,20))continue;
          const key=PREFIX+'works/'+item.id+'/'+item.variant+s.ext, o=prior.get(key);
          if(o?.etag===s.etag && o.bytes===s.bytes && !snap.catalog.works[item.id]?.variants?.[item.variant]){
            prior.delete(key);resumed.add(key);
          }
        }
        if(revision(prior)===before)snap={...snap,objects:prior,revision:before};
      }
      const current=view(snap);
      check(current.revision===before,'图库内容已变化，请重新读取并核对修改',409);
      const batch=[], paths=new Set();
      for(const item of uploads) {
        const s=this.staged.get(item?.token), {id,variant}=item;
        check(s && typeof id==='string' && GOOD_ID.test(id) && typeof variant==='string' && GOOD_ID.test(variant) && !['constructor','prototype','__proto__'].includes(id),'文件已失效或作品 ID 无效，请重新选择');
        check(variant==='upl-'+s.sha256.slice(0,20),'新版本的文件标识无效，请使用导入命令生成版本 ID');
        const key=PREFIX+'works/'+id+'/'+variant+s.ext;
        check(!paths.has(key)&&!snap.objects.has(key),'文件名已被使用，请更换版本',409);
        check(!batch.some(f=>f.etag===s.etag)&&![...snap.objects.values()].some(x=>x.etag===s.etag&&x.bytes===s.bytes),'图库或本次发布已包含相同文件',409);
        paths.add(key);
        batch.push({...s,id,variant,label:value(item.label,70),key});
      }
      const catalog=changes(snap.catalog,edits,current.works,batch);
      for(const edit of edits) {
        const g=current.works.find(x=>x.id===edit.id);
        for(const [variant,design] of Object.entries(edit.designs||{})){
          if(design.fit!=='paper')continue;
          const f=[...(g?.files||[]),...batch.filter(f=>f.id===edit.id)].find(f=>f.variant===variant);
          if(f.design?.fit==='paper')continue;
          const preview=f.preview||this.poster(f.etag);
          const result=f.analysis?f:await this.analyzePreview(preview,f.etag);
          check(result.analysis.paperEligible,'只有白底图片可使用纸面构图');
        }
        check(!g?.files.some(f=>f.pending),'作品有未完成的发布，请先核对版本文件',409);
      }
      const data=Buffer.from(JSON.stringify(catalog,null,2)+'\n');
      check(data.length<=MB,'作品目录超出电视的 1 MiB 限制');
      const target=new Map(snap.objects);
      for(const f of batch){
        const h=await hashFile(f.path);
        check(h.sha256===f.sha256 && h.etag===f.etag,'待上传文件发生变化');
        if(!resumed.has(f.key))await this.remote.put(f.key,f.path,allowed[f.ext],f.sha256,false);
        target.set(f.key,{key:f.key,bytes:f.bytes,etag:f.etag});
      }
      const finalList=await this.remote.list();
      check(revision(target)===revision(finalList),'上传期间图库发生变化，未覆盖作品目录，请刷新',409);
      const md5=digest(data,'md5'), file=p.join(this.temp,mark()+'.json');
      if(md5!==target.get(CATALOG).etag){
        await fsp.writeFile(file,data,{flag:'wx'});
        try{await this.remote.put(CATALOG,file,'application/json; charset=utf-8',digest(data),true)}
        finally{await fsp.unlink(file).catch(()=>{})}
        target.set(CATALOG,{key:CATALOG,bytes:data.length,etag:md5});
        const verify=await this.remote.list();
        check(revision(target)===revision(verify),'发布后图库内容已变更，请刷新核对',409);
        await atomic(this.cachePath,data);
        this.last={...snap,objects:verify,catalog,revision:revision(verify)};
      }
      for(const f of batch){
        if(f.preview)await fsp.copyFile(f.preview,this.poster(f.etag)).catch(()=>{});
        await this.discard(f.token);
      }
      return view(this.last);
    });
  }
  async cleanup(){
    for(const token of this.staged.keys())await this.discard(token);
    this.compositions.clear();
  }
}
module.exports={Aliyun,Library,iconKey,isIconKey,validLibraryName,info,view,metadata,changes,dimensions,digest,revision,hashFile,openVerifiedFile,allowed,PREFIX,CATALOG,ICONS,MEDIA_KEY,JSON_MIME,MB,GB,inspect,check,fail,mark,cleanUrl,normalizeDesign,designEdits};
