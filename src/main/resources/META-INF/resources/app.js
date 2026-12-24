const $ = id => document.getElementById(id), canvas = $('earth'), gl = canvas.getContext('webgl2', {antialias: true, powerPreference: 'high-performance'});
const SIDE = 1356, BLOCKS = 113, SPEED = 300, WHOLE_BOX = [-65, -65, 130], GREECE = [17, 31.2, 13.56], ATHENS = [37.98, 23.73]; // boxes: west, south, degrees
const R = Math.PI / 180, clamp = (x, a, b) => Math.min(b, Math.max(a, x)), smooth = x => x * x * (3 - 2 * x), get = async (u, kind) => { const a = await fetch(u); if (!a.ok) throw new Error(u + ': ' + a.status); return a[kind](); };
let PICTURES, SECONDS, BEGIN, lit;
if (!gl) { $('when').textContent = 'This page needs WebGL 2.'; throw new Error('no WebGL 2'); }

const ball = (lat, lon) => [Math.cos(lat) * Math.cos(lon), Math.sin(lat), -Math.cos(lat) * Math.sin(lon)];
const SKY = `#version 300 es
precision highp float; precision highp sampler2DArray;
uniform sampler2DArray wholeClouds, wholeWinds, greeceClouds, greeceWinds; uniform float when, last; // in pictures
vec2 at(vec2 place, vec3 box) { return vec2(place.x - box.x, box.y + box.z - place.y) / box.z; }
float carried(sampler2DArray clouds, sampler2DArray winds, vec2 at) { // from one picture to the next, by the winds that the kernel found
  float i = min(floor(when), last - 1.), f = when - i; vec2 way = texture(winds, vec3(at, i)).xy / ${SIDE}.;
  return mix(texture(clouds, vec3(at - f * way, i)).r, texture(clouds, vec3(at + (1. - f) * way, i + 1.)).r, f) * 255.;
}
const vec3 greece = vec3(${GREECE}), whole = vec3(${WHOLE_BOX});
float heat(vec2 place) {
  vec2 g = at(place, greece); float inside = smoothstep(0., .09, min(min(g.x, g.y), min(1. - g.x, 1. - g.y)));
  float far = inside < 1. ? carried(wholeClouds, wholeWinds, at(place, whole)) : 0.; return inside > 0. ? mix(far, carried(greeceClouds, greeceWinds, g), inside) : far;
}
uniform sampler2DArray chances; uniform float quarter, lastChance, forecast;
float chance(vec2 place) { vec2 g = at(place, greece); float inside = smoothstep(0., .06, min(min(g.x, g.y), min(1. - g.x, 1. - g.y))), i = min(floor(quarter), lastChance); if (inside <= 0.) return 0.; return inside * mix(texture(chances, vec3(g, max(i - 1., 0.))).r, texture(chances, vec3(g, i)).r, smoothstep(0., .25, quarter - i)); } // the newest forecast, never one from later
uniform float tall; float height(float h) { return tall * smoothstep(0., 1., (150. - h) / 140.); }`;
const program = (vertex, fragment) => { const p = gl.createProgram(); for (const [kind, code] of [[gl.VERTEX_SHADER, vertex], [gl.FRAGMENT_SHADER, fragment]]) { const s = gl.createShader(kind); gl.shaderSource(s, code); gl.compileShader(s); if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(s)); gl.attachShader(p, s); } gl.linkProgram(p); if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(p)); const names = new Map(); return {p, u: n => { if (!names.has(n)) names.set(n, gl.getUniformLocation(p, n)); return names.get(n); }}; };

