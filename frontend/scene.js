// scene.js  —  YOUR file (3D / visuals)
// Units: Earth radius = 1.0  (so a position in km is km / 6371)
//
// Contract this file exposes to the rest of the app:
//   initScene(canvas)      -> set up renderer, earth, stars, controls, start loop
//   setSatellites(list)    -> receive [{id, name, group, ...}] from data.js
//   onSelect(callback)     -> callback(sat) fires when a satellite is clicked
//   onHover(callback)      -> callback(sat|null, clientX, clientY) fires as the mouse moves over satellites
//   setTime(date)          -> set the simulation clock
//   nearestTo(lat, lon)    -> select + return the satellite closest to a point on Earth ("near me")
//
// Added for the backend integration (all additive):
//   setTimeScale(n) / getTimeScale() / getSimDate()   time controls (n can be 0 = pause, or negative = rewind)
//   selectById(id) / clearSelection()                 select from the sidebar (search, "above me" list)
//   showTrack(track) / clearTrack()                   backend /track drawn on the rotating Earth, with time labels
//   showZones(zones|null)                             backend /zones as 3D shells, rings and belts
//   markLocation(lat, lon)                            red "you are here" marker (returns its world position)
//   focusLocation(lat, lon) / stopFollow()            fly the camera over a place and follow it as the Earth turns

import * as THREE from 'three';
import { OrbitControls } from 'three/addons/controls/OrbitControls.js';
import { mergeGeometries } from 'three/addons/utils/BufferGeometryUtils.js';
import { positionAt } from './data.js';

const EARTH_RADIUS_KM = 6371;
const DAY_MAP   = 'https://cdn.jsdelivr.net/gh/mrdoob/three.js@r161/examples/textures/planets/earth_atmos_2048.jpg';
const NIGHT_MAP = 'https://cdn.jsdelivr.net/gh/vasturiano/three-globe/example/img/earth-night.jpg';
const CLOUDS    = 'https://cdn.jsdelivr.net/gh/mrdoob/three.js@r161/examples/textures/planets/earth_clouds_1024.png';
let timeScale = 120;      // 1 real second = 120 simulated seconds (setTimeScale(1) = true real time)
const SAT_SIZE = 0.02;    // visual size of each satellite model (Earth radii — exaggerated so it's visible)
const SUN_DIR = new THREE.Vector3(1, 0.25, 0.5).normalize();   // direction to the sun (world space)

// colour per group (r,g,b in 0..1); used when a satellite carries no `color` of its own
const GROUP_COLORS = {
  ISS:      [0.45, 1.00, 0.55],
  Starlink: [0.40, 0.85, 1.00],
  GPS:      [1.00, 0.72, 0.30],
};

// satellite colour: backend group colour ("#4FC3F7") if present, else the group table, else white
function satColor(sat) {
  if (sat.color) { const c = new THREE.Color(sat.color); return [c.r, c.g, c.b]; }
  return GROUP_COLORS[sat.group] || [1, 1, 1];
}

let renderer, scene, camera, controls, clouds, earth, earthMat, sunMesh, sunGlow, sunLight;
let instMesh = null;          // one InstancedMesh holding every satellite
let posArray = null;          // current x,y,z of each satellite (for highlight + "near me")
let satellites = [];
let selectHandler = null, hoverHandler = null;
let simDate = new Date();
let lastT = performance.now();

// picking state
let raycaster, pointer, highlight, trailLine = null, allTrails = null;
let selectedIndex = -1, hoveredIndex = -1, lastPointerType = 'mouse';
const dummy = new THREE.Object3D();   // reused to compose each instance's matrix
let meMarker = null;                   // red dot showing "me" on the globe

// ---------------------------------------------------------------- init
export function initScene(canvas) {
  renderer = new THREE.WebGLRenderer({ canvas, antialias: true });
  renderer.setPixelRatio(Math.min(window.devicePixelRatio, 2));

  scene = new THREE.Scene();

  camera = new THREE.PerspectiveCamera(45, window.innerWidth / window.innerHeight, 0.01, 2000);
  camera.position.set(0, 1.6, 4);

  controls = new OrbitControls(camera, canvas);
  controls.enableDamping = true;
  controls.dampingFactor = 0.05;
  controls.minDistance = 1.25;
  controls.maxDistance = 60;

  sunLight = new THREE.DirectionalLight(0xffffff, 2.2);
  sunLight.position.copy(SUN_DIR).multiplyScalar(50);
  scene.add(sunLight);
  scene.add(new THREE.AmbientLight(0x334a66, 0.25));

  addSun();
  addEarth();
  addAtmosphere();
  addStars();

  // picking: a ray from the camera through the mouse
  raycaster = new THREE.Raycaster();
  pointer = new THREE.Vector2();
  canvas.addEventListener('click', onClick);
  canvas.addEventListener('pointerdown', (e) => { lastPointerType = e.pointerType; });
  watchDrag(canvas);
  canvas.addEventListener('pointermove', onMove);
  canvas.addEventListener('pointerleave', () => { hoveredIndex = -1; if (hoverHandler) hoverHandler(null, 0, 0); });

  // a yellow ring that marks the selected satellite
  highlight = new THREE.Mesh(
    new THREE.RingGeometry(0.03, 0.045, 24),
    new THREE.MeshBasicMaterial({ color: 0xffdd33, side: THREE.DoubleSide, transparent: true })
  );
  highlight.visible = false;
  scene.add(highlight);

  resize();
  window.addEventListener('resize', resize);
  renderer.setAnimationLoop(tick);
}

