'use strict';

const MAX_XML_BYTES = 128 * 1024;
const MAX_PATHS = 48;
const MAX_PATH_CHARS = 16384;
const MAX_ICON_CHARS = 24576;
const MAX_SOURCE_NUMBER = 1e12;
const MAX_COMMANDS = 8192;
const SVG_NS = 'http://www.w3.org/2000/svg';
const IDENTITY = [1, 0, 0, 1, 0, 0];
const XML_SPACE = /[\t\n\r ]/;
const NUMBER_SOURCE = '[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?';
const RAW_NUMBER = new RegExp(NUMBER_SOURCE, 'y');
const LENGTH = new RegExp(`^(${NUMBER_SOURCE})(?:px)?$`);
const NAME = /[A-Za-z_][A-Za-z0-9_.:-]*/y;
const PATH_COMMANDS = /^[MmZzLlHhVvCcSsQqTtAa]$/;
const PATH_ARITY = { M: 2, L: 2, Q: 4, C: 6, Z: 0 };
const PATH_KEYS = ['d', 'fill', 'stroke', 'cap', 'join'];
const FILLS = new Set(['nonzero', 'evenodd', 'none']);
const CAPS = new Set(['round', 'butt', 'square']);
const JOINS = new Set(['round', 'bevel', 'miter']);
const SHAPES = {
  path: ['d'],
  circle: ['cx', 'cy', 'r'],
  ellipse: ['cx', 'cy', 'rx', 'ry'],
  rect: ['x', 'y', 'width', 'height', 'rx', 'ry'],
  line: ['x1', 'y1', 'x2', 'y2'],
  polyline: ['points'],
  polygon: ['points'],
};
const PRESENTATION = new Set([
  'color', 'fill', 'fill-rule', 'fill-opacity', 'stroke', 'stroke-width',
  'stroke-linecap', 'stroke-linejoin', 'stroke-miterlimit', 'stroke-opacity',
  'opacity', 'display', 'visibility',
]);
const ROOT_ATTRIBUTES = new Set(['xmlns', 'xmlns:xlink', 'width', 'height', 'viewBox', 'preserveAspectRatio', 'version']);
const PASSIVE_ATTRIBUTES = new Set(['id', 'class', 'role', 'focusable', 'tabindex']);
const COLOR_NAMES = new Set(`
  aliceblue antiquewhite aqua aquamarine azure beige bisque black blanchedalmond blue blueviolet
  brown burlywood cadetblue chartreuse chocolate coral cornflowerblue cornsilk crimson cyan
  darkblue darkcyan darkgoldenrod darkgray darkgreen darkgrey darkkhaki darkmagenta darkolivegreen
  darkorange darkorchid darkred darksalmon darkseagreen darkslateblue darkslategray darkslategrey
  darkturquoise darkviolet deeppink deepskyblue dimgray dimgrey dodgerblue firebrick floralwhite
  forestgreen fuchsia gainsboro ghostwhite gold goldenrod gray green greenyellow grey honeydew
  hotpink indianred indigo ivory khaki lavender lavenderblush lawngreen lemonchiffon lightblue
  lightcoral lightcyan lightgoldenrodyellow lightgray lightgreen lightgrey lightpink lightsalmon
  lightseagreen lightskyblue lightslategray lightslategrey lightsteelblue lightyellow lime
  limegreen linen magenta maroon mediumaquamarine mediumblue mediumorchid mediumpurple
  mediumseagreen mediumslateblue mediumspringgreen mediumturquoise mediumvioletred midnightblue
  mintcream mistyrose moccasin navajowhite navy oldlace olive olivedrab orange orangered orchid
  palegoldenrod palegreen paleturquoise palevioletred papayawhippuff peachpuff peru pink plum
  powderblue purple rebeccapurple red rosybrown royalblue saddlebrown salmon sandybrown seagreen
  seashell sienna silver skyblue slateblue slategray slategrey snow springgreen steelblue tan teal
  thistle tomato turquoise violet wheat white whitesmoke yellow yellowgreen`.trim().split(/\s+/));

function fail(message) {
  throw new Error(message);
}

function sourceNumber(value) {
  const result = Number(value);
  if (!Number.isFinite(result) || Math.abs(result) > MAX_SOURCE_NUMBER) fail('SVG 数值超出允许范围');
  return result;
}

function skipSpace(input, index) {
  while (index < input.length && XML_SPACE.test(input[index])) index++;
  return index;
}

function length(value, name, fallback = 0) {
  if (value === undefined) return fallback;
  const match = LENGTH.exec(value);
  if (!match) fail(`SVG 的 ${name} 必须使用数字或 px 单位`);
  return sourceNumber(match[1]);
}

function readNumber(reader, allowComma = true, flag = false) {
  let index = skipSpace(reader.input, reader.index);
  if (allowComma && reader.input[index] === ',') index = skipSpace(reader.input, index + 1);
  if (flag) {
    const value = reader.input[index];
    if (value !== '0' && value !== '1') fail('SVG 弧线标志必须为 0 或 1');
    reader.index = index + 1;
    return Number(value);
  }
  RAW_NUMBER.lastIndex = index;
  const match = RAW_NUMBER.exec(reader.input);
  if (!match) fail('SVG 数值或路径参数不完整');
  reader.index = RAW_NUMBER.lastIndex;
  return sourceNumber(match[0]);
}

function numberList(input, max) {
  const reader = { input, index: 0 };
  const values = [];
  while (skipSpace(input, reader.index) < input.length) {
    if (values.length >= max) fail('SVG 数值数量超过上限');
    values.push(readNumber(reader, values.length > 0));
  }
  return values;
}

