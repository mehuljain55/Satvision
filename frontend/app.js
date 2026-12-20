// app.js: UI bootstrap. Wires data.js (backend) to scene.js (3D) and drives the sidebar.
//
// Status card: shows whether the server is online/offline and what the 3D view is showing:
//   LIVE (CelesTrak via server) · SAMPLE (server's bundled TLEs) · CACHED (server kept last good data)
//   MOCK (fake demo orbits, server unreachable) · LAST LOADED (server went offline after loading real data)

import {
  initScene, setSatellites, setTime, onSelect, onHover, nearestTo, showAllTrails, getStats,
  setTimeScale, getTimeScale, getSimDate, selectById, clearSelection, showTrack,
  showZones, markLocation, focusLocation,
} from './scene.js';
import { api, loadGroups, loadSatellites, loadOne, positionAt, resetData, dataSource } from './data.js';
import { API_BASE, DEFAULT_GROUPS, DEFAULT_TIME_SCALE, MAX_PER_GROUP, DEFAULT_MAX_PER_GROUP } from './config.js';

const $ = (id) => document.getElementById(id);
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const fmtTime = (d) => new Date(d).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
const fmtKm = (n) => Math.round(n).toLocaleString();

const state = {
  server: 'checking',          // 'online' | 'offline' | 'checking'
  etl: null,                   // last /api/etl/status
  groups: [],                  // from /api/groups (or mock groups)
  selectedGroups: new Set(),
  sats: [],                    // what the scene shows
  selected: null,              // { sat, detail, track, token }
  userLoc: null,               // { lat, lon, heightM }
  pathsOn: false,
  zonesOn: false,
};

// (boot sequence is at the END of this file, after every declaration it uses)

// ------------------------------------------------------------------ server status
let checking = false;
async function checkServer() {
  if (checking) return;
  checking = true;
  try {
    const before = state.server;
    const wasReady = !!state.etl?.lastRun?.status;
    try {
      state.etl = await api.etlStatus();
      state.server = 'online';
    } catch {
      state.server = 'offline';
    }
    const ready = state.server === 'online' && !!state.etl?.lastRun?.status;

    // keep each group's data source (celestrak / fallback / kept) current for the status badge
    if (ready && dataSource === 'backend') {
      const fresh = await api.groups().catch(() => null);
      if (fresh) state.groups = fresh;
    }
    renderStatus();

    if (before === 'checking') return;                  // the first load is done by the boot code
    if (state.server === 'online' && !ready) {          // server still downloading data: poll faster
      setTimeout(checkServer, 3000);
    } else if (ready && dataSource === 'mock' && before === 'offline') {
      toast('Server is back online. Loading real data…');
      resetData();
      await reloadAll();
    } else if (ready && dataSource === 'backend' && (!wasReady || state.sats.length === 0)) {
      toast('Satellite data is ready.');
      resetData();
      await reloadAll();
    }
  } finally {
    checking = false;
  }
}

function dataKind() {
  if (dataSource === 'mock') return 'mock';
  if (state.server === 'offline') return 'last';
  const loaded = state.groups.filter(g => state.selectedGroups.has(g.id));
  if (loaded.some(g => g.source === 'fallback')) return 'sample';
  if (loaded.some(g => g.source === 'kept')) return 'cached';
  return 'live';
}

