'use strict';

const path = require('node:path');
const { execFile } = require('node:child_process');
const { promisify } = require('node:util');
const { animeFaces, nativeRegions, textLikeRegions, overlap, iou } = require('./composition-vision.cjs');
const run = promisify(execFile);

const {imageTone} = require('./tone.cjs');
const SCREEN = 16 / 9;
const WHITE = '#FFFFFF';
const INK = '#161C2C';
const GRID_W = 40;
const GRID_H = 24;
const RGB_LINEAR = Float32Array.from({ length: 256 }, (_, value) => {
  const channel = value / 255;
  return channel <= 0.04045 ? channel / 12.92 : ((channel + 0.055) / 1.055) ** 2.4;
});
const clamp = (value, min = 0, max = 1) => Math.max(min, Math.min(max, value));
const round = value => Math.round(value * 1000) / 1000;
const luminance = (r, g, b) => 0.2126 * RGB_LINEAR[r] + 0.7152 * RGB_LINEAR[g] + 0.0722 * RGB_LINEAR[b];
const INK_LUMA = luminance(22, 28, 44);

function mirror(rectangles) {
  return rectangles.map(([x, y, w, h, weight]) => [1 - x - w, y, w, h, weight]);
}

const leftRail = [[0.05, 0.07, 0.23, 0.16, 1.18], [0.05, 0.30, 0.22, 0.47, 1], [0.05, 0.82, 0.22, 0.12, 0.9]];
const bottomLeft = [[0.05, 0.84, 0.40, 0.10, 1.4], [0.51, 0.86, 0.19, 0.06, 0.85], [0.74, 0.86, 0.21, 0.06, 0.65]];
const layouts = {
  left: leftRail,
  right: mirror(leftRail),
  'bottom-left': bottomLeft,
  'bottom-right': mirror(bottomLeft),
};

async function decode(posterPath, ffmpeg) {
  const { stdout } = await run(ffmpeg, [
    '-hide_banner', '-nostdin', '-loglevel', 'error', '-threads', '2', '-filter_threads', '1',
    '-i', posterPath, '-map', '0:v:0', '-frames:v', '1',
    '-vf', 'scale=640:400:force_original_aspect_ratio=decrease:flags=area',
    '-c:v', 'ppm', '-f', 'image2pipe', 'pipe:1',
  ], { encoding: 'buffer', maxBuffer: 1024 * 1024, timeout: 10_000, windowsHide: true });
  const header = /^P6\s+(\d+)\s+(\d+)\s+255\r?\n/.exec(stdout.subarray(0, 100).toString('ascii'));
  if (!header) throw new Error('Could not read pixels from the wallpaper preview.');
  const width = Number(header[1]);
  const height = Number(header[2]);
  const rgb = stdout.subarray(header[0].length);
  if (width < 2 || height < 2 || rgb.length !== width * height * 3) {
    throw new Error('The wallpaper preview has invalid dimensions or pixel data.');
  }
  const gray = new Uint8Array(width * height);
  for (let i = 0, offset = 0; i < gray.length; i++, offset += 3) {
    gray[i] = Math.round(0.299 * rgb[offset] + 0.587 * rgb[offset + 1] + 0.114 * rgb[offset + 2]);
  }
  return { rgb, gray, width, height };
}

