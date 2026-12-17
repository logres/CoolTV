import assert from 'node:assert/strict';
import { readFileSync, writeFileSync } from 'node:fs';

const nodes = [[0, 12], [12, 35], [35, 45], [60, 55], [100, 65], [200, 100]];
const slider = 26;
const read = name => readFileSync(new URL(name, import.meta.url), 'utf8');
const csv = name => read(name).trim().split(/\r?\n/).slice(1).map(row => row.split(','));

function reference(lux) {
  const right = nodes.findIndex(([threshold], index) => index > 0 && lux <= threshold);
  const end = right === -1 ? nodes.length - 1 : right;
  const [x0, y0] = nodes[end - 1];
  const [x1, y1] = nodes[end];
  return y0 + Math.floor((lux - x0) * (y1 - y0) / (x1 - x0));
}

function target(lux, setting = slider) {
  return Math.max(1, Math.min(100, Math.floor(Math.sqrt(setting * reference(lux)))));
}

const runs = new Map();
for (const row of csv('backlight-writes.csv')) {
  const [id, setting, lux, initial, step, recorded, elapsed] = row.map(Number);
  const run = runs.get(id) ?? { lux, setting, initial, steps: [] };
  assert.deepEqual([lux, setting, initial], [run.lux, run.setting, run.initial]);
  const expected = target(lux, setting);
  assert.equal(setting, slider);
  assert.equal(step, run.steps.length + 1);
  assert.equal(recorded, initial + Math.sign(expected - initial) * step);
  if (step > 1) assert.ok(elapsed > run.steps.at(-1).elapsed);
  run.steps.push({ recorded, elapsed });
  runs.set(id, run);
}
assert.equal(runs.size, 4);
assert.equal([...runs.values()].reduce((count, run) => count + run.steps.length, 0), 34);
for (const run of runs.values()) assert.equal(run.steps.at(-1).recorded, target(run.lux));

const trace = { sensor_lux: [], accepted_lux: [], driver_command: [] };
for (const [name, elapsed, value] of csv('backlight-response.csv')) {
  trace[name].push([Number(elapsed), Number(value)]);
}

const waits = trace.accepted_lux.slice(1).map(([adoptedAt, lux]) => {
  const [triggeredAt] = trace.sensor_lux.findLast(([elapsed]) => elapsed < adoptedAt);
  const run = [...runs.values()].find(item => item.lux === lux);
  const recorded = trace.driver_command.filter(([elapsed]) => elapsed > adoptedAt);
  assert.deepEqual(recorded.slice(0, run.steps.length),
    run.steps.map(({ elapsed, recorded }) => [elapsed + triggeredAt, recorded]));
  return [triggeredAt, adoptedAt];
});

const style = `
  text{font-family:system-ui,Arial,sans-serif;fill:#21344a;font-size:14px}
  .title{font-size:28px;font-weight:720}.subtitle{font-size:15px;fill:#4c5e72}
  .section{font-size:17px;font-weight:680}.tick,.caption{font-size:13px;fill:#526579}
  .grid{stroke:#d8e2eb;stroke-width:1}.axis{stroke:#8b9db0;stroke-width:1}
  .model{stroke:#2d61a1;stroke-width:2.4;fill:none}
  .observed{fill:#b34a22;stroke:#fff;stroke-width:1.4}
  .point-label{fill:#923611;font-size:13px;font-weight:640}
  .sensor{fill:none;stroke:#a04d10;stroke-width:2.5;stroke-dasharray:7 5}
  .accepted{fill:none;stroke:#087262;stroke-width:3}
  .driver{fill:none;stroke:#2d61a1;stroke-width:2.8}
`;
const round = value => Number(value.toFixed(2));
const label = (x, y, value, cls = '', anchor = 'start') =>
  `<text x="${round(x)}" y="${round(y)}" class="${cls}" text-anchor="${anchor}">${value}</text>`;
const line = (x1, y1, x2, y2, cls) =>
  `<line x1="${round(x1)}" y1="${round(y1)}" x2="${round(x2)}" y2="${round(y2)}" class="${cls}"/>`;
const dot = (x, y, radius, cls) =>
  `<circle cx="${round(x)}" cy="${round(y)}" r="${radius}" class="${cls}"/>`;

function frame(top, bottom, limit, min, max, xTicks, yTicks) {
  const left = 68, right = 808;
  const x = value => left + value / limit * (right - left);
  const y = value => bottom - (value - min) / (max - min) * (bottom - top);
  const grid = [
    ...yTicks.flatMap(value => [line(left, y(value), right, y(value), 'grid'),
      label(left - 12, y(value) + 4, value, 'tick', 'end')]),
    ...xTicks.map(value => line(x(value), top, x(value), bottom, 'grid')),
    line(left, bottom, right, bottom, 'axis'),
    ...xTicks.map(value => label(x(value), bottom + 22, value, 'tick', 'middle')),
  ].join('\n');
  return { x, y, grid };
}