// ---------------------------------------------------------------- earth (day/night)
function addEarth() {
  const loader = new THREE.TextureLoader();
  loader.setCrossOrigin('anonymous');

  const dayMap   = loader.load(DAY_MAP,   undefined, undefined, () => console.warn('day map failed to load'));
  const nightMap = loader.load(NIGHT_MAP, undefined, undefined, () => console.warn('night map failed to load'));
  dayMap.colorSpace = THREE.SRGBColorSpace;
  nightMap.colorSpace = THREE.SRGBColorSpace;

  // custom material: lit day texture on the sunlit side, city lights on the dark side
  earthMat = new THREE.ShaderMaterial({
    uniforms: {
      dayMap:   { value: dayMap },
      nightMap: { value: nightMap },
      sunDir:   { value: SUN_DIR },
    },
    vertexShader: `
      varying vec2 vUv;
      varying vec3 vWorldNormal;
      void main() {
        vUv = uv;
        vWorldNormal = normalize(mat3(modelMatrix) * normal);   // normal AFTER Earth's rotation
        gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0);
      }`,
    fragmentShader: `
      uniform sampler2D dayMap;
      uniform sampler2D nightMap;
      uniform vec3 sunDir;
      varying vec2 vUv;
      varying vec3 vWorldNormal;
      void main() {
        float cosA = dot(normalize(vWorldNormal), normalize(sunDir));
        float day = smoothstep(-0.15, 0.25, cosA);          // soft terminator
        vec3 dayCol   = texture2D(dayMap, vUv).rgb * (0.3 + 0.7 * clamp(cosA, 0.0, 1.0));
        vec3 nightCol = texture2D(nightMap, vUv).rgb * 2.6;  // city lights, boosted
        gl_FragColor = vec4(mix(nightCol, dayCol, day), 1.0);
        #include <colorspace_fragment>   // linear -> sRGB output (ShaderMaterial doesn't do it by itself)
      }`,
  });

  earth = new THREE.Mesh(new THREE.SphereGeometry(1, 96, 96), earthMat);
  scene.add(earth);

  const cloudMat = new THREE.MeshPhongMaterial({ transparent: true, opacity: 0.28, depthWrite: false });
  clouds = new THREE.Mesh(new THREE.SphereGeometry(1.012, 64, 64), cloudMat);
  scene.add(clouds);
  loader.load(CLOUDS, t => { cloudMat.map = t; cloudMat.needsUpdate = true; });
}

// ---------------------------------------------------------------- sun (visible light source)
function addSun() {
  sunMesh = new THREE.Mesh(
    new THREE.SphereGeometry(2.5, 32, 32),
    new THREE.MeshBasicMaterial({ color: 0xfff4d6 })
  );
  sunMesh.position.copy(SUN_DIR).multiplyScalar(60);
  scene.add(sunMesh);

  sunGlow = new THREE.Sprite(new THREE.SpriteMaterial({
    map: makeGlowTexture(), color: 0xffe08a, transparent: true,
    blending: THREE.AdditiveBlending, depthWrite: false,
  }));
  sunGlow.scale.setScalar(20);
  sunGlow.position.copy(sunMesh.position);
  scene.add(sunGlow);
}

function makeGlowTexture() {
  const c = document.createElement('canvas'); c.width = c.height = 128;
  const ctx = c.getContext('2d');
  const g = ctx.createRadialGradient(64, 64, 0, 64, 64, 64);
  g.addColorStop(0.0, 'rgba(255,244,214,1)');
  g.addColorStop(0.3, 'rgba(255,224,140,0.55)');
  g.addColorStop(1.0, 'rgba(255,224,140,0)');
  ctx.fillStyle = g; ctx.fillRect(0, 0, 128, 128);
  return new THREE.CanvasTexture(c);
}

// ---------------------------------------------------------------- atmosphere glow
function addAtmosphere() {
  // a bigger sphere drawn on its INSIDE; the fresnel term lights only the rim
  const mat = new THREE.ShaderMaterial({
    side: THREE.BackSide,
    blending: THREE.AdditiveBlending,
    transparent: true,
    uniforms: { glowColor: { value: new THREE.Color(0xa8d0ff) } },   // light blue
    vertexShader: `
      varying vec3 vNormal;
      void main() {
        vNormal = normalize(normalMatrix * normal);
        gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0);
      }`,
    fragmentShader: `
      varying vec3 vNormal;
      uniform vec3 glowColor;
      void main() {
        float intensity = pow(0.72 - dot(vNormal, vec3(0.0, 0.0, 1.0)), 3.0);
        gl_FragColor = vec4(glowColor, 1.0) * clamp(intensity, 0.0, 1.0) * 0.5;   // 0.5 = dimmer
      }`,
  });
  scene.add(new THREE.Mesh(new THREE.SphereGeometry(1.16, 64, 64), mat));
}