function multiply([a, b, c, d, e, f], [g, h, i, j, k, l]) {
  const matrix = [a*g + c*h, b*g + d*h, a*i + c*j, b*i + d*j, a*k + c*l + e, b*k + d*l + f];
  if (matrix.some(value => !Number.isFinite(value) || Math.abs(value) > 1e24)) fail('SVG 变换超出允许范围');
  return matrix;
}

function transformMatrix(input) {
  let matrix = IDENTITY;
  let index = 0;
  let count = 0;
  while ((index = skipSpace(input, index)) < input.length) {
    if (++count > 32) fail('SVG 变换数量超过上限');
    NAME.lastIndex = index;
    const name = NAME.exec(input)?.[0];
    const start = name && skipSpace(input, NAME.lastIndex);
    const end = start && input.indexOf(')', start + 1);
    if (!name || input[start] !== '(' || end < 0) fail('SVG 变换语法无效');
    const values = numberList(input.slice(start + 1, end), 6);
    const [x, y, z] = values;
    let next;
    switch (name) {
      case 'translate':
        if (values.length === 1 || values.length === 2) next = [1, 0, 0, 1, x, y ?? 0];
        break;
      case 'scale':
        if (values.length === 1 || values.length === 2) next = [x, 0, 0, y ?? x, 0, 0];
        break;
      case 'rotate':
        if (values.length === 1 || values.length === 3) {
          const angle = (x % 360) * Math.PI / 180;
          const cos = Math.cos(angle);
          const sin = Math.sin(angle);
          const cx = y ?? 0;
          const cy = z ?? 0;
          next = [cos, sin, -sin, cos, cx - cos*cx + sin*cy, cy - sin*cx - cos*cy];
        }
        break;
      case 'matrix':
        if (values.length === 6) next = values;
        break;
      default:
        fail(`SVG 变换 ${name} 不受支持`);
    }
    if (!next) fail(`SVG 变换 ${name} 的参数不完整`);
    const [a, b, c, d] = next;
    const scaleX = Math.hypot(a, b);
    const scaleY = Math.hypot(c, d);
    if (Math.abs(scaleX - scaleY) > Math.max(scaleX, scaleY) * 1e-5 ||
      Math.abs(a*c + b*d) > scaleX * scaleY * 1e-5) fail('SVG 仅支持等比变换、旋转和镜像');
    matrix = multiply(matrix, next);
    index = skipSpace(input, end + 1);
    if (input[index] === ',') {
      index = skipSpace(input, index + 1);
      if (index === input.length) fail('SVG 变换语法无效');
    }
  }
  if (!count) fail('SVG 变换不能为空');
  return matrix;
}

function arcCurves(x, y, rx, ry, rotation, large, sweep, endX, endY) {
  if (x === endX && y === endY) return [];
  rx = Math.abs(rx);
  ry = Math.abs(ry);
  if (rx === 0 || ry === 0) return [['L', endX, endY]];

  // Convert the endpoint definition to a center and angles in the ellipse's axes.
  const angle = (rotation % 360) * Math.PI / 180;
  const cos = Math.cos(angle);
  const sin = Math.sin(angle);
  const dx = (x - endX) / 2;
  const dy = (y - endY) / 2;
  let localX = (cos*dx + sin*dy) / rx;
  let localY = (-sin*dx + cos*dy) / ry;
  const ratio = Math.hypot(localX, localY);
  if (!Number.isFinite(ratio)) fail('SVG 弧线的半径超出允许范围');
  if (ratio > 1) {
    rx *= ratio;
    ry *= ratio;
    localX /= ratio;
    localY /= ratio;
  }
  const radius = Math.hypot(localX, localY);
  if (!radius) return [['L', endX, endY]];
  const side = (large === sweep ? -1 : 1) * Math.sqrt(Math.max(0, 1 - radius*radius));
  const centerX = side * (localY / radius);
  const centerY = -side * (localX / radius);
  const originX = (x + endX)/2 + cos*rx*centerX - sin*ry*centerY;
  const originY = (y + endY)/2 + sin*rx*centerX + cos*ry*centerY;
  const startAngle = Math.atan2(localY - centerY, localX - centerX);
  const endAngle = Math.atan2(-localY - centerY, -localX - centerX);
  let sweepAngle = endAngle - startAngle;
  if (sweep && sweepAngle < 0) sweepAngle += 2 * Math.PI;
  if (!sweep && sweepAngle > 0) sweepAngle -= 2 * Math.PI;
  if (!sweepAngle && large) sweepAngle = (sweep ? 2 : -2) * Math.PI;
  if (!sweepAngle) return [['L', endX, endY]];

  const count = Math.ceil(Math.abs(sweepAngle) / (Math.PI / 2));
  const step = sweepAngle / count;
  const tangent = (4 / 3) * Math.tan(step / 4);
  const point = (u, v) => [originX + cos*rx*u - sin*ry*v, originY + sin*rx*u + cos*ry*v];
  const curves = [];
  for (let i = 0; i < count; i++) {
    const from = startAngle + i*step;
    const to = from + step;
    const ax = Math.cos(from);
    const ay = Math.sin(from);
    const bx = Math.cos(to);
    const by = Math.sin(to);
    curves.push(['C', ...point(ax - tangent*ay, ay + tangent*ax),
      ...point(bx + tangent*by, by - tangent*bx), ...(i === count - 1 ? [endX, endY] : point(bx, by))]);
  }
  return curves;
}

