'use strict';

const fs = require('node:fs');
const path = require('node:path');
const { execFile } = require('node:child_process');
const { promisify } = require('node:util');
const run = promisify(execFile);

const assets = path.join(__dirname, 'composition-assets');
const animeModel = path.join(assets, 'lbpcascade_animeface.xml');
const nativeHelper = path.join(assets, 'WallpaperVision.exe');
const hasNativeHelper = process.platform === 'win32' && fs.existsSync(nativeHelper);
let cascade;

async function nativeRegions(posterPath, enabled) {
  const empty = { regions: [], faces: false, person: false, ocr: [] };
  if (!enabled || !hasNativeHelper) return empty;
  try {
    const result = await run(nativeHelper, [posterPath], {
      timeout: 5000, windowsHide: true, maxBuffer: 256 * 1024,
    });
    const data = JSON.parse(result.stdout);
    if (Array.isArray(data.regions) && Array.isArray(data.ocr)) return data;
  } catch {
    // The Windows APIs and OCR language packs are optional at runtime.
  }
  return empty;
}

function loadCascade() {
  if (cascade !== undefined) return cascade;
  try {
    const xml = fs.readFileSync(animeModel, 'utf8');
    const [stagesXml, featureXml] = ['stages', 'features'].map(tag =>
      xml.match(new RegExp('<' + tag + '>([\\s\\S]+?)</' + tag + '>'))[1]);
    const values = text => text.trim().split(/\s+/).map(Number);
    const features = Array.from(featureXml.matchAll(/<rect>([^<]+)<\/rect>/g), match => values(match[1]));
    const stages = Array.from(stagesXml.matchAll(/<stageThreshold>([^<]+)<\/stageThreshold>\s*<weakClassifiers>([\s\S]+?)<\/weakClassifiers>/g),
      ([, threshold, classifiers]) => ({
        threshold: Number(threshold) - 1e-5,
        trees: Array.from(classifiers.matchAll(/<internalNodes>([^<]+)<\/internalNodes>\s*<leafValues>([^<]+)<\/leafValues>/g),
          ([, node, leaves]) => {
            const [left, right, feature, ...mask] = values(node);
            if (left !== 0 || right !== -1 || mask.length !== 8 || !features[feature]) {
              throw new Error('Unexpected LBP face cascade format.');
            }
            return { feature, mask, leaves: values(leaves) };
          }),
      }));
    if (!stages.length || !features.length) throw new Error('Missing LBP face cascade.');
    cascade = { stages, features };
  } catch {
    cascade = null;
  }
  return cascade;
}

function equalized(gray) {
  const bins = new Uint32Array(256);
  for (const value of gray) bins[value]++;
  const first = bins.findIndex(Boolean);
  const lookUp = new Uint8Array(256);
  let total = 0;
  const pixels = gray.length - bins[first];
  if (!pixels) return gray;
  for (let i = first + 1; i < 256; i++) {
    total += bins[i];
    lookUp[i] = Math.round(total * 255 / pixels);
  }
  return gray.map(value => lookUp[value]);
}

function averageIntegral(gray, width, height, levels = 1) {
  const outWidth = Math.floor(width / levels);
  const outHeight = Math.floor(height / levels);
  const stride = outWidth + 1;
  const sum = new Int32Array(stride * (outHeight + 1));
  for (let y = 0; y < outHeight; y++) {
    const sourceY = (y + 0.5) * levels - 0.5;
    const y0 = Math.floor(sourceY);
    const y1 = Math.min(y0 + 1, height - 1);
    const dy = sourceY - y0;
    let row = 0;
    for (let x = 0; x < outWidth; x++) {
      const sourceX = (x + 0.5) * levels - 0.5;
      const x0 = Math.floor(sourceX);
      const x1 = Math.min(x0 + 1, width - 1);
      const dx = sourceX - x0;
      const top = gray[y0 * width + x0] * (1 - dx) + gray[y0 * width + x1] * dx;
      const bottom = gray[y1 * width + x0] * (1 - dx) + gray[y1 * width + x1] * dx;
      row += Math.round(top * (1 - dy) + bottom * dy);
      sum[(y + 1) * stride + x + 1] = row + sum[y * stride + x + 1];
    }
  }
  return { sum, stride, width: outWidth, height: outHeight };
}