// ---------------------------------------------------------------- stars
function addStars() {
  const n = 4000;
  const pos = new Float32Array(n * 3);
  for (let i = 0; i < n; i++) {
    const r = 300 + Math.random() * 700;
    const theta = Math.random() * Math.PI * 2;
    const phi = Math.acos(2 * Math.random() - 1);
    pos[i * 3]     = r * Math.sin(phi) * Math.cos(theta);
    pos[i * 3 + 1] = r * Math.cos(phi);
    pos[i * 3 + 2] = r * Math.sin(phi) * Math.sin(theta);
  }
  const geo = new THREE.BufferGeometry();
  geo.setAttribute('position', new THREE.BufferAttribute(pos, 3));
  scene.add(new THREE.Points(geo, new THREE.PointsMaterial({ color: 0xffffff, size: 0.8, sizeAttenuation: false })));
}

// ---------------------------------------------------------------- loop
function tick() {
  const now = performance.now();
  const dt = (now - lastT) / 1000;     // real seconds since last frame
  lastT = now;
  simDate = new Date(simDate.getTime() + dt * 1000 * timeScale);

  const spin = earthRotationY(simDate);          // true rotation angle for this instant
  if (earth)  earth.rotation.y  = spin;
  if (clouds) clouds.rotation.y = spin * 1.004;  // clouds drift very slightly over the ground
  updateCameraFollow(now);                       // "above me": keep the user's spot facing the camera
  controls.update();
  updateSun(simDate);                            // put the sun where it really is for this time
  updatePositions();
  if (highlight.visible) highlight.quaternion.copy(camera.quaternion);   // ring always faces camera
  renderer.render(scene, camera);
}

// Earth's rotation angle (radians) from UT — one turn per sidereal day (GMST)
function earthRotationY(date) {
  const jd = date.getTime() / 86400000 + 2440587.5;   // Julian date
  const d = jd - 2451545.0;                            // days since J2000
  let gmstHours = (18.697374558 + 24.06570982441908 * d) % 24;
  if (gmstHours < 0) gmstHours += 24;
  return gmstHours / 24 * Math.PI * 2;
}

// Sun's right ascension & declination (radians) — low-precision solar ephemeris
function sunRaDec(date) {
  const n = date.getTime() / 86400000 + 2440587.5 - 2451545.0;   // days since J2000
  const L = (280.460 + 0.9856474 * n) * Math.PI / 180;           // mean longitude
  const g = (357.528 + 0.9856003 * n) * Math.PI / 180;           // mean anomaly
  const lambda = L + (1.915 * Math.sin(g) + 0.020 * Math.sin(2 * g)) * Math.PI / 180;  // ecliptic lon
  const eps = 23.439 * Math.PI / 180;                            // obliquity
  const ra   = Math.atan2(Math.cos(eps) * Math.sin(lambda), Math.cos(lambda));
  const decl = Math.asin(Math.sin(eps) * Math.sin(lambda));
  return { ra, decl };
}

// lat/lon (radians) -> point on the globe, in Earth's own frame (matches the texture mapping)
function vecFromLatLonRad(lat, lon) {
  return new THREE.Vector3(
    Math.cos(lat) * Math.cos(lon),
    Math.sin(lat),
    -Math.cos(lat) * Math.sin(lon),
  );
}

// point the sun (light + sphere + glow + shader) at the real sub-solar location for `date`
function updateSun(date) {
  if (!earth || !earthMat) return;
  const { ra, decl } = sunRaDec(date);
  const gmst = earthRotationY(date);
  // sub-solar point: latitude = declination, longitude = RA − GMST (east positive)
  const local = vecFromLatLonRad(decl, ra - gmst);
  const world = local.applyQuaternion(earth.quaternion).normalize();   // Earth has spun to `gmst`

  earthMat.uniforms.sunDir.value.copy(world);
  if (sunLight) sunLight.position.copy(world).multiplyScalar(50);
  if (sunMesh)  sunMesh.position.copy(world).multiplyScalar(60);
  if (sunGlow)  sunGlow.position.copy(sunMesh.position);
}