function pathCommands(input) {
  const reader = { input, index: 0 };
  const commands = [];
  let active = '';
  let previous = '';
  let x = 0;
  let y = 0;
  let startX = 0;
  let startY = 0;
  let controlX = 0;
  let controlY = 0;
  while ((reader.index = skipSpace(input, reader.index)) < input.length) {
    const explicit = PATH_COMMANDS.test(input[reader.index]);
    if (explicit) active = input[reader.index++];
    const type = active.toUpperCase();
    if (!active || (!commands.length && type !== 'M') || (!explicit && type === 'Z')) fail('SVG 路径必须从 M 开始，且每段需要有效命令');
    const relative = active !== type;
    let allowComma = !explicit;
    const number = (flag = false) => {
      const value = readNumber(reader, allowComma, flag);
      allowComma = true;
      return value;
    };
    const nextX = () => number() + (relative ? x : 0);
    const nextY = () => number() + (relative ? y : 0);
    let command;
    switch (type) {
      case 'M':
      case 'L':
        command = [type, nextX(), nextY()];
        if (type === 'M') {
          [, startX, startY] = command;
          active = relative ? 'l' : 'L';
        }
        break;
      case 'H':
        command = ['L', nextX(), y];
        break;
      case 'V':
        command = ['L', x, nextY()];
        break;
      case 'C':
        command = ['C', nextX(), nextY(), nextX(), nextY(), nextX(), nextY()];
        controlX = command[3];
        controlY = command[4];
        break;
      case 'S':
        command = ['C', /^[CS]$/.test(previous) ? 2*x - controlX : x,
          /^[CS]$/.test(previous) ? 2*y - controlY : y, nextX(), nextY(), nextX(), nextY()];
        controlX = command[3];
        controlY = command[4];
        break;
      case 'Q':
        command = ['Q', nextX(), nextY(), nextX(), nextY()];
        controlX = command[1];
        controlY = command[2];
        break;
      case 'T':
        command = ['Q', /^[QT]$/.test(previous) ? 2*x - controlX : x,
          /^[QT]$/.test(previous) ? 2*y - controlY : y, nextX(), nextY()];
        controlX = command[1];
        controlY = command[2];
        break;
      case 'A': {
        const rx = number();
        const ry = number();
        const rotation = number();
        const large = number(true);
        const sweep = number(true);
        const endX = nextX();
        const endY = nextY();
        commands.push(...arcCurves(x, y, rx, ry, rotation, large, sweep, endX, endY));
        x = endX;
        y = endY;
        break;
      }
      case 'Z':
        command = ['Z'];
        x = startX;
        y = startY;
        break;
      default:
        fail('SVG 路径包含无效命令');
    }
    if (command) {
      commands.push(command);
      if (command.length > 1) [x, y] = command.slice(-2);
    }
    if (commands.length > MAX_COMMANDS) fail('SVG 路径命令过多');
    previous = type;
  }
  return commands;
}

function shapeCommands(name, attrs) {
  const value = key => length(attrs[key], key);
  if (name === 'path') return pathCommands(attrs.d ?? '');
  if (name === 'line') return [['M', value('x1'), value('y1')], ['L', value('x2'), value('y2')]];
  if (name === 'polygon' || name === 'polyline') {
    const points = numberList(attrs.points ?? '', 2 * MAX_COMMANDS);
    if (points.length % 2) fail('SVG points 属性必须使用成对坐标');
    const commands = [];
    for (let i = 0; i < points.length; i += 2) commands.push([i ? 'L' : 'M', points[i], points[i + 1]]);
    if (name === 'polygon' && commands.length) commands.push(['Z']);
    return commands;
  }
  if (name === 'circle' || name === 'ellipse') {
    const x = value('cx');
    const y = value('cy');
    const rx = value(name === 'circle' ? 'r' : 'rx');
    const ry = name === 'circle' ? rx : value('ry');
    if (rx < 0 || ry < 0) fail('SVG 的圆或椭圆半径不能为负数');
    if (!rx || !ry) return [];
    return [['M', x + rx, y], ...arcCurves(x + rx, y, rx, ry, 0, 0, 1, x - rx, y),
      ...arcCurves(x - rx, y, rx, ry, 0, 0, 1, x + rx, y), ['Z']];
  }

  const x = value('x');
  const y = value('y');
  const w = value('width');
  const h = value('height');
  if (w < 0 || h < 0) fail('SVG 矩形的宽度和高度不能为负数');
  let rx = length(attrs.rx, 'rx', value('ry'));
  let ry = length(attrs.ry, 'ry', rx);
  if (rx < 0 || ry < 0) fail('SVG 的矩形圆角半径不能为负数');
  if (!w || !h) return [];
  rx = Math.min(rx, w/2);
  ry = Math.min(ry, h/2);
  if (!rx || !ry) return [['M', x, y], ['L', x + w, y], ['L', x + w, y + h], ['L', x, y + h], ['Z']];

  const right = x + w;
  const bottom = y + h;
  return [['M', x + rx, y], ['L', right - rx, y],
    ...arcCurves(right - rx, y, rx, ry, 0, 0, 1, right, y + ry), ['L', right, bottom - ry],
    ...arcCurves(right, bottom - ry, rx, ry, 0, 0, 1, right - rx, bottom), ['L', x + rx, bottom],
    ...arcCurves(x + rx, bottom, rx, ry, 0, 0, 1, x, bottom - ry), ['L', x, y + ry],
    ...arcCurves(x, y + ry, rx, ry, 0, 0, 1, x + rx, y), ['Z']];
}

function roundNumber(value) {
  return Number(value.toFixed(4));
}

