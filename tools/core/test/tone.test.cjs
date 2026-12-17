'use strict';
const {test}=require('node:test');
const assert=require('node:assert/strict');
const {imageTone,videoTone}=require('../tone.cjs');
const gray=(v,n=1)=>Buffer.alloc(n*3,v);
test('gentle reduction only on large bright areas, in 5-point steps',()=>{
  assert.equal(imageTone(gray(0)),100);
  assert.equal(imageTone(gray(95)),100);
  assert.equal(imageTone(Buffer.concat([gray(255),gray(18,12)])),100);
  assert.equal(imageTone(Buffer.concat([gray(255,65),gray(96,35)])),85);
  assert.equal(imageTone(gray(255)),85);
  const values=Array.from({length:256},(_,i)=>imageTone(gray(i)));
  assert.deepEqual([...new Set(values)],[100,95,90,85]);
  assert.deepEqual(values,[...values].sort((a,b)=>b-a));
});
test('video uses the median of five samples, ignores flashes and falls back to the poster on decoding failure',async()=>{
  const points=[];
  const sample=async t=>{points.push(t);return gray(t===4?255:60)};
  assert.equal(await videoTone(85,10,sample),100);
  assert.deepEqual(points,[2,4,6,8]);
  assert.equal(await videoTone(100,5,async t=>gray(t===3?0:255)),85);
  assert.equal(await videoTone(95,5,async()=>{throw new Error('broken')}),95);
  assert.equal(await videoTone(90,0,()=>{throw Error()}),90);
});