// which satellite is under the cursor right now? (-1 if none)
function pickAt(e) {
  if (!instMesh) return -1;
  const rect = renderer.domElement.getBoundingClientRect();
  pointer.x =  ((e.clientX - rect.left) / rect.width)  * 2 - 1;
  pointer.y = -((e.clientY - rect.top)  / rect.height) * 2 + 1;
  raycaster.setFromCamera(pointer, camera);
  const hits = raycaster.intersectObject(instMesh);
  if (hits.length) return hits[0].instanceId;
  // fingers are much bigger than satellites: on touch, take the nearest visible one within ~28px
  const type = e.pointerType || lastPointerType;   // older Safari's click events carry no pointerType
  return type === 'touch' || type === 'pen' ? nearestOnScreen(e.clientX - rect.left, e.clientY - rect.top, rect, 28) : -1;
}

const _v = new THREE.Vector3(), _toCam = new THREE.Vector3();
function nearestOnScreen(x, y, rect, maxPx) {
  let best = -1, bestD2 = maxPx * maxPx;
  const cam = camera.position;
  for (let i = 0; i < satellites.length; i++) {
    _v.set(posArray[i * 3], posArray[i * 3 + 1], posArray[i * 3 + 2]);
    // skip satellites hidden behind the Earth (segment satellite->camera crosses the unit sphere)
    _toCam.subVectors(cam, _v);
    const len = _toCam.length(); _toCam.divideScalar(len);
    const b = _v.dot(_toCam), c = _v.lengthSq() - 1, disc = b * b - c;
    if (disc > 0) { const t = -b - Math.sqrt(disc); if (t > 0 && t < len) continue; }
    _v.project(camera);
    if (_v.z > 1) continue;                        // behind the camera
    const sx = (_v.x + 1) / 2 * rect.width, sy = (1 - _v.y) / 2 * rect.height;
    const d2 = (sx - x) ** 2 + (sy - y) ** 2;
    if (d2 < bestD2) { bestD2 = d2; best = i; }
  }
  return best;
}

// click -> select, draw trail, report details
function onClick(e) {
  const i = pickAt(e);
  if (i < 0) return;
  selectOne(i);
}

// shared selection logic (used by click and by "near me")
function selectOne(i) {
  selectedIndex = i;
  highlight.visible = true;
  const sat = satellites[i];
  buildTrail(sat);
  const p = positionAt(sat, simDate);
  if (selectHandler) selectHandler({ ...sat, altKm: p.altKm, speedKmS: p.speedKmS });
}

// mouse move -> hover report (name/alt/speed near the cursor)
function onMove(e) {
  if (e.pointerType && e.pointerType !== 'mouse') return;   // no hover on touch screens (tap selects instead)
  const i = pickAt(e);
  if (i === hoveredIndex) return;   // nothing changed
  hoveredIndex = i;
  renderer.domElement.style.cursor = i >= 0 ? 'pointer' : 'default';
  if (!hoverHandler) return;
  if (i < 0) { hoverHandler(null, e.clientX, e.clientY); return; }
  const sat = satellites[i];
  const p = positionAt(sat, simDate);
  hoverHandler({ ...sat, altKm: p.altKm, speedKmS: p.speedKmS }, e.clientX, e.clientY);
}

// one orbital period (ms): step forward until the path LEAVES its start, then RETURNS
function findPeriodMs(sat, t0) {
  // real data knows its period (from the TLE mean motion): no search needed, and it's exact
  if (sat.periodMinutes > 0) return sat.periodMinutes * 60000;
  const start = positionAt(sat, new Date(t0));
  let left = false;
  for (let m = 1; m <= 24 * 60; m++) {
    const p = positionAt(sat, new Date(t0 + m * 60000));
    const dx = p.x - start.x, dy = p.y - start.y, dz = p.z - start.z;
    const dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
    if (!left) { if (dist > 0.5) left = true; }
    else if (dist < 0.15) return m * 60000;
  }
  return 24 * 60 * 60000;   // fallback: 24h
}

// trace the selected satellite's full orbit as a faint line
function buildTrail(sat) {
  if (trailLine) {
    scene.remove(trailLine);
    trailLine.geometry.dispose();
    trailLine.material.dispose();
    trailLine = null;
  }

  const t0 = simDate.getTime();
  const periodMs = findPeriodMs(sat, t0);

  const SAMPLES = 256;
  const pts = [];
  for (let i = 0; i <= SAMPLES; i++) {
    const p = positionAt(sat, new Date(t0 + periodMs * i / SAMPLES));
    pts.push(new THREE.Vector3(p.x, p.y, p.z));
  }

  const c = satColor(sat);
  const mat = new THREE.LineBasicMaterial({ color: new THREE.Color(c[0], c[1], c[2]), transparent: true, opacity: 0.5 });
  trailLine = new THREE.Line(new THREE.BufferGeometry().setFromPoints(pts), mat);
  scene.add(trailLine);
}