function scene(frame) {
  const { rgb, gray, width, height } = frame;
  const cells = Array.from({ length: GRID_W * GRID_H }, () =>
    ({ count: 0, r: 0, g: 0, b: 0, luma: 0, luma2: 0, edge: 0, white: 0 }));
  for (let y = 0; y < height; y++) {
    const yt = Math.max(0, y - 1) * width;
    const yb = Math.min(height - 1, y + 1) * width;
    const cellRow = Math.floor(y * GRID_H / height) * GRID_W;
    for (let x = 0; x < width; x++) {
      const i = y * width + x;
      const pos = i * 3;
      const r = rgb[pos];
      const g = rgb[pos + 1];
      const b = rgb[pos + 2];
      const xl = x === 0 ? i : i - 1;
      const xr = x === width - 1 ? i : i + 1;
      const delta = Math.abs(gray[xl] - gray[xr]) + Math.abs(gray[yt + x] - gray[yb + x]);
      const redDelta = Math.abs(rgb[3 * xl] - rgb[3 * xr]) + Math.abs(rgb[3 * (yt + x)] - rgb[3 * (yb + x)]);
      const blueDelta = Math.abs(rgb[3 * xl + 2] - rgb[3 * xr + 2]) + Math.abs(rgb[3 * (yt + x) + 2] - rgb[3 * (yb + x) + 2]);
      const edge = Math.max(delta, 0.65 * Math.max(redDelta, blueDelta));
      const cell = cells[cellRow + Math.floor(x * GRID_W / width)];
      const L = luminance(r, g, b);
      cell.count++;
      cell.r += r;
      cell.g += g;
      cell.b += b;
      cell.luma += L;
      cell.luma2 += L * L;
      cell.edge += Math.min(1, edge / 96);
      if (Math.min(r, g, b) >= 238 && Math.max(r, g, b) - Math.min(r, g, b) <= 13) cell.white++;
    }
  }
  for (let i = 0; i < cells.length; i++) {
    if (cells[i].count) continue;
    const pixelX = Math.floor((i % GRID_W + 0.5) * width / GRID_W);
    const pixelY = Math.floor((Math.floor(i / GRID_W) + 0.5) * height / GRID_H);
    const near = Math.floor(pixelY * GRID_H / height) * GRID_W + Math.floor(pixelX * GRID_W / width);
    cells[i] = { ...cells[near] };
  }
  for (const cell of cells) {
    const { count } = cell;
    for (const key of ['r', 'g', 'b', 'luma', 'luma2', 'edge', 'white']) cell[key] /= count;
    cell.deviation = Math.sqrt(Math.max(0, cell.luma2 - cell.luma ** 2));
  }
  for (let y = 0; y < GRID_H; y++) {
    for (let x = 0; x < GRID_W; x++) {
      const cell = cells[y * GRID_W + x];
      const surrounding = { r: 0, g: 0, b: 0, weight: 0 };
      for (let cy = Math.max(0, y - 4); cy <= Math.min(GRID_H - 1, y + 4); cy++) {
        for (let cx = Math.max(0, x - 4); cx <= Math.min(GRID_W - 1, x + 4); cx++) {
          if (Math.abs(cx - x) <= 1 && Math.abs(cy - y) <= 1) continue;
          const neighbor = cells[cy * GRID_W + cx];
          for (const channel of ['r', 'g', 'b']) surrounding[channel] += neighbor[channel];
          surrounding.weight++;
        }
      }
      const contrast = ['r', 'g', 'b'].reduce((total, channel) =>
        total + (cell[channel] - surrounding[channel] / surrounding.weight) ** 2, 0);
      const center = 1 - 0.28 * Math.abs((x + 0.5) / GRID_W - 0.5) * 2;
      cell.salience = clamp((1.12 * cell.edge + 0.65 * cell.deviation + 0.87 * Math.sqrt(contrast) / 280) * center);
    }
  }
  return cells;
}

function whitePaper(cells) {
  const white = cells.reduce((sum, cell) => sum + cell.white, 0) / cells.length;
  const corners = [[0, 0], [GRID_W - 5, 0], [0, GRID_H - 4], [GRID_W - 5, GRID_H - 4]];
  const cornerWhites = corners.map(([x, y]) => {
    let total = 0;
    for (let j = y; j < y + 4; j++) {
      for (let i = x; i < x + 5; i++) total += cells[j * GRID_W + i].white;
    }
    return total / 20;
  });
  return white >= 0.26 && cornerWhites.filter(value => value > 0.78).length >= 3;
}