const earth = program(SKY + `
layout(location = 0) in vec3 spot; layout(location = 1) in vec2 place; uniform mat4 view; out vec2 where; out vec3 up;
void main() { where = place; up = spot; gl_Position = view * vec4(spot * (1. + height(heat(place)) * smoothstep(64.5, 57., abs(place.y))), 1.); }`, SKY + `
in vec2 where; in vec3 up; uniform vec3 eye; uniform bool patch_; out vec4 color;
void main() {
  if (up.x < .24) discard; vec2 g = at(where, greece); bool inside = min(min(g.x, g.y), min(1. - g.x, 1. - g.y)) > .01; if (!patch_ && inside) discard;
  float d = inside ? greece.z / ${SIDE}. * 1.5 : whole.z / ${SIDE}., h = heat(where), a = heat(where + vec2(d, 0.)) - heat(where - vec2(d, 0.)), b = heat(where - vec2(0., d)) - heat(where + vec2(0., d));
  float light = clamp(.72 + (a + b) * .018, .16, 1.6), cloud = smoothstep(182., 40., h), top = smoothstep(80., 8., h);
  vec3 ground = mix(vec3(.022, .055, .115), vec3(.045, .105, .165), smoothstep(196., 246., h));
  vec3 c = mix(ground, mix(vec3(.17, .24, .37), vec3(.74, .81, 1.), top), pow(cloud, 1.3)) * light;
  float p = chance(where) * forecast, wide = max(fwidth(p), 1e-4), edge = 1. - smoothstep(.6, 1.9, abs(p - .5) / wide);
  c = mix(c, c * vec3(.75, .4, 1.1) + vec3(.34, .05, .5), .8 * smoothstep(.08, .95, p)) + vec3(.8, .42, 1.) * edge * smoothstep(.0, .02, p);
  c += vec3(.1, .25, .6) * pow(1. - max(dot(normalize(eye - up), up), 0.), 3.) * .6;
  float fade = smoothstep(.24, .4, up.x) * smoothstep(64.5, 57., abs(where.y)); color = vec4(mix(vec3(.012, .022, .048), c, fade), 1.);
}`);
const flash = program(SKY + `
layout(location = 0) in vec3 spot; layout(location = 1) in vec2 place; layout(location = 2) in vec2 born; // second, chance
uniform mat4 view; uniform float now, lasts, size, scale; out float glow;
void main() {
  float age = now - born.x; glow = 1. - age / lasts;
  if (age < 0. || age > lasts) { gl_Position = vec4(2., 2., 2., 1.); gl_PointSize = 0.; return; }
  gl_Position = view * vec4(spot * (1.0006 + height(heat(place))), 1.); gl_PointSize = clamp(size * (.6 + .8 * born.y) * scale / gl_Position.w, 1.2, 420.);
}`, `#version 300 es
precision highp float; in float glow; uniform vec3 tint; uniform float power, sharp; out vec4 color;
void main() { float r = length(gl_PointCoord - .5) * 2.; if (r > 1.) discard; color = vec4(tint * power * pow(1. - r, sharp) * glow * glow, 1.); }`);
const line = program(`#version 300 es
layout(location = 0) in vec3 spot; uniform mat4 view; uniform vec3 eye; out float seen;
void main() { seen = smoothstep(0., .12, dot(normalize(eye - spot), spot)); gl_Position = view * vec4(spot * 1.0004, 1.); }`, `#version 300 es
precision highp float; in float seen; out vec4 color; void main() { color = vec4(vec3(.45, .62, .8) * .42 * seen, 1.); }`);
const back = program(`#version 300 es
out vec2 p; void main() { p = vec2(gl_VertexID % 2, gl_VertexID / 2) * 4. - 1.; gl_Position = vec4(p, .9999, 1.); }`, `#version 300 es
precision highp float; in vec2 p; uniform vec3 eye, right, up, ahead; uniform vec2 lens; out vec4 color;
float chance(vec3 v) { return fract(sin(dot(v, vec3(12.99, 78.23, 37.72))) * 43758.55); }
void main() {
  vec3 ray = normalize(ahead + p.x * lens.x * right + p.y * lens.y * up); float b = dot(eye, ray), near = sqrt(max(dot(eye, eye) - b * b, 0.));
  vec3 c = vec3(0.); vec3 cell = floor(ray * 210.); if (chance(cell) > .9985 && (b > 0. || near > 1.)) c += vec3(.75) * smoothstep(.5, .1, length(fract(ray * 210.) - .5)) * chance(cell.zyx);
  if (b < 0.) { if (near < 1.) { vec3 n = eye + ray * (-b - sqrt(1. - near * near)); c = vec3(.008, .014, .03) + vec3(.06, .16, .4) * pow(1. + dot(ray, n), 3.); } else c += vec3(.1, .28, .75) * .75 * exp(-(near - 1.) * 34.); }
  color = vec4(c, 1.);
}`);

