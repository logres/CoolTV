'use strict';

const assert = require('node:assert/strict');
const test = require('node:test');
const { parseSvg, validatePaths, toSvg } = require('../icons-svg.cjs');

const SVG = content => `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24">${content}</svg>`;
const FILLED = { d: 'M 0 0 L 24 0 L 24 24 Z', fill: 'nonzero', stroke: 0, cap: 'butt', join: 'miter' };

test('读取 XML 声明、注释、文字描述和原始 24px SVG', () => {
  const input = '\uFEFF<?xml version="1.0" encoding="UTF-8"?>\n<!-- 导出图标 -->' + SVG(`
    <title>夜晚 &amp; 天空</title>
    <desc>长方形的右上半边</desc>
    <path d="M&#48;,0H24v24z"/>
  `);
  assert.deepEqual(parseSvg(input), [FILLED]);
  assert.deepEqual(parseSvg('<svg><path d="M0 0H24V24Z"/></svg>'), [FILLED]);
});

test('将非方形视框按长边等比缩放并居中', () => {
  const path = parseSvg('<svg viewBox="-10 20 100 50"><rect x="-10" y="20" width="100" height="50"/></svg>')[0];
  assert.equal(path.d, 'M 0 6 L 24 6 L 24 18 L 0 18 Z');
  const pixelSized = parseSvg('<svg width="48px" height="96px"><rect width="48" height="96"/></svg>')[0];
  assert.equal(pixelSized.d, 'M 6 0 L 18 0 L 18 24 L 6 24 Z');
});

test('解析相对坐标、简写、符号分隔、重复参数及光滑曲线', () => {
  const [path] = parseSvg(SVG('<path d="m1e0 1 1,1h4v3c0 1 1 2 2 3s2 3 3 4q1 0 2-1t3-3z"/>'));
  assert.equal(path.d, 'M 1 1 L 2 2 L 6 2 L 6 5 C 6 6 7 7 8 8 C 9 9 10 11 11 12 Q 12 12 13 11 Q 14 10 16 8 Z');
});

test('把紧凑弧线、圆形、椭圆和圆角矩形转成三次曲线', () => {
  const [arc, circle, ellipse, rect] = parseSvg(SVG(`
    <path fill="none" stroke="#f00" d="M2 12a10 10 0 0120 0"/>
    <circle cx="12" cy="12" r="10"/>
    <ellipse cx="12" cy="12" rx="8" ry="4"/>
    <rect x="2" y="4" width="12" height="9" rx="2"/>
  `));
  assert.equal(arc.d, 'M 2 12 C 2 6.4772 6.4772 2 12 2 C 17.5228 2 22 6.4772 22 12');
  assert.match(circle.d, /^M 22 12 C .* 22 12 Z$/);
  assert.match(ellipse.d, /^M 20 12 C .* 20 12 Z$/);
  assert.match(rect.d, /^M 4 4 L 12 4 C .* 4 4 Z$/);
});

test('支持组合变换、镜像、样式覆盖与继承', () => {
  const paths = parseSvg(SVG(`
    <g style="fill:none;stroke:currentColor;stroke-width:2;stroke-linecap:round;stroke-linejoin:bevel" transform="translate(2 3) rotate(90) scale(.5)">
      <g transform="matrix(1 0 0 -1 0 0)"><line stroke-width="4" style="stroke-width:3" x1="0" y1="3" x2="6" y2="5"/></g>
      <polyline points="0 0, 6 0, 6 12" display="none"/>
    </g>
    <polygon fill-rule="evenodd" points="0,0 5,0 5,5"/>
  `));
  assert.deepEqual(paths, [
    { d: 'M 3.5 3 L 4.5 6', fill: 'none', stroke: 1.5, cap: 'round', join: 'bevel' },
    { ...FILLED, d: 'M 0 0 L 5 0 L 5 5 Z', fill: 'evenodd' },
  ]);
});

test('接受常见的 Lucide 与 Bootstrap 图标结构', () => {
  const circleCheck = `<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" class="lucide lucide-circle-check"><circle cx="12" cy="12" r="10"/><path d="m9 12 2 2 4-4"/></svg>`;
  assert.equal(parseSvg(circleCheck).length, 2);
  const bootstrapCheck = `<svg xmlns="http://www.w3.org/2000/svg" width="16" height="16" fill="currentColor" class="bi bi-check" viewBox="0 0 16 16"><path d="M10.97 4.97a.75.75 0 0 1 1.08 1.04l-4.5 5.625a.75.75 0 0 1-1.08.02L3.477 8.66a.75.75 0 1 1 1.06-1.06l2.45 2.449 3.96-5.078z"/></svg>`;
  assert.equal(parseSvg(bootstrapCheck).length, 1);
});

test('安全拒绝脚本、引用、声明、未知渲染属性和畸形 XML', () => {
  const invalid = [
    '<!DOCTYPE svg [<!ENTITY x SYSTEM "file:///hello">]><svg/>',
    '<?xml-stylesheet href="https://invalid.example/style.css"?><svg/>',
    SVG('<script>alert(1)</script>'),
    SVG('<style>path { fill: red }</style>'),
    SVG('<image href="https://invalid.example/a.png"/>'),
    SVG('<use href="#local"/>'),
    SVG('<path d="M0 0L2 2Z" onclick="run()"/>'),
    SVG('<path d="M0 0L2 2Z" href="https://invalid.example/a.svg"/>'),
    SVG('<path d="M0 0L2 2Z" fill="u&#114;l(https://invalid.example/a.svg)"/>'),
    SVG('<path d="M0 0H24V24Z" fill="url(https://invalid.example/a.svg)" style="fill:black"/>'),
    SVG('<g clip-path="url(#clip)"><circle r="2"/></g>'),
    SVG('<g style="filter: blur(1px)"><circle r="2"/></g>'),
    SVG('<g xmlns="https://invalid.example/svg"><path d="M0 0L2 2Z"/></g>'),
    SVG('<path d="M0 0L2 2Z" d="M1 1Z"/>'),
    SVG('<g><path d="M0 0L2 2Z"/></G>'),
    SVG('<title>&unresolved;</title>'),
    SVG('<title>]]></title>'),
    SVG('<title>&#0;</title>'),
    SVG('<title>&#xD800;</title>'),
    SVG('<g><!-- bad--comment --></g>'),
    SVG('<path d="M0 0L2 2Z"/>') + '<svg/>',
    SVG('<path d="M0 0L2 2Z"/>\u0000'),
  ];
  for (const input of invalid) assert.throws(() => parseSvg(input), /SVG/, input);
});