// toggle faint orbit lines for EVERY satellite (one merged LineSegments, coloured by group)
export function showAllTrails(on) {
  if (allTrails) {
    scene.remove(allTrails);
    allTrails.geometry.dispose();
    allTrails.material.dispose();
    allTrails = null;
  }
  if (!on) return;

  const t0 = simDate.getTime();
  const N = 96;                 // samples per orbit (coarser than a single trail, but there are hundreds)
  const positions = [];
  const colors = [];
  for (const sat of satellites) {
    const periodMs = findPeriodMs(sat, t0);
    const c = satColor(sat);
    let prev = null;
    for (let i = 0; i <= N; i++) {
      const p = positionAt(sat, new Date(t0 + periodMs * i / N));
      if (prev) {
        positions.push(prev.x, prev.y, prev.z, p.x, p.y, p.z);   // one segment
        colors.push(c[0], c[1], c[2], c[0], c[1], c[2]);
      }
      prev = p;
    }
  }

  const geo = new THREE.BufferGeometry();
  geo.setAttribute('position', new THREE.Float32BufferAttribute(positions, 3));
  geo.setAttribute('color', new THREE.Float32BufferAttribute(colors, 3));
  const mat = new THREE.LineBasicMaterial({ vertexColors: true, transparent: true, opacity: 0.22 });
  allTrails = new THREE.LineSegments(geo, mat);
  scene.add(allTrails);
}

// summary analytics for the whole fleet
export function getStats() {
  const byGroup = {};
  for (const sat of satellites) {
    const g = sat.group || 'Other';
    const p = positionAt(sat, simDate);
    const b = byGroup[g] || (byGroup[g] = { count: 0, altMin: Infinity, altMax: -Infinity, speedSum: 0 });
    b.count++;
    b.altMin = Math.min(b.altMin, p.altKm);
    b.altMax = Math.max(b.altMax, p.altKm);
    b.speedSum += p.speedKmS;
  }
  return { total: satellites.length, byGroup };
}

// move every satellite model to where it is at simDate
function updatePositions() {
  if (!instMesh) return;
  for (let i = 0; i < satellites.length; i++) {
    const p = positionAt(satellites[i], simDate);
    posArray[i * 3]     = p.x;
    posArray[i * 3 + 1] = p.y;
    posArray[i * 3 + 2] = p.z;

    dummy.position.set(p.x, p.y, p.z);
    dummy.scale.setScalar(SAT_SIZE);
    dummy.lookAt(0, 0, 0);          // point each satellite toward Earth
    dummy.updateMatrix();
    instMesh.setMatrixAt(i, dummy.matrix);
  }
  instMesh.instanceMatrix.needsUpdate = true;

  // keep the highlight ring glued to the selected satellite as it moves
  if (selectedIndex >= 0 && highlight) {
    highlight.position.set(posArray[selectedIndex * 3], posArray[selectedIndex * 3 + 1], posArray[selectedIndex * 3 + 2]);
  }
}

function resize() {
  // size from the canvas box (100dvh on mobile) so the browser's address bar doesn't crop the globe
  const c = renderer.domElement;
  const w = c.clientWidth || window.innerWidth, h = c.clientHeight || window.innerHeight;
  renderer.setSize(w, h, false);
  camera.aspect = w / h;
  camera.updateProjectionMatrix();
}

// ---------------------------------------------------------------- contract (stubs for next steps)
// bake a flat colour into a geometry's vertices (so merged parts can differ in colour)
function paint(geo, r, g, b) {
  const n = geo.attributes.position.count;
  const col = new Float32Array(n * 3);
  for (let i = 0; i < n; i++) { col[i * 3] = r; col[i * 3 + 1] = g; col[i * 3 + 2] = b; }
  geo.setAttribute('color', new THREE.BufferAttribute(col, 3));
  return geo;
}

// a realistic comms satellite: gold-foil bus, segmented solar wings, parabolic dish, antenna
const GOLD  = [0.83, 0.64, 0.22];   // MLI thermal foil
const GREY  = [0.26, 0.26, 0.28];   // booms / frames
const BLUE  = [0.07, 0.14, 0.45];   // solar cells
const SILV  = [0.70, 0.70, 0.73];   // dish / antenna

function makeSatGeometry() {
  const parts = [];
  const add = (geo, c) => { paint(geo, c[0], c[1], c[2]); parts.push(geo); };

  // --- central bus (gold foil box) with slightly darker end caps
  add(new THREE.BoxGeometry(0.95, 1.05, 1.5), GOLD);
  const capF = new THREE.BoxGeometry(0.98, 1.08, 0.08); capF.translate(0, 0, 0.78); add(capF, GREY);
  const capB = new THREE.BoxGeometry(0.98, 1.08, 0.08); capB.translate(0, 0, -0.78); add(capB, GREY);

  // --- two solar wings, each a boom + 3 cell panels + 2 frame rails
  for (const side of [-1, 1]) {
    const boom = new THREE.BoxGeometry(0.9, 0.08, 0.08); boom.translate(side * 0.9, 0, 0); add(boom, GREY);

    for (let k = 0; k < 3; k++) {
      const x = side * (1.55 + k * 1.1);                 // panels march outward
      const panel = new THREE.BoxGeometry(1.0, 0.04, 1.3); panel.translate(x, 0, 0); add(panel, BLUE);
    }
    // frame rails running the length of the wing
    const railX = side * 2.65, railLen = 3.3;
    const rTop = new THREE.BoxGeometry(railLen, 0.05, 0.05); rTop.translate(railX, 0,  0.62); add(rTop, GREY);
    const rBot = new THREE.BoxGeometry(railLen, 0.05, 0.05); rBot.translate(railX, 0, -0.62); add(rBot, GREY);
  }

  // --- parabolic high-gain dish on the Earth-facing side (+z), with a feed horn
  const dish = new THREE.CylinderGeometry(0.0, 0.5, 0.45, 18, 1, true);
  dish.rotateX(Math.PI / 2); dish.translate(0, 0, 1.05); add(dish, SILV);
  const feed = new THREE.CylinderGeometry(0.04, 0.04, 0.5, 8);
  feed.rotateX(Math.PI / 2); feed.translate(0, 0, 1.25); add(feed, GREY);

  // --- omni antenna rod on the far side (-z)
  const rod = new THREE.BoxGeometry(0.05, 0.05, 0.7); rod.translate(0, 0, -1.15); add(rod, SILV);

  return mergeGeometries(parts);
}