const buffer = (target, data) => { const b = gl.createBuffer(); gl.bindBuffer(target, b); gl.bufferData(target, data, gl.STATIC_DRAW); return b; };
const shape = (data, parts) => { const v = gl.createVertexArray(), all = parts.reduce((a, b) => a + b); gl.bindVertexArray(v); buffer(gl.ARRAY_BUFFER, data); let from = 0; parts.forEach((n, i) => { gl.enableVertexAttribArray(i); gl.vertexAttribPointer(i, n, gl.FLOAT, false, 4 * all, 4 * from); from += n; }); return v; };
const layers = (unit, format, side, count, levels, small, large) => { const t = gl.createTexture(); gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D_ARRAY, t); gl.texStorage3D(gl.TEXTURE_2D_ARRAY, levels, format, side, side, count); for (const [k, v] of [[gl.TEXTURE_MIN_FILTER, small], [gl.TEXTURE_MAG_FILTER, large], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.texParameteri(gl.TEXTURE_2D_ARRAY, k, v); };

let athens, forecasting = 1, meshes, coast, corners, strikes, sparks = 0;
function makeMesh([west, south, size], n) {
  const m = n + 1, spots = new Float32Array(m * m * 5), index = new Uint32Array(n * n * 6); let k = 0;
  for (let i = 0; i < m * m; i++) { const lon = west + size * (i % m) / n, lat = south + size * (1 - Math.floor(i / m) / n); spots.set([...ball(lat * R, lon * R), lon, lat], 5 * i); }
  for (let y = 0; y < n; y++) for (let x = 0; x < n; x++) { const i = y * m + x; index.set([i, i + m, i + 1, i + 1, i + m, i + m + 1], k); k += 6; }
  const all = shape(spots, [3, 2]); buffer(gl.ELEMENT_ARRAY_BUFFER, index); return {shape: all, count: index.length};
}
function makeSparks(bytes) {
  const v = new DataView(bytes), n = bytes.byteLength / 6, all = new Float32Array(n * 7);
  for (let i = 0; i < n; i++) { const lat = v.getInt16(6 * i + 2) / 400, lon = v.getInt16(6 * i + 4) / 400; all.set([...ball(lat * R, lon * R), lon, lat, v.getUint16(6 * i), (i * .61803) % 1], 7 * i); }
  strikes = shape(all, [3, 2, 2]); sparks = n;
}
// The camera looks at a spot on the ground: from how far, how steep, and from which side.
const WHOLE = {lat: 12, lon: 12, far: 2.3, tilt: 0, turn: 0}, OVER = {lat: 38.1, lon: 23.6, far: .12, tilt: 50, turn: -18}, eyeAt = {...WHOLE}; let touring = true, tourStart = 0, flight = null, spin = false;
const between = (a, b, f) => { const far = Math.exp(Math.log(a.far) * (1 - f) + Math.log(b.far) * f), o = {far}; for (const k of ['lat', 'lon', 'tilt', 'turn']) o[k] = a[k] + (b[k] - a[k]) * f; return o; };
const fly = (to, close) => { flight = {from: {...eyeAt}, to, start: performance.now(), ms: 2600}; touring = false; spin = close; mark(); };
const STOPS = [[0, {...WHOLE, lon: 2}], [4, {...WHOLE, lon: 10}], [8, OVER], [18, {...OVER, turn: 24, far: .085}], [23, {...OVER, far: .3, turn: 8, tilt: 40}], [26, {...WHOLE, lon: 8}], [28, {...WHOLE, lon: 2}]];
function tour(now) { // the whole disk, Athens, and back
  const t = ((now - tourStart) / 1000) % 28; let i = 0; while (i < STOPS.length - 2 && t >= STOPS[i + 1][0]) i++;
  const [a, b] = [STOPS[i], STOPS[i + 1]]; Object.assign(eyeAt, between(a[1], b[1], smooth((t - a[0]) / (b[0] - a[0]))));
}
const cross = (a, b) => [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]], unit = a => { const l = Math.hypot(...a); return a.map(x => x / l); }, add = (a, b, f) => a.map((x, i) => x + b[i] * f), dot = (a, b) => a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
function look() {
  const up = ball(eyeAt.lat * R, eyeAt.lon * R), north = unit(cross(cross(up, [0, 1, 0]), up)), east = cross(north, up).map(x => x), a = eyeAt.turn * R, tilt = eyeAt.tilt * R, head = add(north.map(x => x * Math.cos(a)), east, Math.sin(a));
  const eye = add(add(up, up, eyeAt.far * Math.cos(tilt)), head, -eyeAt.far * Math.sin(tilt)), ahead = unit(add(up, eye, -1)), right = unit(cross(ahead, add(head, up, Math.sin(tilt)))), over = cross(right, ahead);
  const wide = canvas.width / canvas.height, lens = Math.tan(20 * R), near = eyeAt.far * .04, far = eyeAt.far + 3, z = (far + near) / (near - far), w = 2 * far * near / (near - far), sx = 1 / (lens * wide), sy = 1 / lens, shift = wide > 1.2 ? .16 : 0;
  const m = new Float32Array(16); for (let i = 0; i < 3; i++) { m[4 * i] = sx * right[i] + shift * ahead[i]; m[4 * i + 1] = sy * over[i] + .03 * ahead[i]; m[4 * i + 2] = -z * ahead[i]; m[4 * i + 3] = ahead[i]; }
  m[12] = -sx * dot(right, eye) - shift * dot(ahead, eye); m[13] = -sy * dot(over, eye) - .03 * dot(ahead, eye); m[14] = z * dot(ahead, eye) + w; m[15] = -dot(ahead, eye);
  return {m, eye, right, over, ahead: add(add(ahead, right, -shift * lens * wide), over, -.03 * lens), lens: [lens * wide, lens]};
}