function renderStatus() {
  const el = $('status');
  const kind = dataKind();
  const loading = state.server === 'online' && !state.etl?.lastRun?.status;
  const updated = state.groups.map(g => g.updatedAt).filter(Boolean).sort().pop();

  let cls, dot, head, badge, sub, action = '';
  if (state.server === 'checking') {
    cls = 'st-warn'; dot = '#ffd24a'; head = 'Connecting to server…'; badge = ''; sub = esc(API_BASE);
  } else if (state.server === 'online') {
    cls = kind === 'live' ? 'st-online' : 'st-warn'; dot = '#4cd07d';
    head = `Server online <span class="muted">· store: ${esc(state.etl?.store ?? '?')}</span>`;
    if (loading) { badge = '<span class="badge b-sample">LOADING</span>'; sub = 'Server is downloading satellite data (about 20 s)…'; }
    else if (kind === 'mock') {
      badge = '<span class="badge b-mock">MOCK DATA</span>';
      sub = 'Showing fake demo orbits. Real data is available.';
      action = '<button id="loadreal">Load real data</button>';
    } else if (kind === 'sample') { badge = '<span class="badge b-sample">SAMPLE DATA</span>'; sub = 'Server could not reach CelesTrak, so it is using its bundled TLE sample. Positions are real orbits, but the TLEs may be older.'; }
    else if (kind === 'cached') { badge = '<span class="badge b-cached">CACHED DATA</span>'; sub = 'Last CelesTrak refresh failed, so the server is serving the previous good data.'; }
    else { badge = '<span class="badge b-live">LIVE DATA</span>'; sub = `Real TLEs from CelesTrak${updated ? ' · updated ' + fmtTime(updated) : ''}`; }
  } else {
    cls = 'st-offline'; dot = '#ff5a64'; head = 'Server offline';
    if (kind === 'mock') { badge = '<span class="badge b-mock">MOCK DATA</span>'; sub = 'Cannot reach the server, so these are fake demo orbits. Retrying every 15 s.'; }
    else { badge = '<span class="badge b-cached">LAST LOADED</span>'; sub = 'Showing the real data loaded earlier (positions are still computed in the browser). Search, tracks, zones and "above me" need the server.'; }
  }
  el.className = cls;
  el.innerHTML = `<div class="row"><span class="dot" style="background:${dot}"></span><span>${head}</span>
    <span style="margin-left:auto">${badge}</span></div><div class="sub">${sub}</div>${action}`;
  $('loadreal')?.addEventListener('click', async () => { resetData(); await reloadAll(); });

  const online = state.server === 'online' && dataSource === 'backend';
  $('zones').disabled = !online;
  $('zones').title = online ? 'Show LEO / MEO / GEO shells and radiation belts' : 'Needs the server';
}

// ------------------------------------------------------------------ groups & loading
async function reloadAll() {
  state.groups = await loadGroups();
  if (!state.selectedGroups.size) {
    const defaults = DEFAULT_GROUPS.filter(id => state.groups.some(g => g.id === id));
    (defaults.length ? defaults : state.groups.map(g => g.id)).forEach(id => state.selectedGroups.add(id));
  }
  for (const id of [...state.selectedGroups]) if (!state.groups.some(g => g.id === id)) state.selectedGroups.delete(id);
  renderGroups();
  await reloadSatellites();
  renderStatus();
}

async function reloadSatellites() {
  $('loaded').textContent = 'Loading satellites…';
  state.sats = await loadSatellites([...state.selectedGroups]);
  setSatellites(state.sats);
  const capped = [...state.selectedGroups].filter(id => {
    const g = state.groups.find(x => x.id === id);
    return g && g.count > (MAX_PER_GROUP[id] ?? DEFAULT_MAX_PER_GROUP);
  });
  $('loaded').textContent = `Showing ${state.sats.length.toLocaleString()} satellites` +
    (capped.length ? ` (${capped.join(', ')} capped at ${(MAX_PER_GROUP[capped[0]] ?? DEFAULT_MAX_PER_GROUP).toLocaleString()})` : '');
  if (state.pathsOn) { showAllTrails(true); renderStats(); }
}

function renderGroups() {
  $('groups').innerHTML = state.groups.map(g => `
    <label class="chip"><input type="checkbox" data-g="${esc(g.id)}" ${state.selectedGroups.has(g.id) ? 'checked' : ''}>
      <span class="sw" style="background:${esc(g.color)}"></span>${esc(g.label)}
      <span class="n">${g.count ? g.count.toLocaleString() : ''}</span></label>`).join('');
  $('groups').querySelectorAll('input').forEach(cb => cb.addEventListener('change', async () => {
    cb.checked ? state.selectedGroups.add(cb.dataset.g) : state.selectedGroups.delete(cb.dataset.g);
    await reloadSatellites();
    renderStatus();
  }));
}