test('拒绝不支持的几何和外观及实际没有图形的输入', () => {
  const input = [
    '<svg viewBox="0 0 0 2"><circle r="2"/></svg>',
    '<svg viewBox="0 0 24 24" preserveAspectRatio="none"><circle r="2"/></svg>',
    SVG('<circle r="2" transform="scale(2 3)"/>'),
    SVG('<circle r="2" opacity=".5"/>'),
    SVG('<circle r="2" fill="#ff000080"/>'),
    SVG('<path d="M 1 1 A 1 1 0 2 1 2 2"/>'),
    SVG('<path d="M0 0 L2 2Q1Z"/>'),
    SVG('<path d="M0 0 R1 2"/>'),
    SVG('<path d="M0 0 L 257 2 2 0 Z"/>'),
    SVG('<path d="M 0 0 L24 24"/>'),
    SVG('<circle cx="34" cy="34" r="5"/>'),
    SVG('<rect x="0" y="0" width="10" height="10" fill="none"/>'),
    SVG('<rect x="0" y="0" width="10" height="10" fill="rgba(0,0,0,0)"/>'),
    SVG('<line x1="12" x2="12" y1="12" y2="12" stroke="black"/>'),
    SVG('<path fill-rule="evenodd" d="M0 0H24V24H0Z M0 0H24V24H0Z"/>'),
    SVG('<path d="M0 0H24V24H0Z M0 0V24H24V0Z"/>'),
  ];
  for (const svg of input) assert.throws(() => parseSvg(svg), /SVG|图标/, svg);
  assert.equal(parseSvg(SVG('<path d="M2 2h4v1h-4Z" fill="rgb(0 0 0 / 100%)"/>')).length, 1);
  assert.equal(parseSvg(SVG('<line x1="12" x2="12" y1="12" y2="12" stroke="black" stroke-linecap="round"/>')).length, 1);
});

test('封装输出可再次导入，并且拒绝不规范的存储路径', () => {
  const paths = parseSvg(SVG('<path fill="none" stroke="black" stroke-linecap="round" d="M1 1L2 2"/>'));
  assert.deepEqual(parseSvg(toSvg(paths)), paths);
  const editorExport = '<svg viewBox="0 0 24 24" xmlns="http://www.w3.org/2000/svg"><path d="M 0 0 L 5 0 L 0 5 Z" fill="currentColor" fill-rule="nonzero" stroke="none" stroke-width="0" stroke-linecap="butt" stroke-linejoin="miter" /></svg>';
  assert.deepEqual(parseSvg(editorExport), [{ ...FILLED, d: 'M 0 0 L 5 0 L 0 5 Z' }]);
  assert.deepEqual(validatePaths([FILLED]), [FILLED]);
  for (const invalid of [
    { d: 'M 0 0 L 24 0 L 24 24 Z ' }, { d: 'M 0 0 L 24 0 L 24 24 Z\n' },
    { d: 'M 0  0 L 24 0 L 24 24 Z' }, { d: 'M 0 0 l 24 0 L 24 24 Z' },
    { d: 'M 0 0 L 24.00001 0 L 24 24 Z' }, { d: 'M 0 0 L 24e0 0 L 24 24 Z' },
    { d: 'M 0 0 L 257 0 L 24 24 Z' }, { d: 'M 0 0 L 24 0 24 24 Z' },
    { stroke: 25 }, { stroke: NaN }, { stroke: '1' }, { fill: 'red' },
    { cap: 'rounded' }, { join: 'arcs' }, { href: 'https://invalid.example/' },
  ]) assert.throws(() => validatePaths([{ ...FILLED, ...invalid }]), /路径/);
  assert.throws(() => validatePaths([FILLED, { ...FILLED, fill: 'none', stroke: 0 }]), /路径需要填充或描边/);
  assert.throws(() => validatePaths(new Array(1)), /路径/);
});

test('限制 UTF-8 文件大小、嵌套、路径数量和输出字符数', () => {
  assert.throws(() => parseSvg(SVG(`<title>${'雪'.repeat(44000)}</title><circle r="6"/>`)), /128 KiB/);
  assert.throws(() => parseSvg(SVG('<g>'.repeat(33) + '<circle r="6"/>' + '</g>'.repeat(33))), /嵌套/);
  assert.throws(() => parseSvg(SVG('<circle r="6"/>'.repeat(49))), /48/);
  assert.throws(() => validatePaths(Array(49).fill(FILLED)), /48/);
  const long = { ...FILLED, d: `${FILLED.d}${' L 12 12'.repeat(1000)}` };
  assert.throws(() => validatePaths(Array(4).fill(long)), /24576/);
  assert.throws(() => validatePaths([{ ...long, d: long.d.repeat(3) }]), /16384/);
});