let time = 0, playing = true, last = performance.now(), ready = false;
function draw(now) {
  requestAnimationFrame(draw); const passed = Math.min(.1, (now - last) / 1000); last = now; if (!ready) return;
  if (playing) time = (time + passed * SPEED) % SECONDS;
  if (touring) tour(now); else if (flight) { const f = clamp((now - flight.start) / flight.ms, 0, 1); Object.assign(eyeAt, between(flight.from, flight.to, smooth(f))); if (f === 1) flight = null; } else if (spin) eyeAt.turn += passed * 3;
  const dots = Math.min(2, devicePixelRatio), w = Math.round(innerWidth * dots), h = Math.round(innerHeight * dots); if (canvas.width !== w || canvas.height !== h) { canvas.width = w; canvas.height = h; }
  const v = look(); gl.viewport(0, 0, w, h); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);
  gl.disable(gl.BLEND); gl.disable(gl.DEPTH_TEST); gl.useProgram(back.p); gl.bindVertexArray(corners); gl.uniform3fv(back.u('eye'), v.eye); gl.uniform3fv(back.u('right'), v.right); gl.uniform3fv(back.u('up'), v.over); gl.uniform3fv(back.u('ahead'), v.ahead); gl.uniform2fv(back.u('lens'), v.lens); gl.drawArrays(gl.TRIANGLES, 0, 3);
  const use = p => { gl.useProgram(p.p); gl.uniformMatrix4fv(p.u('view'), false, v.m); ['wholeClouds', 'wholeWinds', 'greeceClouds', 'greeceWinds', 'chances'].forEach((n, i) => gl.uniform1i(p.u(n), i)); gl.uniform1f(p.u('when'), time / 600); gl.uniform1f(p.u('last'), PICTURES - 1); gl.uniform1f(p.u('quarter'), time / 900); gl.uniform1f(p.u('lastChance'), athens.length - 1); gl.uniform1f(p.u('forecast'), forecasting); gl.uniform1f(p.u('tall'), .003 + .009 * clamp((eyeAt.far - .1) / 1.2, 0, 1)); gl.uniform3fv(p.u('eye'), v.eye); };
  gl.enable(gl.DEPTH_TEST); use(earth); meshes.forEach((m, i) => { gl.uniform1i(earth.u('patch_'), i); gl.bindVertexArray(m.shape); gl.drawElements(gl.TRIANGLES, m.count, gl.UNSIGNED_INT, 0); });
  gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE); gl.depthMask(false); gl.disable(gl.DEPTH_TEST); use(line); gl.bindVertexArray(coast.shape); gl.drawArrays(gl.LINES, 0, coast.count);
  gl.enable(gl.DEPTH_TEST); use(flash); gl.bindVertexArray(strikes); gl.uniform1f(flash.u('now'), time); gl.uniform1f(flash.u('scale'), h / 2 / Math.tan(20 * R));
  const layer = (lasts, size, tint, power, sharp) => { gl.uniform1f(flash.u('lasts'), lasts); gl.uniform1f(flash.u('size'), size); gl.uniform3fv(flash.u('tint'), tint); gl.uniform1f(flash.u('power'), power); gl.uniform1f(flash.u('sharp'), sharp); gl.drawArrays(gl.POINTS, 0, sparks); };
  const near = clamp(eyeAt.far / 2.3, .06, 1) ** .7; // sparks shrink on the way down
  layer(1500, .004 * near, [.5, .16, .75], .10, 1); layer(260, .045 * near, [.42, .4, 1], .13, 2.2); layer(170, .0085 * near, [1, .82, .42], 1, 1.6); gl.depthMask(true);
  hud(v);
}
const chart = $('chart').getContext('2d'), day = new Intl.DateTimeFormat('en-GB', {timeZone: 'Europe/Athens', day: 'numeric', month: 'long', year: 'numeric'}), hour = new Intl.DateTimeFormat('en-GB', {timeZone: 'Europe/Athens', hour: '2-digit', minute: '2-digit'}); let shown = 0;
function hud(v) {
  const p = ball(ATHENS[0] * R, ATHENS[1] * R).map(x => x * 1.0004), q = i => v.m[i] * p[0] + v.m[4 + i] * p[1] + v.m[8 + i] * p[2] + v.m[12 + i], w = q(3), front = dot(unit(add(v.eye, p, -1)), p) > .05;
  $('athens').style.opacity = front && w > 0 ? 1 : 0; $('athens').style.transform = `translate(${((q(0) / w + 1) / 2 * innerWidth).toFixed(1)}px, ${((1 - q(1) / w) / 2 * innerHeight).toFixed(1)}px)`;
  if (performance.now() - shown < 90) return; shown = performance.now();
  const now = new Date(BEGIN + time * 1000), clock = hour.format(now); $('when').textContent = `Recording, ${day.format(now)}, ${clock} in Athens`; $('clock').textContent = clock; $('track').value = time;
  const slot = Math.min(lit.length - 1, time / 300 | 0), most = Math.max(...lit, 1), wide = 600 / lit.length, chance = athens[Math.min(athens.length - 1, time / 900 | 0)]; $('count').textContent = `${Math.round(100 * chance)}%`;
  chart.clearRect(0, 0, 600, 150); lit.forEach((n, i) => { chart.fillStyle = i <= slot ? '#ffd76a' : '#2c3350'; chart.fillRect(i * wide, 148 - 66 * n / most, wide - 2, 66 * n / most + 2); });
  chart.beginPath(); athens.forEach((p, i) => { if (900 * i <= time) { if (i) chart.lineTo(i * 3 * wide, 144 - 136 * athens[i - 1]); chart.lineTo(i * 3 * wide, 144 - 136 * p); } }); const x = time / 300 * wide, y = 144 - 136 * chance; chart.lineTo(x, y); chart.strokeStyle = '#cf8bff'; chart.lineWidth = 6; chart.lineJoin = 'round'; chart.stroke(); chart.beginPath(); chart.arc(clamp(x, 8, 592), y, 8, 0, 7); chart.fillStyle = '#f0dcff'; chart.fill();
}
const mark = () => { $('tour').classList.toggle('on', touring); $('whole').classList.toggle('on', !touring && !!flight && !spin); $('near').classList.toggle('on', !touring && spin); };
const toggle = () => { playing = !playing; $('play').textContent = playing ? '❚❚' : '▶'; };
$('play').onclick = toggle; $('track').oninput = () => time = Math.min(SECONDS - 1, +$('track').value); $('tour').onclick = () => { touring = true; tourStart = performance.now(); mark(); }; $('whole').onclick = () => fly({...WHOLE}, false); $('forecast').onclick = () => { forecasting = 1 - forecasting; $('forecast').classList.toggle('on', !!forecasting); }; $('near').onclick = () => fly({...OVER}, true);
addEventListener('keydown', e => { if (e.key === ' ' && e.target.tagName !== 'BUTTON') { e.preventDefault(); toggle(); } });
let grabbed = null; canvas.onpointerdown = e => { grabbed = [e.clientX, e.clientY]; canvas.setPointerCapture(e.pointerId); touring = false; flight = null; spin = false; mark(); }; canvas.onpointerup = canvas.onpointercancel = () => grabbed = null;
canvas.onpointermove = e => { if (!grabbed) return; const k = 40 * eyeAt.far / innerHeight, dx = (e.clientX - grabbed[0]) * k, dy = (e.clientY - grabbed[1]) * k, a = eyeAt.turn * R; grabbed = [e.clientX, e.clientY]; eyeAt.lon = clamp(eyeAt.lon - (dx * Math.cos(a) - dy * Math.sin(a)) / Math.max(.3, Math.cos(eyeAt.lat * R)), -60, 60); eyeAt.lat = clamp(eyeAt.lat + dy * Math.cos(a) + dx * Math.sin(a), -60, 60); };
canvas.addEventListener('wheel', e => { e.preventDefault(); touring = false; flight = null; spin = false; mark(); eyeAt.far = clamp(eyeAt.far * Math.exp(e.deltaY * .001), .06, 4); eyeAt.tilt = 52 * smooth(clamp((1.4 - eyeAt.far) / 1, 0, 1)); }, {passive: false});
$('show-code').onclick = async () => { $('code').querySelector('pre').textContent = Object.values(await get('api/code', 'json').then(c => [c.network, c.forecast, c.winds])).join('\n\n'); $('code').showModal(); }; $('close').onclick = () => $('code').close();