export function setSatellites(list) {
  // keep the current selection if the satellite is still in the new list (indices change on reload)
  const keepId = selectedIndex >= 0 ? satellites[selectedIndex]?.id : undefined;
  satellites = list || [];
  console.log(`[scene] received ${satellites.length} satellites`);
  selectedIndex = keepId === undefined ? -1 : satellites.findIndex(s => s.id === keepId);
  hoveredIndex = -1;
  if (selectedIndex < 0) clearSelection();

  // clear any previous mesh
  if (instMesh) {
    scene.remove(instMesh);
    instMesh.geometry.dispose();
    instMesh.material.dispose();
    instMesh = null;
  }

  const n = satellites.length;
  posArray = new Float32Array(n * 3);   // filled by updatePositions

  const geo = makeSatGeometry();
  const mat = new THREE.MeshStandardMaterial({ vertexColors: true, metalness: 0.5, roughness: 0.5 });
  instMesh = new THREE.InstancedMesh(geo, mat, n);
  instMesh.instanceMatrix.setUsage(THREE.DynamicDrawUsage);
  scene.add(instMesh);   // group is now shown by the orbit-trail colour, not the model tint

  updatePositions();   // place them before the first frame
}

export function onSelect(cb) {
  selectHandler = cb;   // called with { id, name, group, altKm, speedKmS } on each click
}

export function onHover(cb) {
  hoverHandler = cb;    // called with (sat|null, clientX, clientY) as the mouse moves
}

// lat/lon (degrees) -> unit vector on the globe, in Earth's own (unrotated) frame
function latLonToVec(lat, lon) {
  return vecFromLatLonRad(lat * Math.PI / 180, lon * Math.PI / 180);
}

// place a marker at a lat/lon on Earth and select the closest satellite ("near me")
export function nearestTo(lat, lon) {
  if (!posArray || !satellites.length || !earth) return null;

  const local = latLonToVec(lat, lon);                            // point on the globe
  const world = local.clone().applyQuaternion(earth.quaternion);  // where it is right now (Earth has spun)

  markLocation(lat, lon);

  // nearest satellite by straight-line distance to that ground point (in world space)
  let best = -1, bestD = Infinity;
  for (let i = 0; i < satellites.length; i++) {
    const dx = posArray[i * 3] - world.x, dy = posArray[i * 3 + 1] - world.y, dz = posArray[i * 3 + 2] - world.z;
    const d = dx * dx + dy * dy + dz * dz;
    if (d < bestD) { bestD = d; best = i; }
  }
  if (best < 0) return null;

  selectOne(best);
  const sat = satellites[best];
  const p = positionAt(sat, simDate);
  return { ...sat, altKm: p.altKm, speedKmS: p.speedKmS, distanceKm: Math.sqrt(bestD) * EARTH_RADIUS_KM };
}

export function setTime(date) {
  simDate = (date instanceof Date) ? date : new Date(date);
}

// ---------------------------------------------------------------- integration additions
export function setTimeScale(n) { timeScale = Number(n) || 0; }
export function getTimeScale() { return timeScale; }
export function getSimDate() { return new Date(simDate.getTime()); }

/** Select a loaded satellite by id (fires onSelect). Returns false if it isn't loaded. */
export function selectById(id) {
  const i = satellites.findIndex(s => s.id === id);
  if (i < 0) return false;
  selectOne(i);
  return true;
}

export function clearSelection() {
  selectedIndex = -1;
  if (highlight) highlight.visible = false;
  if (trailLine) {
    scene.remove(trailLine);
    trailLine.geometry.dispose();
    trailLine.material.dispose();
    trailLine = null;
  }
  clearTrack();
}