function stair(plot, changes, limit, cls) {
  const [[start, value], ...rest] = changes;
  const segments = rest.map(([x, y]) => `H${round(plot.x(x))}V${round(plot.y(y))}`);
  const path = `M${round(plot.x(start))} ${round(plot.y(value))}${segments.join('')}H${round(plot.x(limit))}`;
  return `<path d="${path}" class="${cls}"/>`;
}

function modelChanges(limit) {
  const points = [[0, target(0)]];
  for (let lux = 1; lux <= limit; lux++) {
    const value = target(lux);
    if (value !== points.at(-1)[1]) points.push([lux, value]);
  }
  return points;
}

function svg(height, title, subtitle, description, contents) {
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 840 ${height}" role="img" aria-labelledby="title description">
<title id="title">${title}</title>
<desc id="description">${description}</desc>
<style>${style}</style>
<rect width="840" height="${height}" rx="12" fill="#f8fafc"/>
${label(30, 42, title, 'title')}
${label(30, 68, subtitle, 'subtitle')}
${contents.join('\n')}
</svg>
`;
}

const overview = frame(125, 284, 1200, 0, 100, [0, 200, 400, 600, 800, 1000, 1200], [0, 25, 50, 75, 100]);
const detail = frame(392, 560, 25, 15, 35, [0, 5, 10, 15, 20, 25], [15, 20, 25, 30, 35]);
const curve = svg(624, 'SDR backlight curve', 'MiTV-MFFU1 · TV slider fixed at 26',
  'The modeled command reaches the ceiling at 1015 lux. Four measured endpoints match the model in the 0–25 lux detail.', [
    label(30, 106, 'Formula over 0–1200 lx · command', 'section'),
    overview.grid,
    stair(overview, modelChanges(1200), 1200, 'model'),
    label(overview.x(1015), overview.y(100) + 24, '100 at 1,015 lx', 'caption', 'middle'),
    label(438, 326, 'System-accepted illuminance (lx)', 'caption', 'middle'),
    label(30, 367, 'Low-light detail · command', 'section'),
    dot(620, 362, 4.5, 'observed'),
    label(632, 367, 'Recorded final command', 'caption'),
    detail.grid,
    stair(detail, modelChanges(25), 25, 'model'),
    ...[...runs.values()].map(run => dot(detail.x(run.lux), detail.y(run.steps.at(-1).recorded), 5.2, 'observed')),
    label(detail.x(1) + 12, detail.y(18) + 4, '18', 'point-label'),
    label(detail.x(7) - 10, detail.y(25) - 10, '25', 'point-label', 'middle'),
    label(detail.x(17.5), detail.y(31) - 12, '31 at both points', 'point-label', 'middle'),
    label(438, 607, 'System-accepted illuminance (lx)', 'caption', 'middle'),
  ]);

const light = frame(132, 240, 9, 0, 22, [], [0, 5, 10, 15, 20]);
const drive = frame(307, 430, 9, 16, 32, [0, 1, 2, 3, 4, 5, 6, 7, 8, 9], [16, 20, 24, 28, 32]);
const scaleSeconds = changes => changes.map(([ms, value]) => [ms / 1000, value]);
const response = svg(490, 'Automatic backlight response', 'Nine-second extract · TV slider fixed at 26',
  'Raw light changes are accepted roughly two seconds later. The driver then steps from 31 to 18, then back to 31.', [
    label(30, 107, 'Illuminance (lx)', 'section'),
    line(468, 101, 497, 101, 'sensor'),
    label(507, 106, 'Sensor reading', 'caption'),
    line(629, 101, 658, 101, 'accepted'),
    label(668, 106, 'Accepted by system', 'caption'),
    ...waits.flatMap(([start, end]) => {
      const left = light.x(start / 1000);
      const right = light.x(end / 1000);
      return [
        `<rect x="${round(left)}" y="128" width="${round(right - left)}" height="302" fill="#faecd6"/>`,
        label((left + right) / 2, 124, '≈2 s until accepted', 'caption', 'middle'),
      ];
    }),
    light.grid,
    stair(light, scaleSeconds(trace.sensor_lux), 9, 'sensor'),
    stair(light, scaleSeconds(trace.accepted_lux), 9, 'accepted'),
    label(30, 286, 'Recorded driver command', 'section'),
    drive.grid,
    stair(drive, scaleSeconds(trace.driver_command), 9, 'driver'),
    label(438, 478, 'Elapsed time (seconds)', 'caption', 'middle'),
  ]);

const args = process.argv.slice(2);
if (args.length === 1 && args[0] === '--csv') {
  console.log('accepted_lux,slider,reference,formula_target');
  for (let lux = 0; lux <= 1200; lux++) console.log([lux, slider, reference(lux), target(lux)].join(','));
} else {
  assert.ok(args.length === 0 || (args.length === 1 && args[0] === '--check'),
    'Usage: node docs/research/backlight.mjs [--check | --csv]');
  for (const [name, output] of [['backlight-curve.svg', curve], ['backlight-response.svg', response]]) {
    if (args[0] === '--check') assert.equal(read(name).replaceAll('\r\n', '\n'), output, name);
    else writeFileSync(new URL(name, import.meta.url), output);
  }
  console.log('Verified 34 recorded writes and the two-event response extract.');
}
