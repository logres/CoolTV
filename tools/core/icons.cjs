'use strict';
const fs=require('node:fs/promises'), path=require('node:path');
const {iconKey,check,fail,mark,digest}=require('./library.cjs');
const {parseSvg,validatePaths}=require('./icons-svg.cjs');
const MAX=512*1024, PACKAGE=/^[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+$/;

function vector(value,raw=false){
  try {return raw?parseSvg(value):validatePaths(value)}
  catch(e){fail(String(e.message||'无法识别图标').slice(0,200))}
}
function normalizeIcons(rows){
  check(Array.isArray(rows)&&rows.length<=256,'最多可保存 256 个应用图标');
  const seen=new Set();
  const icons=rows.map(row=>{
    const {packageName,label,enabled,paths}=row||{};
    check(typeof packageName==='string'&&packageName.length<=200&&PACKAGE.test(packageName),'请填写完整的应用包名');
    check(!seen.has(packageName),'同一个包名只能添加一次');
    seen.add(packageName);
    check(typeof label==='string'&&label.trim()&&label.length<=60&&!/[\p{Cc}\p{Cs}]/u.test(label),'应用名称应为 1 到 60 个字符');
    check(typeof enabled==='boolean','图标启用状态无效');
    return {packageName,label:label.trim(),enabled,paths:vector(paths)};
  });
  check(encode(icons).length<=MAX,'图标库超过 512 KiB，请精简 SVG 路径或移除不再使用的图标',413);
  return icons;
}
const encode=icons=>Buffer.from(JSON.stringify({version:1,icons})+'\n','utf8');
function decode(raw){
  try{
    const data=JSON.parse(new TextDecoder('utf-8',{fatal:true}).decode(raw));
    check(data.version===1,'无法识别图标库版本');
    return normalizeIcons(data.icons);
  }catch{fail('图库图标库格式异常，已暂停覆盖。壁纸仍可独立发布',409)}
}
class IconLibrary {
  constructor(library,name){this.key=iconKey(name);this.library=library; this.cached=null}
  async state(objects){
    const remote=this.library.remote;
    const obj=(objects||await remote.list()).get(this.key);
    if(!obj)return {revision:'missing',icons:[],bytes:0};
    check(Number.isInteger(obj.bytes)&&obj.bytes>0&&obj.bytes<=MAX&&/^[a-f0-9]{32}$/.test(obj.etag),'图标清单大小或版本异常',409);
    if(this.cached?.revision===obj.etag && this.cached.bytes===obj.bytes)return this.cached;
    const data=await remote.readIcons(this.key);
    check(data.length===obj.bytes&&digest(data,'md5')===obj.etag,'图标库刚刚发生变化，请刷新',409);
    return this.cached={revision:obj.etag,icons:decode(data),bytes:data.length};
  }
  async publish(request){
    const lib=this.library;
    check(!lib.busy && !lib.activeStages,'请等待其他发布或导入完成',409);
    check(typeof request?.revision==='string','请先刷新图标库');
    const icons=normalizeIcons(request.icons),data=encode(icons),etag=digest(data,'md5');
    return lib.mutate(async()=>{
      const before=await this.state();
      // A lost network response after a successful PUT can be retried safely.
      if(before.revision===etag)return before;
      check(before.revision===request.revision,'另一处修改了图标库，请先刷新再核对',409);
      if(JSON.stringify(before.icons)===JSON.stringify(icons))return before;
      const file=path.join(lib.temp,mark()+'.json');
      await fs.writeFile(file,data,{flag:'wx'});
      try{
        const latest=await lib.remote.list();
        check((latest.get(this.key)?.etag||'missing')===before.revision,'发布前图标库发生变化，请刷新',409);
        await lib.remote.putIcons(file,digest(data),before.revision==='missing',this.key);
      }finally{await fs.unlink(file).catch(()=>{})}
      const verified=await this.state();
      check(verified.revision===etag&&verified.bytes===data.length,'图库图标版本未能确认，请刷新核对',409);
      return verified;
    });
  }
}
module.exports={IconLibrary,normalizeIcons,decode,encode,vector};