// ------------------------------------------------------------------ selection & info panel
async function select(id) {
  if (selectById(id)) return;
  if (dataSource !== 'backend' || state.server !== 'online') { toast('That satellite is not loaded.'); return; }
  try {
    const sat = await loadOne(id);               // not in the selected groups: add it to the scene
    state.sats = [...state.sats, sat];
    setSatellites(state.sats);
    selectById(id);
  } catch (e) { toast('Could not load satellite: ' + e.message); }
}

async function openInfo(sat) {
  const token = Symbol();
  state.selected = { sat, token, detail: null, track: null, passes: null };
  renderInfo();
  if (dataSource !== 'backend' || state.server !== 'online') return;
  const at = getSimDate().toISOString();
  const [detail, track] = await Promise.all([
    api.satellite(sat.id, { at }).catch(() => null),
    api.track(sat.id, { at }).catch(() => null),
  ]);
  if (state.selected?.token !== token) return;     // user picked another one meanwhile
  Object.assign(state.selected, { detail, track });
  if (track) showTrack(track, sat.color);
  renderInfo();
  loadPasses();
}

async function loadPasses() {
  const s = state.selected;
  if (!s || !state.userLoc || dataSource !== 'backend' || state.server !== 'online') return;
  const { lat, lon, heightM } = state.userLoc;
  const passes = await api.passes(s.sat.id, { lat, lon, heightM, from: getSimDate(), hours: 24 }).catch(() => null);
  if (state.selected?.token !== s.token) return;
  s.passes = passes;
  renderInfo();
}

function renderInfo() {
  const info = $('info');
  const s = state.selected;
  if (!s) { info.style.display = 'none'; return; }
  const p = positionAt(s.sat, getSimDate());
  const d = s.detail?.satellite;
  const zone = s.detail?.position?.zone;
  const zoneColor = { LEO: '#4FC3F7', MEO: '#81C784', GEO: '#FFB74D', HEO: '#E57373' }[zone] || '#ccc';
  let html = `<span id="infoclose" title="close">×</span>
    <b class="name">${esc(s.sat.name)}</b><br>
    <span class="k">NORAD ${s.sat.id > 0 ? s.sat.id : '—'} · ${esc(s.sat.group)}</span>
    ${zone ? ` <span class="zone" style="background:${zoneColor}">${zone}</span>` : ''}<hr>
    <div class="grid">
      <span class="k">altitude</span><span id="i-alt">${fmtKm(p.altKm)} km</span>
      <span class="k">speed</span><span id="i-spd">${p.speedKmS.toFixed(2)} km/s</span>`;
  if (d) {
    html += `
      <span class="k">period</span><span>${d.periodMinutes.toFixed(1)} min</span>
      <span class="k">inclination</span><span>${d.inclinationDeg.toFixed(1)}°</span>
      <span class="k">perigee/apogee</span><span>${fmtKm(d.perigeeKm)} / ${fmtKm(d.apogeeKm)} km</span>
      <span class="k">orbit</span><span>${d.orbitClass}</span>
      <span class="k">TLE age</span><span>${s.detail.tleAgeDays} days</span>`;
  }
  html += `</div>`;
  if (s.track) {
    const first = s.track.points[0], last = s.track.points[s.track.points.length - 1];
    html += `<hr><span class="k">path</span> ${esc(first.label)} → ${esc(last.label)}
      <div class="muted" style="font-size:12px">solid = past · dashed = future · labels = local time</div>
      <div class="muted" style="font-size:12px">accuracy: ${esc(s.track.accuracyHint)}</div>`;
    if (s.track.zoneTransitions?.length) {
      html += s.track.zoneTransitions.map(z => `<div style="font-size:12px">↕ ${z.from} → ${z.to} at ${fmtTime(z.t)}</div>`).join('');
    }
  } else if (dataSource !== 'backend' || state.server !== 'online') {
    html += `<hr><div class="muted" style="font-size:12px">Details, timed path and passes need the server.</div>`;
  }
  if (state.userLoc && s.passes) {
    const n = s.passes.passes[0];
    html += `<hr><span class="k">next pass over you</span><br>` + (n
      ? `${n.inProgress ? '<b>overhead now</b> · ' : ''}rises ${fmtTime(n.rise)} ${n.riseCompass} → peak ${n.peakElevationDeg}° ${n.peakCompass} → sets ${fmtTime(n.set)} ${n.setCompass}
         <span class="muted">(${Math.round(n.durationSec / 60)} min, ${n.quality})</span>`
      : `<span class="muted">none in the next 24 h above 10°</span>`);
  } else if (!state.userLoc && dataSource === 'backend') {
    html += `<hr><span class="muted" style="font-size:12px">Use 📍 Above me to see when it passes over you.</span>`;
  }
  const wasHidden = info.style.display !== 'block';
  info.innerHTML = html;
  info.style.display = 'block';
  if (wasHidden && mobileMq.matches) setSideCollapsed(true);   // phone: make room for the globe + details
  $('infoclose').onclick = () => { state.selected = null; clearSelection(); renderInfo(); };
}