function sanitizeRegions(regions, content) {
  const result = [];
  for (const item of regions) {
    if (!['face', 'person', 'text', 'logo'].includes(item.kind)) continue;
    if (!['x', 'y', 'w', 'h', 'score'].every(key => Number.isFinite(item[key]))) continue;
    const x = clamp(item.x);
    const y = clamp(item.y);
    const w = clamp(item.x + item.w) - x;
    const h = clamp(item.y + item.h) - y;
    if (w < 0.008 || h < 0.008) continue;
    const region = { ...item, x, y, w, h, score: clamp(item.score) };
    if (item.kind === 'logo' && region.score < 0.57) continue;
    const centerCell = sceneCell(content, x + w / 2, y + h / 2);
    if (item.kind === 'face' && centerCell.white > 0.95) continue;
    const isText = kind => kind === 'text' || kind === 'logo';
    const same = result.find(previous => {
      if (previous.kind !== region.kind && !(isText(previous.kind) && isText(region.kind))) return false;
      const intersection = overlap(previous, region);
      return iou(previous, region) > 0.39 || intersection / Math.min(previous.w * previous.h, w * h) > 0.78;
    });
    if (same && same.kind === 'face' && same.source !== region.source) {
      same.score = Math.min(0.99, Math.max(same.score, region.score) + 0.10);
      same.source = 'windows-face+anime-lbp';
    } else if (!same) {
      result.push(region);
    }
  }
  return result;
}

function titleNeighborhoods(regions, cells) {
  // A paired subtitle often survives resampling as two glyph runs even if OCR fails.
  // Both kinds must pass the same line alignment and dense-letter tests below.
  const text = regions.filter(region =>
    ((region.kind === 'text' && region.score >= 0.79) ||
      (region.kind === 'logo' && region.source === 'glyph-spacing' && region.score >= 0.75)) &&
    region.w > 0.078 && region.h < 0.08 && region.y < 0.7);
  const titles = [];
  for (const first of text) {
    const next = text.find(line => {
      if (line === first || line.y <= first.y) return false;
      const gap = line.y - first.y - first.h;
      const sharedWidth = Math.min(line.x + line.w, first.x + first.w) - Math.max(line.x, first.x);
      return gap > -0.005 && gap < first.h * 0.76 && sharedWidth > Math.min(first.w, line.w) * 0.74 &&
        line.h < first.h * 1.8 && line.h > first.h * 0.55;
    });
    if (!next) continue;
    // Some title lockups have readable small lines under lettering OCR misses.
    // Search above the paired lines for a contiguous patch of dense strokes.
    const width = Math.max(first.w, next.w);
    const x0 = clamp(Math.min(first.x, next.x) - 0.93 * width);
    const x1 = clamp(Math.max(first.x + first.w, next.x + next.w) + width * 0.19);
    const y0 = clamp(first.y - Math.min(0.33, first.h * 8.5));
    const y1 = first.y;
    let margin = x1;
    let farEdge = x0;
    let top = y1;
    let active = 0;
    let count = 0;
    for (let row = Math.floor(y0 * GRID_H); row < Math.ceil(y1 * GRID_H); row++) {
      for (let column = Math.floor(x0 * GRID_W); column < Math.ceil(x1 * GRID_W); column++) {
        const cell = cells[row * GRID_W + column];
        count++;
        if (cell.edge < 0.105 || cell.deviation < 0.092 || cell.salience < 0.27) continue;
        active++;
        margin = Math.min(margin, column / GRID_W);
        farEdge = Math.max(farEdge, (column + 1) / GRID_W);
        top = Math.min(top, row / GRID_H);
      }
    }
    if (active < 7 || active / count < 0.12 || y1 - top < first.h * 2.1 || farEdge - margin < width * 0.7) continue;
    const bottom = next.y + next.h;
    titles.push({
      x: margin, y: top, w: farEdge - margin, h: bottom - top, score: 0.72, kind: 'logo', source: 'ocr-title-neighborhood',
    });
  }
  return titles;
}

// Faces predict a lower-confidence upper-body envelope. Its influence is
// restricted to visually active pixels, so empty space below faces stays useful.
function bodyRegions(regions, aspect) {
  return regions.filter(region => region.kind === 'face' && region.score >= 0.62)
    .filter(face => !regions.some(region => region.kind === 'person' && overlap(face, region) / (face.w * face.h) > 0.7))
    .map(face => {
      const shoulderWidth = Math.min(0.6, Math.max(face.w * 1.8, face.h / aspect * 1.25));
      const center = face.x + face.w / 2;
      const x = clamp(center - shoulderWidth / 2);
      const y = clamp(face.y + face.h * 0.72);
      return {
        x, y, w: clamp(center + shoulderWidth / 2) - x, h: Math.min(1 - y, face.h * 1.6),
        kind: 'person', source: 'face-envelope', score: face.score * 0.58,
      };
    }).filter(region => region.w * region.h > 0.0004);
}

