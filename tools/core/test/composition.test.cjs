'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');
const { test, after } = require('node:test');
const { analyze } = require('../composition.cjs');

const ffmpeg = process.env.WALLPAPER_TEST_FFMPEG || 'ffmpeg';
const media = spawnSync(ffmpeg, ['-version'], { windowsHide: true }).status === 0;
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'wallpaper-composition-'));
const created = [];
const options = { ffmpeg, windowsVision: false };

after(() => {
  for (const file of created) fs.rmSync(file, { force: true });
  fs.rmdirSync(dir);
});

function finish(name, width, height, rgb) {
  const poster = path.join(dir, name + '.jpg');
  created.push(poster);
  const input = Buffer.concat([Buffer.from('P6\n' + width + ' ' + height + '\n255\n'), rgb]);
  const result = spawnSync(ffmpeg, [
    '-y', '-hide_banner', '-loglevel', 'error', '-f', 'image2pipe', '-c:v', 'ppm', '-i', 'pipe:0',
    '-c:v', 'mjpeg', '-q:v', '2', '-frames:v', '1', poster,
  ], { input, windowsHide: true });
  assert.equal(result.status, 0, result.stderr?.toString());
  return poster;
}

function assertDesign(result) {
  assert.ok(['left', 'right', 'bottom-left', 'bottom-right'].includes(result.layout));
  assert.ok(['#FFFFFF', '#161C2C'].includes(result.foreground));
  assert.equal(result.mode, 'auto');
  assert.equal(result.palette[0], result.accent);
  assert.ok(result.palette.every(color => /^#[0-9A-F]{6}$/.test(color)));
  assert.ok(Number.isInteger(result.shade) && result.shade >= 0 && result.shade <= 90);
  assert.equal(Object.keys(result.scores).length, 4);
  assert.ok(Object.values(result.scores).every(Number.isFinite));
  assert.ok(result.regions.every(region => {
    const { x, y, w, h, score } = region;
    return Math.min(x, y, w, h, score) >= 0 && Math.max(x + w, y + h, score) <= 1.001;
  }));
}

test('paper defaults use existing whitespace before reducing the illustration', { skip: !media }, async () => {
  const width = 480, height = 270;
  const picture = async (start,end) => {
    const pixels=Buffer.alloc(width*height*3,255);
    for(let y=55;y<215;y++) for(let x=start;x<end;x++){
      const i=(y*width+x)*3;
      pixels[i]=80; pixels[i+1]=(x+y)%128; pixels[i+2]=165;
    }
    return analyze(finish('margin-'+start,width,height,pixels),options);
  };
  const open=await picture(166,442), crowded=await picture(24,456);
  assert.equal(open.fit,'paper');
  assert.equal(open.layout,'left');
  assert.equal(open.desktopScale,100);
  assert.equal(crowded.fit,'paper');
  assert.ok(crowded.desktopScale>=70 && crowded.desktopScale<=75);
  assert.equal(open.shade,0);
  const mirrored=await picture(38,314);
  assert.equal(mirrored.layout,'right');
  assert.equal(mirrored.desktopScale,100);
});

test('a white illustration uses the paper layout and a vivid accent', { skip: !media }, async () => {
  const width = 320;
  const height = 180;
  const rgb = Buffer.alloc(width * height * 3, 255);
  for (let y = 24; y < 155; y++) {
    for (let x = 111; x < 285; x++) {
      const pos = (y * width + x) * 3;
      rgb[pos] = 89 + (x + y) % 64;
      rgb[pos + 1] = 129 + (x - y + 25) % 48;
      rgb[pos + 2] = 178;
    }
  }
  for (let y = 142; y < 154; y++) {
    for (let x = 25; x < 52; x++) {
      const pos = (y * width + x) * 3;
      rgb[pos] = 220;
      rgb[pos + 1] = 18;
      rgb[pos + 2] = 32;
    }
  }
  const poster = finish('paper and accent', width, height, rgb);
  const result = await analyze(poster, options);
  assertDesign(result);
  assert.equal(result.fit, 'paper');
  assert.equal(result.paperEligible, true);
  assert.equal(result.layout, 'left');
  assert.equal(result.foreground, '#161C2C');
  assert.equal(result.shade, 0);
  assert.ok(parseInt(result.accent.slice(1, 3), 16) > 140);
  assert.ok(parseInt(result.accent.slice(3, 5), 16) < 85);
  const video = await analyze(poster, { ...options, allowPaper: false });
  assertDesign(video);
  assert.equal(video.paperEligible, false);
  assert.equal(video.desktopScale,undefined);
  assert.notEqual(video.fit, 'paper');
});

test('local glyph grouping keeps the rail away from lettering without OCR', { skip: !media }, async () => {
  const width = 384;
  const height = 216;
  const rgb = Buffer.alloc(width * height * 3, 18);
  const glyphs = ['101101111101101', '111100110100111', '100100100100111', '111101101101111', '111001111100111'];
  for (let g = 0; g < glyphs.length; g++) {
    for (let c = 0; c < glyphs[g].length; c++) {
      if (glyphs[g][c] === '0') continue;
      const left = 10 + g * 20 + c % 3 * 5;
      const top = 21 + Math.floor(c / 3) * 5;
      for (let y = top; y < top + 5; y++) {
        for (let x = left; x < left + 5; x++) {
          const offset = (y * width + x) * 3;
          rgb.fill(244, offset, offset + 3);
        }
      }
    }
  }
  const result = await analyze(finish('lettering', width, height, rgb), options);
  assertDesign(result);
  assert.equal(result.fit, 'cover');
  assert.equal(result.layout, 'right');
  assert.ok(result.regions.some(region => region.kind === 'logo' && region.x < 0.1 && region.y < 0.2));
  assert.equal(result.diagnostics.engines.windowsFace, false);
  assert.equal(result.diagnostics.engines.animeLbp, false);
});

test('a tall image keeps the full frame', { skip: !media }, async () => {
  const width = 90;
  const height = 180;
  const rgb = Buffer.alloc(width * height * 3, 59);
  const result = await analyze(finish('tall', width, height, rgb), options);
  assertDesign(result);
  assert.equal(result.fit, 'contain');
  assert.equal(result.paperEligible, false);
  assert.equal(result.foreground, '#FFFFFF');
});

test('analysis rejects nonlocal preview paths', async () => {
  await assert.rejects(analyze('https://example.test/preview.jpg', options), /local absolute/);
});