function transformedCommands(commands, [a, b, c, d, e, f]) {
  return commands.map(([type, ...args]) => {
    const command = [type];
    for (let i = 0; i < args.length; i += 2) {
      const x = a*args[i] + c*args[i + 1] + e;
      const y = b*args[i] + d*args[i + 1] + f;
      if (!Number.isFinite(x) || !Number.isFinite(y) || Math.abs(x) > 256 || Math.abs(y) > 256) fail('SVG 路径坐标超出 ±256');
      command.push(roundNumber(x), roundNumber(y));
    }
    return command;
  });
}

function pathString(commands) {
  return commands.map(command => command.join(' ')).join(' ');
}

function paint(value, name) {
  const color = value.toLowerCase();
  if (color === 'transparent' || color === 'none') return 'none';
  if (color === 'currentcolor') return 'currentcolor';
  if (COLOR_NAMES.has(color) || /^#(?:[0-9a-f]{3}|[0-9a-f]{6})$/.test(color)) return 'solid';
  if (/^#(?:[0-9a-f]{4}|[0-9a-f]{8})$/.test(color)) {
    const alpha = color.slice(color.length === 5 ? -1 : -2);
    if (/^0+$/.test(alpha)) return 'none';
    if (/^f+$/.test(alpha)) return 'solid';
    fail(`SVG 的 ${name} 使用了不支持的半透明颜色`);
  }
  const functional = /^(rgba?|hsla?)\(([^()]*)\)$/.exec(color);
  if (functional) {
    const channels = functional[2].trim();
    const commaSeparated = channels.includes(',');
    const pieces = channels.split('/').map(part => part.trim());
    const parts = commaSeparated ? channels.split(',').map(part => part.trim()) : pieces[0].split(/\s+/);
    const alpha = commaSeparated ? parts[3] : pieces[1];
    const validParts = commaSeparated ? (parts.length === 3 || parts.length === 4) && pieces.length === 1 : parts.length === 3 && pieces.length <= 2;
    const match = parts.slice(0, 3).every((part, index) => {
      const unit = functional[1][0] === 'h' ? (index ? '%' : '(?:deg|grad|rad|turn)?') : '%?';
      return new RegExp(`^${NUMBER_SOURCE}${unit}$`).test(part);
    });
    if (validParts && match) {
      return alpha !== undefined && !visibleOpacity(alpha, name) ? 'none' : 'solid';
    }
  }
  fail(`SVG 的 ${name} 必须使用单色，不能引用外部资源、渐变或图案`);
}

function visibleOpacity(value, name) {
  const match = new RegExp(`^(${NUMBER_SOURCE})(%)?$`).exec(value);
  if (!match) fail(`SVG 的 ${name} 无效`);
  const alpha = sourceNumber(match[1]) / (match[2] ? 100 : 1);
  if (alpha <= 0) return false;
  if (alpha >= 1) return true;
  fail(`SVG 的 ${name} 使用了不支持的半透明值`);
}

const DEFAULT_STYLE = {
  color: 'solid', fill: 'solid', 'fill-rule': 'nonzero', 'fill-opacity': true, stroke: 'none',
  'stroke-width': 1, 'stroke-linecap': 'butt', 'stroke-linejoin': 'miter', 'stroke-opacity': true,
  opacity: true, display: 'inline', visibility: 'visible', hidden: false,
};

function nextStyle(parent, attrs) {
  const properties = Object.create(null);
  const property = (name, value) => {
    if (/\burl\s*\(/i.test(value)) fail(`SVG 的 ${name} 不能引用资源`);
    properties[name] = value;
  };
  for (const name of PRESENTATION) if (Object.hasOwn(attrs, name)) property(name, attrs[name]);
  if (Object.hasOwn(attrs, 'style')) {
    for (const declaration of attrs.style.split(';')) {
      if (!declaration.trim()) continue;
      const colon = declaration.indexOf(':');
      const name = declaration.slice(0, colon).trim().toLowerCase();
      if (colon < 1 || !PRESENTATION.has(name)) fail('SVG 行内样式包含不支持的属性');
      property(name, declaration.slice(colon + 1).trim());
    }
  }
  const style = { ...parent, opacity: true, display: 'inline' };
  for (const [name, value] of Object.entries(properties)) {
    if (value === 'inherit') {
      if (Object.hasOwn(parent, name)) style[name] = parent[name];
      continue;
    }
    switch (name) {
      case 'fill':
      case 'stroke':
      case 'color':
        style[name] = paint(value, name);
        if (name === 'color' && style.color === 'currentcolor') style.color = parent.color;
        break;
      case 'fill-opacity':
      case 'stroke-opacity':
      case 'opacity':
        style[name] = visibleOpacity(value, name);
        break;
      case 'stroke-width':
        style[name] = length(value, name);
        if (style[name] < 0) fail('SVG 描边宽度不能为负数');
        break;
      case 'stroke-miterlimit':
        if (length(value, name) !== 4) fail('SVG 仅支持默认的斜接描边限制');
        break;
      case 'fill-rule':
        if (value !== 'nonzero' && value !== 'evenodd') fail('SVG 填充规则无效');
        style[name] = value;
        break;
      case 'stroke-linecap':
        if (!CAPS.has(value)) fail('SVG 描边端点样式无效');
        style[name] = value;
        break;
      case 'stroke-linejoin':
        if (!JOINS.has(value)) fail('SVG 描边连接样式无效');
        style[name] = value;
        break;
      case 'display':
        if (!['none', 'inline', 'block'].includes(value)) fail('SVG display 的值不受支持');
        style[name] = value;
        break;
      case 'visibility':
        if (!['visible', 'hidden', 'collapse'].includes(value)) fail('SVG visibility 的值无效');
        style[name] = value;
        break;
    }
  }
  style.hidden = parent.hidden || !style.opacity || style.display === 'none';
  return style;
}

function hasPaint(value, style) {
  return (value === 'currentcolor' ? style.color : value) !== 'none';
}

function viewport(attrs) {
  if (attrs.xmlns !== undefined && attrs.xmlns !== SVG_NS) fail('SVG 根元素的命名空间无效');
  if (attrs['xmlns:xlink'] !== undefined && attrs['xmlns:xlink'] !== 'http://www.w3.org/1999/xlink') fail('SVG 的 xlink 命名空间无效');
  if (attrs.preserveAspectRatio !== undefined && !/^xMidYMid(?:\s+meet)?$/.test(attrs.preserveAspectRatio)) fail('SVG 仅支持等比居中的视框');
  const dimension = name => {
    const value = attrs[name];
    if (value === undefined) return undefined;
    if (attrs.viewBox !== undefined && value.endsWith('%')) return length(value.slice(0, -1), name);
    return length(value, name);
  };
  const width = dimension('width');
  const height = dimension('height');
  if ((width !== undefined && width <= 0) || (height !== undefined && height <= 0)) fail('SVG 的显示宽度和高度必须大于零');
  if (attrs.viewBox === undefined && (width === undefined) !== (height === undefined)) fail('SVG 缺少 viewBox 或完整的宽度和高度');
  const values = attrs.viewBox === undefined ? [0, 0, width ?? 24, height ?? 24] : numberList(attrs.viewBox, 4);
  if (values.length !== 4 || values[2] <= 0 || values[3] <= 0) fail('SVG 的 viewBox 必须包含原点和大于零的宽高');
  const [x, y, w, h] = values;
  const scale = 24 / Math.max(w, h);
  const matrix = [scale, 0, 0, scale, 12 - scale*w/2 - scale*x, 12 - scale*h/2 - scale*y];
  if (matrix.some(value => !Number.isFinite(value))) fail('SVG 的 viewBox 超出允许范围');
  return matrix;
}

function checkEntities(value) {
  const parts = value.split('&');
  for (let i = 1; i < parts.length; i++) {
    if (!/^(?:amp|quot|apos|lt|gt|#[0-9]{1,7}|#x[0-9a-fA-F]{1,6});/.test(parts[i])) fail('SVG 包含未支持的 XML 实体');
  }
}

function attributeValue(value) {
  if (value.includes('<')) fail('SVG 属性包含非法 XML 字符');
  checkEntities(value);
  const predefined = { amp: '&', quot: '"', apos: "'", lt: '<', gt: '>' };
  return value.replace(/&([^;]+);/g, (_, entity) => {
    if (Object.hasOwn(predefined, entity)) return predefined[entity];
    const point = entity.startsWith('#x') ? Number.parseInt(entity.slice(2), 16) : Number(entity.slice(1));
    if (point !== 9 && point !== 10 && point !== 13 &&
      !(point >= 32 && point <= 0x10ffff && !(point >= 0xd800 && point <= 0xdfff) && point !== 0xfffe && point !== 0xffff)) {
      fail('SVG 包含非法 XML 字符');
    }
    return String.fromCodePoint(point);
  }).trim();
}

function readName(input, index) {
  NAME.lastIndex = index;
  const match = NAME.exec(input);
  if (!match) fail('SVG 元素或属性名称无效');
  return [match[0], NAME.lastIndex];
}

function readTag(input, index) {
  const [name, end] = readName(input, index);
  const attrs = Object.create(null);
  index = end;
  while (index < input.length) {
    const after = skipSpace(input, index);
    if (input[after] === '>') return { name, attrs, next: after + 1, closed: false };
    if (input.startsWith('/>', after)) return { name, attrs, next: after + 2, closed: true };
    if (index === after) fail('SVG 的 XML 属性之间缺少空格');
    const [attr, nameEnd] = readName(input, after);
    const equals = skipSpace(input, nameEnd);
    if (input[equals] !== '=') fail('SVG 的 XML 属性缺少等号');
    const start = skipSpace(input, equals + 1);
    const quote = input[start];
    if (quote !== '"' && quote !== "'") fail('SVG 的 XML 属性必须使用引号');
    const close = input.indexOf(quote, start + 1);
    if (close < 0) fail('SVG 的 XML 属性缺少结束引号');
    if (Object.hasOwn(attrs, attr)) fail(`SVG 属性 ${attr} 重复`);
    attrs[attr] = attributeValue(input.slice(start + 1, close));
    index = close + 1;
  }
  fail('SVG 标签缺少结束符');
}

function checkAttrs(name, attrs) {
  for (const key of Object.keys(attrs)) {
    if (PASSIVE_ATTRIBUTES.has(key) || /^aria-[a-z-]+$/.test(key)) continue;
    if (name !== 'title' && name !== 'desc' && (PRESENTATION.has(key) || key === 'style' || key === 'transform')) continue;
    if (name === 'svg' && ROOT_ATTRIBUTES.has(key)) continue;
    if (Object.hasOwn(SHAPES, name) && SHAPES[name].includes(key)) continue;
    fail(`SVG 元素 ${name} 的属性 ${key} 不受支持`);
  }
}

function parseSvg(input) {
  if (typeof input !== 'string' || !input.length || Buffer.byteLength(input, 'utf8') > MAX_XML_BYTES) fail('SVG 文件必须为非空 UTF-8 文本，且不超过 128 KiB');
  if (/[\u0000-\u0008\u000b\u000c\u000e-\u001f\ufffe\uffff]/u.test(input) || !input.isWellFormed()) fail('SVG 包含非法 XML 字符');
  if (input.charCodeAt(0) === 0xfeff) input = input.slice(1);
  const stack = [];
  const paths = [];
  let totalChars = 0;
  let shapeCount = 0;
  let nodeCount = 0;
  let rootSeen = false;
  let index = 0;
  if (input.startsWith('<?xml') && XML_SPACE.test(input[5] ?? '')) {
    const end = input.indexOf('?>', 5);
    const declaration = input.slice(5, end);
    if (end < 0 || !/^\s+version\s*=\s*(['"])1\.0\1(?:\s+encoding\s*=\s*(['"])UTF-8\2)?(?:\s+standalone\s*=\s*(['"])(?:yes|no)\3)?\s*$/i.test(declaration)) fail('SVG 的 XML 声明必须使用 XML 1.0 和 UTF-8');
    index = end + 2;
  }
  while (index < input.length) {
    const parent = stack.at(-1);
    const isText = parent?.name === 'title' || parent?.name === 'desc';
    if (input[index] !== '<') {
      const end = input.indexOf('<', index);
      const next = end < 0 ? input.length : end;
      const content = input.slice(index, next);
      if (isText && !content.includes(']]>')) attributeValue(content);
      else if (skipSpace(content, 0) !== content.length) fail('SVG 含有不受支持的文本内容');
      index = next;
      continue;
    }
    if (input.startsWith('<!--', index)) {
      const end = input.indexOf('-->', index + 4);
      const comment = input.slice(index + 4, end);
      if (end < 0 || comment.includes('--') || comment.endsWith('-')) fail('SVG 的 XML 注释无效');
      index = end + 3;
      continue;
    }
    if (input.startsWith('</', index)) {
      const [name, end] = readName(input, index + 2);
      const close = skipSpace(input, end);
      if (input[close] !== '>' || parent?.name !== name) fail('SVG 的 XML 标签不匹配');
      stack.pop();
      index = close + 1;
      continue;
    }
    if (input[index + 1] === '!' || input[index + 1] === '?') fail('SVG 不接受文档类型、处理指令或外部 XML 实体');
    if (++nodeCount > 256 || stack.length > 32) fail('SVG 元素数量或嵌套层级超过上限');
    const { name, attrs, next, closed } = readTag(input, index + 1);
    const isShape = Object.hasOwn(SHAPES, name);
    const isDescription = name === 'title' || name === 'desc';
    if (!parent && (rootSeen || name !== 'svg')) fail('SVG 必须有且仅有一个 svg 根元素');
    if (parent && (isText || (parent.name !== 'g' && parent.name !== 'svg' && !isDescription))) fail('SVG 元素位于不受支持的位置');
    if (parent && name !== 'g' && !isShape && !isDescription) fail(`SVG 元素 ${name} 不受支持`);
    checkAttrs(name, attrs);

    const style = nextStyle(parent?.style ?? DEFAULT_STYLE, attrs);
    const local = attrs.transform === undefined ? IDENTITY : transformMatrix(attrs.transform);
    const matrix = multiply(parent?.matrix ?? viewport(attrs), local);
    if (isShape) {
      if (++shapeCount > MAX_PATHS) fail('每个 SVG 最多包含 48 条路径或形状');
      const commands = shapeCommands(name, attrs);
      if (commands.length && !style.hidden && style.visibility === 'visible') {
        const fill = name !== 'line' && style['fill-opacity'] && hasPaint(style.fill, style) ? style['fill-rule'] : 'none';
        const strokeScale = Math.hypot(matrix[0], matrix[1]);
        const stroke = style['stroke-opacity'] && hasPaint(style.stroke, style) ? roundNumber(style['stroke-width'] * strokeScale) : 0;
        if (stroke > 24) fail('SVG 转换后的描边宽度超出 24');
        if (fill !== 'none' || stroke > 0) {
          const d = pathString(transformedCommands(commands, matrix));
          totalChars += d.length;
          if (d.length > MAX_PATH_CHARS || totalChars > MAX_ICON_CHARS) fail('SVG 转换后的路径数据过长');
          paths.push({ d, fill, stroke, cap: style['stroke-linecap'], join: style['stroke-linejoin'] });
        }
      }
    }
    if (!closed) stack.push({ name, style, matrix });
    rootSeen = true;
    index = next;
  }
  if (stack.length || !rootSeen) fail('SVG 缺少完整的根元素');
  return validatePaths(paths);
}

const CANONICAL_NUMBER = /^[+-]?(?:[0-9]+(?:\.[0-9]{1,4})?|\.[0-9]{1,4})$/;

function canonicalCommands(d) {
  const tokens = d.split(' ');
  const commands = [];
  let index = 0;
  if (tokens[0] !== 'M') fail('路径必须从绝对 M 命令开始');
  while (index < tokens.length) {
    const type = tokens[index++];
    const arity = PATH_ARITY[type];
    if (!Object.hasOwn(PATH_ARITY, type) || index + arity > tokens.length) fail('路径仅支持完整的绝对 M、L、Q、C、Z 命令');
    const command = [type];
    for (let i = 0; i < arity; i++) {
      const token = tokens[index++];
      if (!CANONICAL_NUMBER.test(token)) fail('路径的命令和数值必须用单个空格分隔，数值最多保留四位小数');
      const value = Number(token);
      if (Math.abs(value) > 256) fail('路径坐标超出 ±256');
      command.push(value);
    }
    commands.push(command);
  }
  return commands;
}

function distanceToSegment(point, from, to) {
  const dx = to[0] - from[0];
  const dy = to[1] - from[1];
  const length2 = dx*dx + dy*dy;
  const dxPoint = point[0] - from[0];
  const dyPoint = point[1] - from[1];
  const factor = length2 ? Math.max(0, Math.min(1, (dxPoint*dx + dyPoint*dy) / length2)) : 0;
  return Math.hypot(dxPoint - dx*factor, dyPoint - dy*factor);
}

function flattenCurve(output, points, depth = 0) {
  const start = points[0];
  const end = points.at(-1);
  if (depth === 7 || (depth >= 2 && points.slice(1, -1).every(point => distanceToSegment(point, start, end) < 0.003))) {
    output.push(end);
    return;
  }

  const left = [start];
  const right = [end];
  let row = points;
  while (row.length > 1) {
    row = row.slice(1).map(([x, y], index) => [(x + row[index][0])/2, (y + row[index][1])/2]);
    left.push(row[0]);
    right.push(row.at(-1));
  }
  flattenCurve(output, left, depth + 1);
  flattenCurve(output, right.reverse(), depth + 1);
}

function outlinesOf(commands) {
  const outlines = [];
  let points = [];
  const finish = closed => {
    if (points.length > 1) outlines.push({ points, closed });
  };
  for (const [type, ...coords] of commands) {
    switch (type) {
      case 'M':
        finish(false);
        points = [coords];
        break;
      case 'Z':
        finish(true);
        points = [points[0]];
        break;
      case 'L':
        points.push(coords);
        break;
      case 'Q':
        flattenCurve(points, [points.at(-1), coords.slice(0, 2), coords.slice(2)]);
        break;
      case 'C':
        flattenCurve(points, [points.at(-1), coords.slice(0, 2), coords.slice(2, 4), coords.slice(4)]);
        break;
    }
  }
  finish(false);
  return outlines;
}

function filledScanline(outlines, y, fill) {
  const crossings = [];
  for (const { points } of outlines) {
    let [prevX, prevY] = points.at(-1);
    for (const [x, nextY] of points) {
      if ((prevY > y) !== (nextY > y)) {
        const crossX = prevX + (x - prevX) * (y - prevY) / (nextY - prevY);
        crossings.push([crossX, nextY > prevY ? 1 : -1]);
      }
      prevX = x;
      prevY = nextY;
    }
  }
  crossings.sort((left, right) => left[0] - right[0]);
  let winding = 0;
  let previousX = -Infinity;
  for (const [x, direction] of crossings) {
    if ((fill === 'evenodd' ? Math.abs(winding) % 2 : winding) && Math.min(x, 24) - Math.max(previousX, 0) > 1e-9) return true;
    winding += direction;
    previousX = x;
  }
  return false;
}

function visibleFill(outlines, fill) {
  const levels = new Set([0, 24]);
  for (const { points } of outlines) {
    let [fromX, fromY] = points.at(-1);
    for (const [x, y] of points) {
      if (y > 0 && y < 24) levels.add(y);
      for (const edge of [0, 24]) {
        if ((x > edge) !== (fromX > edge)) {
          const crossing = fromY + (y - fromY) * (edge - fromX) / (x - fromX);
          if (crossing > 0 && crossing < 24) levels.add(crossing);
        }
      }
      fromX = x;
      fromY = y;
    }
  }
  const ordered = [...levels].sort((a, b) => a - b);
  if (ordered.length > 50) {
    for (let y = 0.5; y < 24; y++) if (filledScanline(outlines, y, fill)) return true;
  }
  // Sampling between vertices also finds thin outlines that fall between pixel centers.
  const stride = Math.max(1, Math.ceil((ordered.length - 1)/48));
  for (let i = 1; i < ordered.length; i += stride) {
    const low = ordered[i - 1];
    const high = ordered[i];
    if (filledScanline(outlines, low + (high - low)/3, fill) ||
      filledScanline(outlines, high - (high - low)/3, fill)) return true;
  }
  return false;
}

function roundCapVisible([x, y], radius) {
  return Math.hypot(Math.max(0, -x, x - 24), Math.max(0, -y, y - 24)) < radius;
}

function strokeRectVisible(from, to, radius, startExtension, endExtension) {
  const dx = to[0] - from[0];
  const dy = to[1] - from[1];
  const length = Math.hypot(dx, dy);
  if (!length) return false;
  const ux = dx / length;
  const uy = dy / length;
  const extensionShift = (endExtension - startExtension)/2;
  const x = (from[0] + to[0])/2 + ux*extensionShift - 12;
  const y = (from[1] + to[1])/2 + uy*extensionShift - 12;
  const half = (length + startExtension + endExtension)/2;
  const reach = 12 * (Math.abs(ux) + Math.abs(uy));
  return Math.abs(x) < 12 + Math.abs(ux)*half + Math.abs(uy)*radius &&
    Math.abs(y) < 12 + Math.abs(uy)*half + Math.abs(ux)*radius &&
    Math.abs(x*ux + y*uy) < reach + half && Math.abs(y*ux - x*uy) < reach + radius;
}

function visibleConvexPolygon(points) {
  for (let axis = 0; axis < 2; axis++) {
    if (points.every(point => point[axis] <= 0) || points.every(point => point[axis] >= 24)) return false;
  }
  let previous = points.at(-1);
  for (const current of points) {
    const nx = current[1] - previous[1];
    const ny = previous[0] - current[0];
    const center = 12 * (nx + ny);
    const reach = 12 * (Math.abs(nx) + Math.abs(ny));
    const projections = points.map(([x, y]) => nx*x + ny*y);
    if (Math.min(...projections) >= center + reach || Math.max(...projections) <= center - reach) return false;
    previous = current;
  }
  return true;
}

function strokeJoinVisible(from, at, to, radius, join) {
  if (join === 'round') return roundCapVisible(at, radius);
  const inLength = Math.hypot(at[0] - from[0], at[1] - from[1]);
  const outLength = Math.hypot(to[0] - at[0], to[1] - at[1]);
  const ux = (at[0] - from[0]) / inLength;
  const uy = (at[1] - from[1]) / inLength;
  const vx = (to[0] - at[0]) / outLength;
  const vy = (to[1] - at[1]) / outLength;
  const side = Math.sign(ux*vy - uy*vx);
  if (!side) return false;
  const [x, y] = at;
  const before = [x + side*uy*radius, y - side*ux*radius];
  const after = [x + side*vy*radius, y - side*vx*radius];
  const dot = ux*vx + uy*vy;
  // The SVG default miter limit of 4 is exceeded when 1 + cos(angle) is below 1/8.
  if (join === 'miter' && dot >= -0.875) {
    const factor = side * radius / (1 + dot);
    const tip = [x + (uy + vy)*factor, y - (ux + vx)*factor];
    return visibleConvexPolygon([at, before, tip, after]);
  }
  return visibleConvexPolygon([at, before, after]);
}

function visibleStroke(outlines, { stroke, cap, join }) {
  const radius = stroke / 2;
  for (const { points, closed } of outlines) {
    const distinct = [points[0]];
    for (const point of points.slice(1)) {
      const previous = distinct.at(-1);
      if (point[0] !== previous[0] || point[1] !== previous[1]) distinct.push(point);
    }
    const first = distinct[0];
    if (closed && distinct.length > 1 && first[0] === distinct.at(-1)[0] && first[1] === distinct.at(-1)[1]) distinct.pop();
    const last = distinct.at(-1);
    if (distinct.length === 1) {
      if (!closed && cap === 'square' && first.every(value => value > -radius && value < 24 + radius)) return true;
      if (!closed && cap === 'round' && roundCapVisible(first, radius)) return true;
      continue;
    }
    const extension = !closed && cap === 'square' ? radius : 0;
    for (let i = 1; i < distinct.length; i++) {
      if (strokeRectVisible(distinct[i - 1], distinct[i], radius, i === 1 ? extension : 0,
        i === distinct.length - 1 ? extension : 0)) return true;
    }
    if (closed && strokeRectVisible(last, first, radius, 0, 0)) return true;
    if (!closed && cap === 'round' && (roundCapVisible(first, radius) || roundCapVisible(last, radius))) return true;
    for (let i = closed ? 0 : 1; i < (closed ? distinct.length : distinct.length - 1); i++) {
      const at = distinct[i];
      if (at.some(value => value < -4*radius || value > 24 + 4*radius)) continue;
      if (strokeJoinVisible(distinct[i - 1] ?? last, at, distinct[i + 1] ?? first, radius, join)) return true;
    }
  }
  return false;
}

function validatePaths(paths) {
  if (!Array.isArray(paths) || !paths.length || paths.length > MAX_PATHS) fail('图标必须包含 1 到 48 条可见路径');
  let totalChars = 0;
  const checked = Array.from(paths, path => {
    if (!path || typeof path !== 'object' || Array.isArray(path) || Reflect.ownKeys(path).length !== PATH_KEYS.length ||
      !PATH_KEYS.every(key => Object.hasOwn(path, key))) fail('路径的字段不完整或含有不支持的属性');
    const { d, fill, stroke, cap, join } = path;
    if (typeof d !== 'string' || !d.length || d.length > MAX_PATH_CHARS) fail('单条路径必须包含 1 到 16384 个字符');
    totalChars += d.length;
    if (totalChars > MAX_ICON_CHARS) fail('图标的路径数据超过 24576 个字符');
    if (!FILLS.has(fill)) fail('路径填充规则无效');
    if (typeof stroke !== 'number' || !Number.isFinite(stroke) || stroke < 0 || stroke > 24) fail('路径的描边宽度必须在 0 到 24 之间');
    if (fill === 'none' && stroke === 0) fail('路径需要填充或描边');
    if (!CAPS.has(cap) || !JOINS.has(join)) fail('路径的描边端点或连接样式无效');
    const commands = canonicalCommands(d);
    return { path: { d: pathString(commands), fill, stroke: stroke || 0, cap, join }, commands };
  });
  const visible = checked.some(({ path, commands }) => {
    const outlines = outlinesOf(commands);
    return (path.stroke && visibleStroke(outlines, path)) || (path.fill !== 'none' && visibleFill(outlines, path.fill));
  });
  if (!visible) fail('图标在 24×24 视框内没有可见图形');
  return checked.map(({ path }) => path);
}

function toSvg(paths) {
  const elements = validatePaths(paths).map(({ d, fill, stroke, cap, join }) => {
    const fillAttrs = fill === 'none' ? 'fill="none"' : `fill="currentColor" fill-rule="${fill}"`;
    const strokeAttrs = stroke ? ` stroke="currentColor" stroke-width="${stroke}" stroke-linecap="${cap}" stroke-linejoin="${join}"` : '';
    return `<path d="${d}" ${fillAttrs}${strokeAttrs}/>`;
  });
  return `<svg xmlns="${SVG_NS}" viewBox="0 0 24 24">${elements.join('')}</svg>`;
}

module.exports = { parseSvg, validatePaths, toSvg };