function regionHint(cells) {
  const peaks = [];
  for (let y = 2; y < GRID_H - 2; y++) {
    for (let x = 2; x < GRID_W - 2; x++) {
      let sum = 0;
      for (let j = -2; j <= 2; j++) {
        for (let i = -2; i <= 2; i++) sum += cells[(y + j) * GRID_W + x + i].salience;
      }
      if (sum / 25 > 0.20) peaks.push({
        x: (x - 2) / GRID_W, y: (y - 2) / GRID_H, w: 5 / GRID_W, h: 5 / GRID_H,
        kind: 'salience', score: clamp(sum / 12.5), source: 'local-contrast',
      });
    }
  }
  const result = [];
  for (const peak of peaks.sort((a, b) => b.score - a.score)) {
    if (result.length >= 4) break;
    if (result.every(other => iou(other, peak) < 0.12)) result.push(peak);
  }
  return result;
}

function sceneCell(cells, x, y) {
  return cells[Math.floor(clamp(y, 0, 0.9999) * GRID_H) * GRID_W + Math.floor(clamp(x, 0, 0.9999) * GRID_W)];
}

// The rail ends at 28% of the display. Count the existing blank margin toward
// that space, allowing a 1% gutter. A few noisy JPEG pixels don't end a margin.
function paperScale(cells, layout, aspect) {
  for (let edge = 0; edge < GRID_W; edge++) {
    const column = layout === 'right' ? GRID_W - 1 - edge : edge;
    let ink = 0;
    for (let row = 0; row < GRID_H; row++) ink += 1 - cells[row * GRID_W + column].white;
    if (ink < 0.20) continue;
    const width = 0.71 / (1 - edge / GRID_W);
    return aspect / SCREEN <= width ? 100 : clamp(Math.floor(100 * width), 70, 100);
  }
  return 100;
}

function pictureBox(aspect, fit, layout, scale) {
  const ratio = aspect / SCREEN;
  const available = fit === 'paper' ? scale / 100 : 1;
  const w = fit === 'cover' ? Math.max(1, ratio) : Math.min(available, ratio);
  const h = w / ratio;
  if (fit === 'paper') return { x: layout === 'left' ? 1 - w : 0, y: (1 - h) * 0.38, w, h };
  return { x: (1 - w) / 2, y: (1 - h) / 2, w, h };
}

function fitFor(aspect, cells, regions) {
  if (Math.abs(Math.log(aspect / SCREEN)) > Math.log(1.23)) return 'contain';
  const cover = pictureBox(aspect, 'cover');
  const visible = {
    x: -cover.x / cover.w, y: -cover.y / cover.h, w: 1 / cover.w, h: 1 / cover.h,
  };
  if (regions.some(region => {
    if (!['face', 'text', 'logo', 'person'].includes(region.kind) || region.score < 0.66) return false;
    const area = region.w * region.h;
    return overlap(region, visible) / area < 0.82;
  })) return 'contain';
  let total = 0;
  let cropped = 0;
  for (let x = 0; x < GRID_W; x++) {
    for (let y = 0; y < GRID_H; y++) {
      const cell = { x: x / GRID_W, y: y / GRID_H, w: 1 / GRID_W, h: 1 / GRID_H };
      const strength = cells[y * GRID_W + x].salience;
      total += strength;
      cropped += strength * (1 - overlap(cell, visible) * GRID_W * GRID_H);
    }
  }
  return cropped > total * 0.10 && total > 0.5 ? 'contain' : 'cover';
}

function backdropSample(cells, box, fit, x, y) {
  const u = (x - box.x) / box.w;
  const v = (y - box.y) / box.h;
  if (u >= 0 && u < 1 && v >= 0 && v < 1) return sceneCell(cells, u, v);
  if (fit === 'paper') return { luma: 1, deviation: 0, salience: 0 };
  // The contain matte shows a blurred cover copy behind the complete image.
  const sample = sceneCell(cells, u, v);
  return { luma: sample.luma, deviation: sample.deviation * 0.25, salience: 0.03 };
}