const neighbors = [0, 1, 2, 6, 10, 9, 8, 4];
function pattern(integral, offset, offsets) {
  const [origin, w, h] = offsets;
  const base = offset + origin;
  const cell = start => integral[start] + integral[start + w + h] - integral[start + w] - integral[start + h];
  const center = cell(base + w + h);
  let bits = 0;
  for (const position of neighbors) {
    const start = base + (position & 3) * w + (position >> 2) * h;
    bits = bits * 2 + Number(cell(start) >= center);
  }
  return bits;
}

function evaluate(cascadeModel, features, image, base) {
  for (const stage of cascadeModel.stages) {
    let score = 0;
    for (const tree of stage.trees) {
      const bits = pattern(image.sum, base, features[tree.feature]);
      const group = tree.mask[bits >> 5] & (1 << (bits & 31));
      score += tree.leaves[group ? 0 : 1];
    }
    if (score < stage.threshold) return false;
  }
  return true;
}

function overlap(a, b) {
  return Math.max(0, Math.min(a.x + a.w, b.x + b.w) - Math.max(a.x, b.x)) *
    Math.max(0, Math.min(a.y + a.h, b.y + b.h) - Math.max(a.y, b.y));
}

function iou(a, b) {
  const shared = overlap(a, b);
  return shared / (a.w * a.h + b.w * b.h - shared);
}

function animeFaces(gray, width, height) {
  const model = loadCascade();
  if (!model) return { available: false, regions: [] };
  const contrast = equalized(gray);
  const upright = scanFaces(model, contrast, width, height);
  if (upright.some(face => face.score >= 0.68)) return { available: true, regions: upright };
  // Some cover artwork deliberately reverses the character's viewing angle.
  const reversed = scanFaces(model, contrast.reverse(), width, height, 1.65)
    .filter(face => face.score >= 0.68)
    .map(face => ({ ...face, x: 1 - face.x - face.w, y: 1 - face.y - face.h }));
  return { available: true, regions: [...upright, ...reversed] };
}

function scanFaces(model, contrast, width, height, minimumScale = 1) {
  const hits = [];
  // The 24px training window is evaluated on an image pyramid. Multiple
  // neighboring hits are required so isolated detections cannot steer a layout.
  for (let scale = minimumScale; scale <= Math.min(width, height) / 24; scale *= 1.115) {
    const image = averageIntegral(contrast, width, height, scale);
    const features = model.features.map(([x, y, w, h]) =>
      [y * image.stride + x, w, h * image.stride]);
    const step = scale >= 3 ? 1 : 2;
    for (let y = 0; y <= image.height - 24; y += step) {
      for (let x = 0; x <= image.width - 24; x += step) {
        if (!evaluate(model, features, image, y * image.stride + x)) continue;
        hits.push({ x: x * scale, y: y * scale, w: 24 * scale, h: 24 * scale });
      }
    }
  }
  const groups = [];
  for (const hit of hits) {
    const existing = groups.find(group => iou(group, hit) >= 0.49);
    if (!existing) {
      groups.push({ ...hit, votes: 1 });
      continue;
    }
    existing.votes++;
    for (const key of ['x', 'y', 'w', 'h']) existing[key] += (hit[key] - existing[key]) / existing.votes;
  }
  const regions = [];
  for (const group of groups.sort((a, b) => b.votes - a.votes)) {
    if (group.votes < 4 || regions.length >= 24) break;
    const box = {
      x: group.x / width, y: group.y / height, w: group.w / width, h: group.h / height,
      kind: 'face', score: Math.min(0.89, 0.45 + Math.log2(group.votes) * 0.08), source: 'anime-lbp',
    };
    if (regions.every(other => iou(other, box) < 0.36)) regions.push(box);
  }
  return regions;
}

