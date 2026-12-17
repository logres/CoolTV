'use strict';
const execFile=require('node:util').promisify(require('node:child_process').execFile);
const linear=Float32Array.from({length:256},(_,v)=>v<=10?v/3294.6:((v/255+0.055)/1.055)**2.4);

// Editorial starting points for SDR artwork. Leave night scenes and isolated glints intact.
// Use linear-light area and a small additional weight for broad, near-white backgrounds.
function imageTone(rgb){
  if(!rgb.length||rgb.length%3)throw Error('Invalid RGB frame');
  let total=0,bright=0;
  for(let i=0;i<rgb.length;i+=3){
    const light=.2126*linear[rgb[i]]+.7152*linear[rgb[i+1]]+.0722*linear[rgb[i+2]];
    total+=light;
    if(light>=.65)bright++;
  }
  const exposure=(total+.13*bright)/(rgb.length/3);
  return exposure>=.64?85:exposure>=.46?90:exposure>=.30?95:100;
}

// One fixed level per movie. Seek in sequence so a large HEVC file needs only one decoder.
async function videoTone(poster,seconds,sample){
  if(!Number.isFinite(seconds)||seconds<=0)return poster;
  const values=[poster];
  try{
    for(let i=1;i<=4;i++)values.push(imageTone(await sample(seconds*i/5)));
    return values.sort((a,b)=>a-b)[2];
  }catch{return poster}
}
async function sampleVideo(ffmpeg,path,seconds){
  const {stdout}=await execFile(ffmpeg,['-hide_banner','-nostdin','-loglevel','error','-filter_threads','1',
    '-threads','2','-protocol_whitelist','file','-f','mov','-enable_drefs','0','-use_absolute_path','0',
    '-ss',String(seconds),'-i',path,'-map','0:v:0','-an','-sn','-dn','-frames:v','1',
    '-vf','scale=96:54:flags=area','-pix_fmt','rgb24','-threads','1','-f','rawvideo','pipe:1'],
    {encoding:'buffer',maxBuffer:65536,timeout:12000,windowsHide:true});
  if(stdout.length!==96*54*3)throw Error('Incomplete video sample');
  return stdout;
}
module.exports={imageTone,videoTone,sampleVideo};