function measureText(samples, bottom) {
  let preference;
  for (const foreground of [WHITE, INK]) {
    const brightness = foreground === INK ? 1 : luminance(16, 21, 34) ** (1 / 2.2);
    let shade;
    let grade;
    for (shade = 0; shade <= 90; shade += 3) {
      let pass = 0;
      let total = 0;
      for (const sample of samples) {
        // Match the falloff of the gradient where foreground controls actually sit.
        const opacity = shade / 100 * sample.shadeSupport;
        const base = clamp(sample.luma + (foreground === INK ? -0.55 : 0.55) * sample.deviation);
        // CSS alpha compositing is in sRGB. This approximation models that curve
        // from linear light and errs slightly toward a denser mask.
        const mixed = (base ** (1 / 2.2) * (1 - opacity) + brightness * opacity) ** 2.2;
        const ratio = foreground === INK ? (mixed + 0.05) / (INK_LUMA + 0.05) : 1.05 / (mixed + 0.05);
        if (ratio >= 4.5) pass += sample.weight;
        total += sample.weight;
      }
      grade = pass / total;
      if (grade >= 0.90) break;
    }
    const needed = Math.min(90, shade);
    const cost = needed / 100 + (1 - grade) * 1.35 + (foreground === INK ? (bottom ? 0.20 : 0.095) : 0);
    if (!preference || cost < preference.cost) preference = { foreground, shade: needed, cost, contrastCoverage: grade };
  }
  return preference;
}

function scoreLayout(layout, fit, aspect, cells, regions) {
  const scale = fit === 'paper' ? paperScale(cells, layout, aspect) : undefined;
  const box = pictureBox(aspect, fit, layout, scale);
  const rectangles = layouts[layout];
  const bottom = layout.startsWith('bottom');
  const samples = [];
  let activity = 0;
  let activityWeight = 0;
  for (const [x, y, w, h, weight] of rectangles) {
    for (let j = 0; j < 8; j++) {
      for (let i = 0; i < 12; i++) {
        const u = x + w * (i + 0.5) / 12;
        const v = y + h * (j + 0.5) / 8;
        const sample = backdropSample(cells, box, fit, u, v);
        const position = bottom ? 1 - v : layout === 'right' ? 1 - u : u;
        const [stop, mid, end] = bottom ? [0.10, 0.72, 0.28] : [0.19, 0.69, 0.46];
        const shadeSupport = position < stop ? 1 - (1 - mid) * position / stop
          : clamp(mid * (end - position) / (end - stop));
        samples.push({ luma: sample.luma, deviation: sample.deviation, weight, shadeSupport });
        activity += sample.salience * weight * (0.65 + w * 1.1 + h * 0.6);
        activityWeight += weight;
      }
    }
  }
  let faceConflict = 0;
  let textConflict = 0;
  let bodyConflict = 0;
  for (const region of regions) {
    const display = { x: box.x + region.x * box.w, y: box.y + region.y * box.h, w: region.w * box.w, h: region.h * box.h };
    let contact = 0;
    for (const [x, y, w, h, weight] of rectangles) {
      contact += overlap(display, { x, y, w, h }) * Math.max(0.76, weight);
    }
    const fraction = clamp(contact / (display.w * display.h));
    if (region.kind === 'face') faceConflict += fraction * region.score * clamp(display.w / 0.055, 0.27, 1.35);
    if (region.kind === 'text' || region.kind === 'logo') {
      textConflict += fraction * region.score * clamp(display.w / 0.16, 0.11, 1.1) * clamp(display.h / 0.030, 0.17, 1.1);
    }
    if (region.kind === 'person') {
      const activity = sceneCell(cells, region.x + region.w / 2, region.y + region.h / 2).salience;
      const scale = region.source === 'pphumanseg' ? 1.14 : 0.85;
      bodyConflict += fraction * region.score * (0.25 + 2.3 * activity) * scale;
    }
  }
  const readable = fit === 'paper' ? { foreground: INK, shade: 0, cost: 0, contrastCoverage: 1 } : measureText(samples, bottom);
  const detail = activity / activityWeight;
  // If both sides are clear, favour one that can keep more of the native size.
  const sizeCost = scale ? (100 - scale) * 0.005 : 0;
  const score = sizeCost + 1.82 * detail + 1.26 * Math.min(1.7, faceConflict) + 1.15 * Math.min(1.6, textConflict) +
    0.47 * Math.min(1.6, bodyConflict) + 0.27 * readable.cost + (bottom ? 0.15 : 0);
  return { score, detail, faceConflict, textConflict, bodyConflict, ...readable };
}