// Local foreground thresholding recognizes normal and reversed lettering alike.
// The glyph height, baseline and spacing group likely text even without language data.
function textLikeRegions(gray, width, height, large = false) {
  const { sum, stride } = averageIntegral(gray, width, height);
  const mask = new Int8Array(gray.length);
  const radius = Math.max(4, Math.round(height / (large ? 15 : 48)));
  for (let y = 0; y < height; y++) {
    const y0 = Math.max(0, y - radius);
    const y1 = Math.min(height, y + radius + 1);
    for (let x = 0; x < width; x++) {
      const x0 = Math.max(0, x - radius);
      const x1 = Math.min(width, x + radius + 1);
      const total = sum[y1 * stride + x1] + sum[y0 * stride + x0] -
        sum[y0 * stride + x1] - sum[y1 * stride + x0];
      const index = y * width + x;
      const delta = gray[index] - total / ((x1 - x0) * (y1 - y0));
      if (Math.abs(delta) >= (large ? 36 : 29)) mask[index] = Math.sign(delta);
    }
  }
  const queue = new Int32Array(gray.length);
  const glyphs = [];
  for (let index = 0; index < mask.length; index++) {
    const sign = mask[index];
    if (!sign) continue;
    mask[index] = 0;
    queue[0] = index;
    let length = 1;
    const originX = index % width;
    const originY = Math.floor(index / width);
    let lowX = originX;
    let highX = originX;
    let lowY = originY;
    let highY = originY;
    let totalLuma = 0;
    for (let next = 0; next < length; next++) {
      const current = queue[next];
      const y = Math.floor(current / width);
      const x = current % width;
      totalLuma += gray[current];
      lowX = Math.min(lowX, x);
      highX = Math.max(highX, x);
      lowY = Math.min(lowY, y);
      highY = Math.max(highY, y);
      for (let dy = -1; dy <= 1; dy++) {
        const line = y + dy;
        if (line < 0 || line >= height) continue;
        for (let dx = -1; dx <= 1; dx++) {
          const column = x + dx;
          const neighbor = line * width + column;
          if (column < 0 || column >= width || mask[neighbor] !== sign) continue;
          mask[neighbor] = 0;
          queue[length++] = neighbor;
        }
      }
    }
    const w = highX - lowX + 1;
    const h = highY - lowY + 1;
    const density = length / (w * h);
    if (h < (large ? 11 : 5) || h > height * 0.23 || w < 2 || w > h * 2.4 || density < 0.15 || density > 0.93) continue;
    glyphs.push({ x: lowX, y: lowY, w, h, sign, density, luma: totalLuma / length });
  }
  return groupGlyphs(glyphs, width, height);
}

function groupGlyphs(glyphs, width, height) {
  const regions = [];
  glyphs.sort((a, b) => a.x - b.x);
  for (let i = 0; i < glyphs.length; i++) {
    const first = glyphs[i];
    const line = [first];
    let last = first;
    for (let j = i + 1; j < glyphs.length; j++) {
      const glyph = glyphs[j];
      const gap = glyph.x - last.x - last.w;
      if (gap > first.h * 1.05) break;
      if (glyph.sign !== first.sign || gap < -Math.min(last.w, glyph.w) * 0.25) continue;
      const baseline = Math.abs(glyph.y + glyph.h - first.y - first.h);
      if (Math.abs(glyph.luma - first.luma) > 58 || baseline > first.h * 0.29 ||
          glyph.h < first.h * 0.53 || glyph.h > first.h * 1.72) continue;
      line.push(glyph);
      last = glyph;
    }
    if (line.length < 4 || last.x + last.w - first.x < Math.max(first.h * 2.75, width * 0.048)) continue;
    const top = Math.min(...line.map(glyph => glyph.y));
    const bottom = Math.max(...line.map(glyph => glyph.y + glyph.h));
    const filledWidth = line.reduce((total, glyph) => total + glyph.w, 0);
    const totalWidth = last.x + last.w - first.x;
    if (filledWidth / totalWidth < 0.49 || totalWidth / (bottom - top) < 2.8) continue;
    const score = 0.34 + Math.min(line.length, 11) * 0.035 + (bottom - top >= 13 ? 0.06 : 0);
    regions.push({
      x: first.x / width, y: top / height, w: totalWidth / width, h: (bottom - top) / height,
      kind: 'logo', score, source: 'glyph-spacing',
    });
  }
  return regions.sort((a, b) => b.score - a.score).reduce((result, region) => {
    if (result.length < 10 && result.every(previous => iou(previous, region) < 0.33)) result.push(region);
    return result;
  }, []);
}

module.exports = { animeFaces, iou, nativeRegions, overlap, textLikeRegions };