async function refreshTrackIfStale() {
  const s = state.selected;
  if (!s?.track || state.server !== 'online') return;
  const t = getSimDate().getTime();
  const first = Date.parse(s.track.points[0].t), last = Date.parse(s.track.points[s.track.points.length - 1].t);
  if (t < first || t > first + (last - first) * 0.75) {       // sim time left the useful window
    const track = await api.track(s.sat.id, { at: getSimDate().toISOString() }).catch(() => null);
    if (track && state.selected?.token === s.token) { s.track = track; showTrack(track, s.sat.color); renderInfo(); }
  }
}

// ------------------------------------------------------------------ search
let searchTimer = null;
$('search').addEventListener('input', () => {
  clearTimeout(searchTimer);
  searchTimer = setTimeout(runSearch, 250);
});

async function runSearch() {
  const q = $('search').value.trim();
  const box = $('results');
  if (!q) { box.innerHTML = ''; return; }
  let hits;
  if (dataSource === 'backend' && state.server === 'online') {
    hits = (await api.search({ q, size: 8 }).catch(() => ({ items: [] }))).items
      .map(h => ({ id: h.id, name: h.name, sub: `${h.orbitClass} · ${h.groups.join(', ')}` }));
  } else {
    const ql = q.toLowerCase();
    hits = state.sats.filter(s => s.name.toLowerCase().includes(ql) || String(s.id) === q).slice(0, 8)
      .map(s => ({ id: s.id, name: s.name, sub: s.group }));
  }
  box.innerHTML = hits.length
    ? hits.map(h => `<div class="it" data-id="${h.id}"><span>${esc(h.name)}</span><span class="r">${esc(h.sub)}</span></div>`).join('')
    : '<div class="muted" style="padding:4px 7px">No match</div>';
  box.querySelectorAll('.it').forEach(it => it.addEventListener('click', () => select(Number(it.dataset.id))));
}

// ------------------------------------------------------------------ time controls
$('timebtns').querySelectorAll('button[data-scale]').forEach(b => b.addEventListener('click', () => {
  setTimeScale(Number(b.dataset.scale));
}));
$('now').addEventListener('click', () => { setTime(new Date()); });