function hsv(r, g, b) {
  const max = Math.max(r, g, b);
  const min = Math.min(r, g, b);
  const d = max - min;
  let hue = 0;
  if (d) {
    if (max === r) hue = (g - b) / d;
    else if (max === g) hue = (b - r) / d + 2;
    else hue = (r - g) / d + 4;
  }
  return { hue: (hue + 6) % 6, saturation: max ? d / max : 0, value: max / 255 };
}

function swatch(hue, saturation, value) {
  const wave = offset => {
    const p = ((offset + hue) % 6 + 6) % 6;
    return Math.round(255 * value * (1 - saturation * Math.max(0, Math.min(p, 4 - p, 1))));
  };
  return '#' + [wave(5), wave(3), wave(1)].map(byte => byte.toString(16).padStart(2, '0')).join('').toUpperCase();
}

function paletteFor(frame, cells, paper) {
  const { rgb, width, height } = frame;
  const bins = Array.from({ length: 24 }, () => ({ score: 0, s: 0, v: 0, cos: 0, sin: 0, count: 0 }));
  const whiteAround = cells.map((cell, index) => {
    if (!paper) return 0;
    const x = index % GRID_W;
    const y = Math.floor(index / GRID_W);
    let white = 0;
    let count = 0;
    for (let j = Math.max(0, y - 2); j <= Math.min(GRID_H - 1, y + 2); j++) {
      for (let i = Math.max(0, x - 2); i <= Math.min(GRID_W - 1, x + 2); i++) {
        white += cells[j * GRID_W + i].white;
        count++;
      }
    }
    return white / count;
  });
  for (let y = 1; y < height; y += 2) {
    for (let x = 1; x < width; x += 2) {
      const offset = (y * width + x) * 3;
      const { hue, saturation, value } = hsv(rgb[offset], rgb[offset + 1], rgb[offset + 2]);
      if (saturation < 0.20 || value < 0.19) continue;
      const bin = bins[Math.round(hue * 4) % bins.length];
      const surroundings = whiteAround[Math.floor(y * GRID_H / height) * GRID_W + Math.floor(x * GRID_W / width)];
      const weight = saturation ** (paper ? 5.8 : 1.6) * (0.45 + value * 0.55) * (1 + 6 * surroundings ** 2);
      const angle = hue / 6 * Math.PI * 2;
      bin.count++;
      bin.score += weight;
      bin.s += saturation * weight;
      bin.v += value * weight;
      bin.cos += Math.cos(angle) * weight;
      bin.sin += Math.sin(angle) * weight;
    }
  }
  const picked = [];
  const chosen = [];
  const merged = bins.map((bin, index) => {
    const blend = { ...bin };
    for (const offset of [-1, 1]) {
      const neighbor = bins[(index + offset + bins.length) % bins.length];
      for (const key in blend) blend[key] += neighbor[key] * 0.43;
    }
    return { index, ...blend };
  }).sort((a, b) => b.score - a.score);
  const minimum = Math.max(5, width * height / 4 * (paper ? 0.0007 : 0.0013));
  for (const bin of merged) {
    if (bin.count < minimum || bin.score < merged[0].score * 0.07 || picked.length >= 5) continue;
    const close = picked.some(other => Math.min(Math.abs(other - bin.index), bins.length - Math.abs(other - bin.index)) < 3);
    if (close) continue;
    picked.push(bin.index);
    const hue = (Math.atan2(bin.sin, bin.cos) / (2 * Math.PI) * 6 + 6) % 6;
    const saturation = clamp(bin.s / bin.score, paper ? 0.53 : 0.38, 0.87);
    const value = clamp(bin.v / bin.score, paper ? 0.52 : 0.72, paper ? 0.77 : 0.99);
    chosen.push(swatch(hue, saturation, value));
  }
  const neutral = paper ? INK : WHITE;
  return [...new Set([...chosen, neutral])];
}