/** Red "you are here" dot on the globe (child of Earth). Returns its current world position. */
export function markLocation(lat, lon) {
  if (!earth) return null;
  const local = latLonToVec(lat, lon);
  if (!meMarker) {
    meMarker = new THREE.Mesh(
      new THREE.SphereGeometry(0.02, 16, 16),
      new THREE.MeshBasicMaterial({ color: 0xff3344 })
    );
    earth.add(meMarker);   // child of Earth, so it rides along as the globe rotates
  }
  meMarker.position.copy(local);
  return local.clone().applyQuaternion(earth.quaternion);
}

// ---- camera focus on a place ("above me")
// Flies the camera to look straight down on lat/lon, then keeps following it as the Earth turns,
// until the user drags the globe. Zooming (wheel / pinch) keeps following.
let follow = null;        // { lat, lon }
let camFly = null;        // { fromDir, fromDist, toDist, t0, dur }
const _q = new THREE.Quaternion(), _qId = new THREE.Quaternion();

export function focusLocation(lat, lon, { distance = 2.2, durationMs = 1400 } = {}) {
  if (!earth) return;
  follow = { lat, lon };
  controls.target.set(0, 0, 0);
  camFly = { fromDir: camera.position.clone().normalize(), fromDist: camera.position.length(),
             toDist: Math.min(Math.max(distance, controls.minDistance), controls.maxDistance),
             t0: performance.now(), dur: durationMs };
}

export function stopFollow() { follow = null; camFly = null; }

function updateCameraFollow(now) {
  if (!follow || !earth) return;
  const target = latLonToVec(follow.lat, follow.lon).applyQuaternion(earth.quaternion).normalize();
  let dir = target, dist = camera.position.length();
  if (camFly) {
    const k = Math.min(1, (now - camFly.t0) / camFly.dur);
    const e = k < 0.5 ? 2 * k * k : 1 - Math.pow(-2 * k + 2, 2) / 2;         // ease in-out
    _q.setFromUnitVectors(camFly.fromDir, target);                            // works even for opposite sides
    dir = camFly.fromDir.clone().applyQuaternion(_qId.clone().slerp(_q, e));
    dist = camFly.fromDist + (camFly.toDist - camFly.fromDist) * e;
    if (k >= 1) camFly = null;
  }
  camera.position.copy(dir).multiplyScalar(dist);
}

// a drag (rotate / pan) hands the camera back to the user
// (a two-finger pinch is a zoom, so only a single-pointer drag counts)
const downPointers = new Map();
function watchDrag(canvas) {
  canvas.addEventListener('pointerdown', (e) => { downPointers.set(e.pointerId, { x: e.clientX, y: e.clientY }); });
  const up = (e) => downPointers.delete(e.pointerId);
  canvas.addEventListener('pointerup', up);
  canvas.addEventListener('pointercancel', up);
  canvas.addEventListener('pointerleave', up);
  canvas.addEventListener('pointermove', (e) => {
    const from = downPointers.get(e.pointerId);
    if (follow && from && downPointers.size === 1 && Math.hypot(e.clientX - from.x, e.clientY - from.y) > 6) stopFollow();
  });
}

// ---- time-labelled track (backend GET /api/satellites/{id}/track)
// Track points are Earth-fixed (same axes as the Earth mesh), so the track is a CHILD of the Earth.
// As the Earth turns, the satellite reaches each marker exactly at the marker's time.
let trackGroup = null;

export function clearTrack() {
  if (!trackGroup) return;
  trackGroup.traverse(o => {
    o.geometry?.dispose();
    if (o.material) { o.material.map?.dispose(); o.material.dispose(); }
  });
  trackGroup.parent?.remove(trackGroup);
  trackGroup = null;
}

export function showTrack(track, color = '#ffdd55') {
  clearTrack();
  if (!earth || !track?.points?.length) return;
  trackGroup = new THREE.Group();
  const pts = track.points.map(p => new THREE.Vector3(p.x, p.y, p.z));
  const now = Math.max(0, Math.min(track.nowIndex, pts.length - 1));
  const col = new THREE.Color(color);

  // past: dim solid; future: brighter dashed
  if (now > 0) {
    trackGroup.add(new THREE.Line(new THREE.BufferGeometry().setFromPoints(pts.slice(0, now + 1)),
      new THREE.LineBasicMaterial({ color: col, transparent: true, opacity: 0.35 })));
  }
  if (now < pts.length - 1) {
    const fut = new THREE.Line(new THREE.BufferGeometry().setFromPoints(pts.slice(now)),
      new THREE.LineDashedMaterial({ color: col, dashSize: 0.025, gapSize: 0.015, transparent: true, opacity: 0.95 }));
    fut.computeLineDistances();
    trackGroup.add(fut);
  }

  // time labels at round LOCAL clock times (e.g. 14:15, 14:30), at most ~8 across the window.
  // Track samples rarely land exactly on a round minute, so interpolate between the two samples around it.
  const P = track.points;
  const spanMin = (P[P.length - 1].offsetSec - P[0].offsetSec) / 60;
  const everyMs = ([5, 10, 15, 30, 60, 120, 240, 480].find(m => spanMin / m <= 8) || 720) * 60000;
  const tz = new Date().getTimezoneOffset() * 60000;      // align to local clock boundaries (e.g. IST +5:30)
  const refMs = Date.parse(track.referenceTime);
  const dotGeo = new THREE.SphereGeometry(0.008, 8, 8);
  const dotMat = new THREE.MeshBasicMaterial({ color: col });
  const addMark = (pos, text, past) => {
    const dot = new THREE.Mesh(dotGeo, dotMat);
    dot.position.copy(pos);
    trackGroup.add(dot);
    const label = makeLabel(text, past ? '#9fb0c8' : '#ffffff');
    label.position.copy(pos).multiplyScalar(1.035);
    trackGroup.add(label);
  };
  for (let i = 1; i < P.length; i++) {
    const t0 = Date.parse(P[i - 1].t), t1 = Date.parse(P[i].t);
    const b = Math.floor((t1 - tz) / everyMs) * everyMs + tz;   // last round time <= t1
    if (b <= t0 || b > t1) continue;
    const f = (b - t0) / (t1 - t0);
    const pos = new THREE.Vector3().lerpVectors(pts[i - 1], pts[i], f);
    if (Math.abs(b - refMs) < everyMs / 4) continue;            // too close to "now": skip to avoid overlap
    addMark(pos, new Date(b).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }), b < refMs);
  }
  addMark(pts[now], 'now', false);
  earth.add(trackGroup);
}