function tickUi() {
  const sim = getSimDate();
  const diffMin = Math.round((sim - Date.now()) / 60000);
  const scale = getTimeScale();
  $('clock').innerHTML = `<b>${sim.toLocaleString([], { dateStyle: 'medium', timeStyle: 'medium' })}</b><br>
    <span class="muted">${scale === 0 ? 'paused' : scale + '× speed'} · ${diffMin === 0 ? 'real time' : (diffMin > 0 ? '+' : '') + diffMin + ' min from now'}</span>`;
  $('timebtns').querySelectorAll('button[data-scale]').forEach(b => b.classList.toggle('on', Number(b.dataset.scale) === scale));
  if (state.selected) {                                    // live altitude/speed in the info panel
    const p = positionAt(state.selected.sat, sim);
    if ($('i-alt')) $('i-alt').textContent = `${fmtKm(p.altKm)} km`;
    if ($('i-spd')) $('i-spd').textContent = `${p.speedKmS.toFixed(2)} km/s`;
  }
}

// ------------------------------------------------------------------ above me
$('aboveme').addEventListener('click', () => {
  if (!window.isSecureContext) {   // browsers only give GPS to https:// (or localhost) pages
    toast('“Above me” needs the site on https:// – browsers block location on plain http.');
    $('sky').innerHTML = '<div class="muted" style="padding:4px 7px">Location needs HTTPS. Open the site via https:// (or localhost) to use “Above me”.</div>';
    return;
  }
  if (!navigator.geolocation) { toast('Geolocation is not supported by this browser.'); return; }
  $('sky').innerHTML = '<div class="muted" style="padding:4px 7px">Getting your location…</div>';
  navigator.geolocation.getCurrentPosition(async (pos) => {
    state.userLoc = { lat: pos.coords.latitude, lon: pos.coords.longitude, heightM: pos.coords.altitude ?? 0 };
    markLocation(state.userLoc.lat, state.userLoc.lon);
    focusLocation(state.userLoc.lat, state.userLoc.lon);   // turn the globe to you and follow your spot
    if (dataSource === 'backend' && state.server === 'online') {
      const top = await renderSky();
      if (top) await select(top.id);                        // highest satellite above you: details + path
      else toast('Nothing above 10° right now. Try again in a few minutes or speed up time.');
    } else {                                                // offline: the scene's straight-line nearest
      const n = nearestTo(state.userLoc.lat, state.userLoc.lon);
      $('sky').innerHTML = n ? `<div class="muted" style="padding:4px 7px">Offline: nearest loaded satellite is ${esc(n.name)} (${fmtKm(n.distanceKm)} km)</div>` : '';
    }
    loadPasses();
  }, (err) => {
    const why = { 1: 'permission denied. Allow location for this site and try again.', 2: 'position unavailable.', 3: 'timed out.' }[err.code] || err.message;
    $('sky').innerHTML = `<div class="muted" style="padding:4px 7px">Location unavailable: ${esc(why)}</div>`;
    toast('Could not get your location: ' + why);
  }, { enableHighAccuracy: false, timeout: 15000, maximumAge: 5 * 60000 });
});

async function renderSky() {
  const { lat, lon, heightM } = state.userLoc;
  const sim = getSimDate();
  const at = Math.abs(sim - Date.now()) > 60000 ? sim.toISOString() : undefined;   // time travel only if needed
  const sky = await api.overhead({ lat, lon, heightM, minElevation: 10, at, limit: 10 }).catch(() => null);
  if (!sky) { $('sky').innerHTML = '<div class="muted" style="padding:4px 7px">Could not load the sky.</div>'; return null; }
  $('sky').innerHTML = `<div class="muted" style="padding:2px 7px">${sky.count ? `Above you (${sky.count} shown, highest first):` : 'Nothing above 10° right now.'}</div>` +
    sky.satellites.map(s => `<div class="it" data-id="${s.id}"><span>${esc(s.name)}</span>
      <span class="r">${s.compass} ${Math.round(s.elevationDeg)}° · ${fmtKm(s.rangeKm)} km</span></div>`).join('');
  $('sky').querySelectorAll('.it').forEach(it => it.addEventListener('click', () => select(Number(it.dataset.id))));
  return sky.satellites[0] ?? null;                        // sorted highest first
}