async function analyze(posterPath, { ffmpeg = 'ffmpeg', windowsVision = true, allowPaper = true } = {}) {
  if (typeof posterPath !== 'string' || !path.isAbsolute(posterPath)) {
    throw new TypeError('A local absolute wallpaper preview path is required.');
  }
  const [frame, native] = await Promise.all([
    decode(posterPath, ffmpeg),
    nativeRegions(posterPath, windowsVision),
  ]);
  const aspect = frame.width / frame.height;
  const cells = scene(frame);
  const anime = animeFaces(frame.gray, frame.width, frame.height);
  const shapes = [...textLikeRegions(frame.gray, frame.width, frame.height, true),
    ...textLikeRegions(frame.gray, frame.width, frame.height)].sort((a, b) => b.score - a.score);
  const regions = sanitizeRegions([...native.regions, ...anime.regions, ...shapes], cells);
  regions.push(...titleNeighborhoods(regions, cells));
  regions.push(...bodyRegions(regions, aspect));
  const paperEligible = allowPaper && whitePaper(cells);
  const fit = paperEligible ? 'paper' : fitFor(aspect, cells, regions);
  const ranked = Object.keys(layouts).map(layout => ({
    layout, ...scoreLayout(layout, fit === 'paper' && layout.startsWith('bottom') ? 'cover' : fit, aspect, cells, regions),
  }));
  const rails = ranked.filter(option => !option.layout.startsWith('bottom'));
  const highDetailRails = rails.every(option => option.detail > 0.49);
  const obstructedTitle = rails.some(option => option.textConflict > 0.27) && rails.every(option => option.detail > 0.35);
  const bottomAdjustment = highDetailRails ? 0.16 : obstructedTitle ? 0.13 : 0;
  for (const option of ranked.filter(candidate => candidate.layout.startsWith('bottom'))) {
    option.score = Math.max(0, option.score - bottomAdjustment);
  }
  const eligible = ranked.filter(option => !(paperEligible && option.layout.startsWith('bottom')));
  const bestScore = eligible.reduce((best, option) => option.score < best.score ? option : best);
  // Millimetric shifts in scale or JPEG detail should not emit opposite sides
  // when both sides of the same layout type are effectively tied.
  const sameForm = option => option.layout.startsWith('bottom') === bestScore.layout.startsWith('bottom');
  const best = eligible.find(option => sameForm(option) && option.score <= bestScore.score + 0.038);
  const palette = paletteFor(frame, cells, paperEligible);
  return {
    layout: best.layout, foreground: best.foreground, accent: palette[0], shade: best.shade, fit, mode: 'auto',
    tone: imageTone(frame.rgb),
    ...(paperEligible ? {desktopScale: paperScale(cells, best.layout, aspect)} : {}),
    palette, paperEligible,
    scores: Object.fromEntries(ranked.map(option => [option.layout, round(option.score)])),
    regions: [...regions, ...regionHint(cells)].map(region => ({
      ...region, x: round(region.x), y: round(region.y),
      w: round(round(region.x + region.w) - round(region.x)),
      h: round(round(region.y + region.h) - round(region.y)), score: round(region.score),
    })),
    diagnostics: {
      engines: { windowsFace: native.faces, windowsOcr: native.ocr, personSegmentation: native.person, animeLbp: anime.available },
      layoutMeasures: Object.fromEntries(ranked.map(({ layout, ...option }) => [layout, {
        detail: round(option.detail), face: round(option.faceConflict), text: round(option.textConflict),
        person: round(option.bodyConflict), contrastCoverage: round(option.contrastCoverage),
      }])),
    },
  };
}

async function posterTone(posterPath,ffmpeg) {
  return imageTone((await decode(posterPath,ffmpeg)).rgb);
}
module.exports = { analyze, posterTone };