async function start() {
  let status; while (!(status = await get('api/status', 'json')).ready) { if (status.problem) throw new Error(status.problem); await new Promise(r => setTimeout(r, 150)); }
  const about = await get('api/replay/about.json', 'json'); PICTURES = about.pictures; SECONDS = (PICTURES - 1) * 600; BEGIN = Date.parse(about.begin); lit = about.lit; athens = status.athens; $('track').max = SECONDS;
  gl.pixelStorei(gl.UNPACK_ALIGNMENT, 1); const winds = new Float32Array(await get('api/winds', 'arrayBuffer')), half = winds.length / 2; let done = 0;
  for (const i of [0, 1]) { layers(2 * i, gl.R8, SIDE, PICTURES, 9, gl.LINEAR_MIPMAP_LINEAR, gl.LINEAR); layers(2 * i + 1, gl.RG16F, BLOCKS, PICTURES - 1, 1, gl.LINEAR, gl.LINEAR); gl.texSubImage3D(gl.TEXTURE_2D_ARRAY, 0, 0, 0, 0, BLOCKS, BLOCKS, PICTURES - 1, gl.RG, gl.FLOAT, winds.subarray(i * half, (i + 1) * half)); }
  await Promise.all(['whole', 'greece'].flatMap((name, unit) => Array.from({length: PICTURES}, async (_, i) => { const image = await createImageBitmap(await get(`api/replay/${name}-${String(i).padStart(2, '0')}.jpg`, 'blob'), {colorSpaceConversion: 'none'}); gl.activeTexture(gl.TEXTURE0 + 2 * unit); gl.texSubImage3D(gl.TEXTURE_2D_ARRAY, 0, 0, 0, i, SIDE, SIDE, 1, gl.RED, gl.UNSIGNED_BYTE, image); image.close(); $('when').textContent = `Reading the clouds, ${++done} of ${2 * PICTURES}`; })));
  for (const unit of [0, 2]) { gl.activeTexture(gl.TEXTURE0 + unit); gl.generateMipmap(gl.TEXTURE_2D_ARRAY); }
  { const maps = new Uint8Array(await get('api/forecasts', 'arrayBuffer')), n = athens.length, side = Math.sqrt(maps.length / n); layers(4, gl.R8, side, n, 1, gl.LINEAR, gl.LINEAR); gl.texSubImage3D(gl.TEXTURE_2D_ARRAY, 0, 0, 0, 0, side, side, n, gl.RED, gl.UNSIGNED_BYTE, maps); }
  meshes = [makeMesh(WHOLE_BOX, 640), makeMesh(GREECE, 680)]; makeSparks(await get('api/replay/sparks.bin', 'arrayBuffer')); corners = gl.createVertexArray();
  const spots = []; for (const l of await get('coast.json', 'json')) for (let i = 0; i + 3 < l.length; i += 2) spots.push(...ball(l[i + 1] * R, l[i] * R), ...ball(l[i + 3] * R, l[i + 2] * R)); coast = {shape: shape(new Float32Array(spots), [3]), count: spots.length / 3};
  const s = await get('api/server', 'json'); $('facts').textContent = `On the GPU: a forecast for all of Greece and around, ${status.networkMillis.toFixed(0)} ms in jitNN. Where the clouds go, ${status.gpuMillis.toFixed(1)} ms in TornadoVM. Quarkus ${s.version} on Java ${s.java}, started in ${s.startMillis} ms${s.aotCache ? ' with a Leyden AOT cache' : ''}.`;
  tourStart = performance.now(); ready = true; document.body.dataset.ready = 1;
}
requestAnimationFrame(draw); start().catch(e => { console.error(e); $('when').textContent = 'This did not work: ' + e.message; });