// ------------------------------------------------------------------ zones
$('zones').addEventListener('click', async () => {
  state.zonesOn = !state.zonesOn;
  $('zones').classList.toggle('on', state.zonesOn);
  if (!state.zonesOn) { showZones(null); $('zonelegend').innerHTML = ''; return; }
  const z = await api.zones().catch(() => null);
  if (!z) { toast('Could not load zones.'); state.zonesOn = false; $('zones').classList.remove('on'); return; }
  showZones(z.zones);
  $('zonelegend').innerHTML = z.zones.map(x => `<div class="it" title="${esc(x.description)}">
      <span class="sw" style="display:inline-block;width:10px;height:10px;border-radius:3px;background:${esc(x.color)};margin-top:4px"></span>
      <span>${esc(x.label)}</span><span class="r">${fmtKm(x.innerKm)}–${fmtKm(x.outerKm)} km · ${x.liveCount ?? 0}</span></div>`).join('') +
    '<div class="muted" style="padding:2px 7px;font-size:11px">counts = all satellites the server tracks</div>';
});

// ------------------------------------------------------------------ all paths + analytics
$('allpaths').addEventListener('click', () => {
  state.pathsOn = !state.pathsOn;
  showAllTrails(state.pathsOn);
  $('allpaths').classList.toggle('on', state.pathsOn);
  $('stats').style.display = state.pathsOn ? 'block' : 'none';
  if (state.pathsOn) renderStats();
});

function renderStats() {
  const s = getStats();
  let html = `<h2>Analytics</h2><span class="k">total</span> ${s.total.toLocaleString()} satellites`;
  for (const g of Object.keys(s.byGroup)) {
    const b = s.byGroup[g];
    html += `<div class="row"><b>${esc(g)}</b>: ${b.count}<br>
      <span class="k">alt</span> ${fmtKm(b.altMin)}–${fmtKm(b.altMax)} km ·
      <span class="k">avg speed</span> ${(b.speedSum / b.count).toFixed(2)} km/s</div>`;
  }
  $('stats').innerHTML = html;
}

// ------------------------------------------------------------------ mobile bottom sheet
const mobileMq = window.matchMedia('(max-width: 720px)');
function setSideCollapsed(collapsed) {
  $('side').classList.toggle('collapsed', collapsed);
  $('sidetoggle').textContent = collapsed ? 'Menu' : 'Hide';
  $('sidetoggle').setAttribute('aria-expanded', String(!collapsed));
}
$('sidetoggle').addEventListener('click', () => setSideCollapsed(!$('side').classList.contains('collapsed')));
mobileMq.addEventListener?.('change', (e) => setSideCollapsed(e.matches));
setSideCollapsed(mobileMq.matches);          // phones start with the globe visible

// ------------------------------------------------------------------ toast
let toastTimer = null;
function toast(msg) {
  const t = $('toast');
  t.textContent = msg; t.style.display = 'block';
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { t.style.display = 'none'; }, 3500);
}

// ------------------------------------------------------------------ boot (last: every `let` above is initialised)
initScene($('gl'));
setTimeScale(DEFAULT_TIME_SCALE);
setTime(new Date());

onSelect(sat => openInfo(sat));
onHover((sat, x, y) => {
  const tip = $('tip');
  if (!sat) { tip.style.display = 'none'; return; }
  tip.innerHTML = `<b>${esc(sat.name)}</b> <span class="k">${fmtKm(sat.altKm)} km</span>`;
  tip.style.left = (x + 14) + 'px'; tip.style.top = (y + 12) + 'px'; tip.style.display = 'block';
});

await checkServer();
await reloadAll();
if (state.server === 'online' && !state.etl?.lastRun?.status) setTimeout(checkServer, 3000);
setInterval(checkServer, 15000);
setInterval(tickUi, 250);
setInterval(refreshTrackIfStale, 2000);