function makeLabel(text, color) {
  const c = document.createElement('canvas');
  c.width = 256; c.height = 64;
  const ctx = c.getContext('2d');
  ctx.font = '600 34px system-ui, sans-serif';
  ctx.textAlign = 'center'; ctx.textBaseline = 'middle';
  ctx.fillStyle = 'rgba(8,12,20,0.65)';
  const w = ctx.measureText(text).width + 24;
  ctx.fillRect(128 - w / 2, 10, w, 44);
  ctx.fillStyle = color;
  ctx.fillText(text, 128, 33);
  const tex = new THREE.CanvasTexture(c);
  tex.colorSpace = THREE.SRGBColorSpace;
  const s = new THREE.Sprite(new THREE.SpriteMaterial({ map: tex, transparent: true, depthWrite: false }));
  s.scale.set(0.16, 0.04, 1);
  return s;
}

// ---- 3D zones (backend GET /api/zones): rotation-symmetric, so they live in the scene, not on the Earth
let zoneGroup = null;

export function showZones(zones) {
  if (zoneGroup) {
    zoneGroup.traverse(o => { o.geometry?.dispose(); o.material?.dispose(); });
    scene.remove(zoneGroup);
    zoneGroup = null;
  }
  if (!zones || !zones.length) return;
  zoneGroup = new THREE.Group();
  for (const z of zones) {
    const color = new THREE.Color(z.color);
    if (z.id === 'LEO' || z.id === 'MEO') {
      // faint shell at the zone's outer boundary + an equatorial ring to read its radius
      zoneGroup.add(new THREE.Mesh(new THREE.SphereGeometry(z.outerRadius, 64, 48),
        new THREE.MeshBasicMaterial({ color, transparent: true, opacity: z.id === 'LEO' ? 0.07 : 0.035,
                                      depthWrite: false, side: THREE.DoubleSide })));
      const ring = new THREE.Mesh(new THREE.RingGeometry(z.outerRadius * 0.997, z.outerRadius, 128),
        new THREE.MeshBasicMaterial({ color, transparent: true, opacity: 0.6, side: THREE.DoubleSide, depthWrite: false }));
      ring.rotation.x = Math.PI / 2;
      zoneGroup.add(ring);
    } else if (z.id === 'GEO') {
      // the geostationary belt: a thin bright torus in the equatorial plane
      const mid = (z.innerRadius + z.outerRadius) / 2;
      const belt = new THREE.Mesh(new THREE.TorusGeometry(mid, 0.03, 8, 160),
        new THREE.MeshBasicMaterial({ color, transparent: true, opacity: 0.45, depthWrite: false }));
      belt.rotation.x = Math.PI / 2;
      zoneGroup.add(belt);
    } else if (!z.orbital) {
      // Van Allen radiation belts: flattened tori around the equator
      const mid = (z.innerRadius + z.outerRadius) / 2, tube = (z.outerRadius - z.innerRadius) / 2;
      const belt = new THREE.Mesh(new THREE.TorusGeometry(mid, tube, 24, 96),
        new THREE.MeshBasicMaterial({ color, transparent: true, opacity: 0.05, depthWrite: false, side: THREE.DoubleSide }));
      belt.rotation.x = Math.PI / 2;
      belt.scale.z = 0.6;   // flatten toward the poles (after rotation, local z is world y)
      zoneGroup.add(belt);
    }
    // HEO (out to ~63 Earth radii) is legend-only: a shell that large would wrap the camera
  }
  scene.add(zoneGroup);
}

export { EARTH_RADIUS_KM };