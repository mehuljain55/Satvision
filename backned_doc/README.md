# SatVision: frontend integration guide

Read this first. It explains how the 3D frontend (`index.html`, `scene.js`, `data.js`) talks to the backend.

| File in this folder | What it is |
|---|---|
| `README.md` (this file) | concepts, coordinate system, and the integration flows for each feature |
| [`API_REFERENCE.md`](API_REFERENCE.md) | every endpoint: parameters, response shape, real example JSON, errors |
| [`satvision-types.ts`](satvision-types.ts) | TypeScript types for every response (use them as JSDoc types in plain JS too) |
| [`satvision-api.js`](satvision-api.js) | drop-in ES module client: one function per endpoint, plus the scene and satellite.js helpers |

---

## 1. Basics

| | |
|---|---|
| **Base URL** | `http://localhost:8081/satvision` (local). All API paths start with `/api`. |
| **Format** | JSON, UTF-8. No auth. |
| **Time** | Always ISO-8601 **UTC** strings, e.g. `2026-12-19T17:52:25Z`. Send `at`/`from` the same way (`date.toISOString()`). |
| **Distance / speed** | km and km/s. Angles in degrees. |
| **IDs** | NORAD catalogue numbers (integers). ISS = `25544`. |
| **Errors** | Always `{status, error, message, path, timestamp}`. 400 bad params, 404 unknown satellite/group, 409 ETL already running, 503 data store down. |
| **CORS** | `http://localhost:*`, `http://127.0.0.1:*` and `file://` (origin `null`) are allowed out of the box. |
| **Health** | `GET /satvision/actuator/health` |

```js
import { createSatVisionClient } from './satvision-api.js';
const api = createSatVisionClient('http://localhost:8081/satvision');
const groups = await api.groups();
```

---

## 2. Coordinate system (read this before drawing anything)

Every position the backend returns includes `x, y, z` in **scene units**, so you can feed them straight into Three.js.

- **Unit:** 1 = one Earth radius (6371 km). The Earth mesh is `new THREE.SphereGeometry(1, 64, 64)`.
- **Axes:** Y-up. `+Y` = North Pole, `+X` = longitude 0° on the equator, `-Z` = longitude 90°E.
- **Frame:** **Earth-fixed.** The Earth mesh **must not rotate**. Satellites move around a static Earth, which keeps
  continents and ground tracks lined up. For a "spinning" look, rotate the camera (OrbitControls `autoRotate`)
  or a parent `Group` that holds both the Earth and the satellites.
- **Texture:** a standard equirectangular Earth texture (longitude -180° at the left edge) on the default `SphereGeometry`
  lines up with no extra rotation.

The same mapping in JS (it is `toScene()` in `satvision-api.js`), for anything you compute yourself:

```js
function toScene(latDeg, lonDeg, altKm) {
  const r = 1 + altKm / 6371, lat = latDeg * Math.PI / 180, lon = lonDeg * Math.PI / 180;
  return { x: r * Math.cos(lat) * Math.cos(lon), y: r * Math.sin(lat), z: -r * Math.cos(lat) * Math.sin(lon) };
}
```

`lat/lon/altKm` are also in every position object, for the info panel and 2D maps.

---

## 3. Feature → API map

| UI feature | Call | Notes |
|---|---|---|
| Group filter chips (ISS / Starlink / GPS / ...) | `GET /api/groups` | `label`, `color` and `count` are provided. Use `color` for the satellite points. |
| Load satellites for the 3D view | `GET /api/satellites?group=starlink` | returns TLEs, so you can propagate on the client at 60 fps (§4) |
| Search box | `GET /api/satellites/search?q=...` | name prefix or substring, or a NORAD id; paged |
| Info panel | `GET /api/satellites/{id}` | full elements + current position + `tleAgeDays` |
| **Click a satellite: path with time** | `GET /api/satellites/{id}/track` + `POST /api/tracking/{id}` | §5 |
| Orbit ring | `GET /api/satellites/{id}/orbit` | closed loop, one revolution |
| Live movement without client propagation | `GET /api/positions/stream?group=...` (SSE) | an update every 5 s |
| Time controls (pause / speed up / rewind) | client clock + client propagation, or `GET /api/positions?ids=..&at=` | §6 |
| **3D zones (LEO/MEO/GEO shells, Van Allen belts)** | `GET /api/zones` | §7 |
| **Satellites above me (GPS)** | `GET /api/sky/overhead?lat&lon` | §8 |
| "When will the ISS fly over me?" | `GET /api/sky/passes/25544?lat&lon` | §8 |
| What's above a clicked spot on the globe | `GET /api/zones/region?lat&lon&radiusKm` | §7 |

---

## 4. Startup flow and rendering 10k satellites

```js
const api = createSatVisionClient(BASE);

// 1. Is data ready? On a fresh server the ETL takes about 20 s after boot.
const status = await api.etlStatus();
if (!status.lastRun?.status) showBanner('Loading satellite data...');   // poll every 3 s until set

// 2. Filters
const groups = await api.groups();          // [{id:'stations', label:'Space Stations', color:'#FFD54F', count:11}, ...]

// 3. Catalogue for the selected group (TLEs)
const { items } = await api.catalog('stations');
const sats = items.map(it => ({ ...it, satrec: satellite.twoline2satrec(it.tle[0], it.tle[1]) }));

// 4. Every animation frame: client-side positions (same coordinates as the backend)
function frame(simDate) {
  sats.forEach((s, i) => {
    const p = positionAtClient(s.satrec, simDate);   // from satvision-api.js
    if (p) positions.setXYZ(i, p.x, p.y, p.z);
  });
  positions.needsUpdate = true;
}
```

**Why client-side?** Starlink alone is about 10,500 satellites. Fetching `/api/positions?group=starlink` is about 1.5 MB and
about 0.6 s, which is fine once but not every frame. TLEs barely change (the server refreshes them every 6 h), so download them once
and let satellite.js animate. `positionAtClient` uses the exact same frame and scene mapping as the server, so
client points and server tracks, rings and zones line up.

**No satellite.js?** Subscribe to the SSE stream instead (`api.streamPositions({group}, onSnapshot)`) and
interpolate between the 5-second updates.

### Matching the original `data.js` contract

The team contract was `loadSatellites(group) → [{id, name, group, tle}]` and
`positionAt(sat, date) → {x, y, z, altKm, speedKmS}`. Implementation against this backend:

```js
// data.js
import { createSatVisionClient, positionAtClient } from './satvision-api.js';
const api = createSatVisionClient('http://localhost:8081/satvision');

export async function loadSatellites(group) {
  const { items } = await api.catalog(group);
  return items.map(it => ({ id: it.id, name: it.name, group, tle: it.tle,
                            satrec: satellite.twoline2satrec(it.tle[0], it.tle[1]) }));
}
export function positionAt(sat, date) {
  return positionAtClient(sat.satrec, date);   // {x, y, z, lat, lon, altKm, speedKmS} or null
}
```

---

## 5. Click a satellite: path with time (main UX flow)

```js
async function onSatelliteClick(id) {
  const [detail, track] = await Promise.all([api.satellite(id), api.track(id)]);
  api.follow(id);                       // server records the real trail every 5 s (30 min default)
  showInfoPanel(detail);                // name, altitude, speed, orbit class, TLE age
  drawTrack(track);
}
```

`track` defaults to **half an orbit back and one full orbit ahead**, with about 240 points (ISS: about 47 min back, 93 min ahead,
35 s step). Each point has a **time**, a **human-readable label** and a **phase**:

```json
{ "t": "2026-12-19T17:47:25Z", "offsetSec": -300, "label": "-5 min", "phase": "PAST",
  "lat": -11.78, "lon": -64.02, "altKm": 416.8, "speedKmS": 7.66, "x": 0.4568, "y": -0.2176, "z": 0.9375, "zone": "LEO" }
```

How to make it user-friendly:

| Use | Field |
|---|---|
| Solid line for the past, dashed for the future | `phase` (`PAST` / `NOW` / `FUTURE`), or split at `nowIndex` |
| Timeline scrubber under the globe | `points[i].label` as tick labels, `t` as the value. Dragging moves a marker to `points[i]` |
| Tooltip on hover over the path | `label`, `altKm`, `speedKmS`, `t` in local time (`new Date(t).toLocaleTimeString()`) |
| 2D mini-map ground track without wrap-around lines | draw each `[start, end]` in `mapSegments` as its own polyline |
| "Entering MEO at +2 h 10 min" badges (elliptical orbits) | `zoneTransitions` |
| "Where it actually went" (recorded) vs "where it will go" (predicted) | `recordedTrail` vs `points` |
| Accuracy badge | `accuracyHint`, `tleAgeDays` |

Custom windows: `api.track(id, { minutesBack: 10, minutesAhead: 60, stepSeconds: 15 })`. Around any moment:
`api.track(id, { at: '2026-12-20T05:56:54Z' })`.

**Following:** `POST /api/tracking/{id}?minutes=30` starts server-side recording. It is safe to call repeatedly, and each call
extends the window. `DELETE /api/tracking/{id}` stops it when the panel closes (add `?clearTrail=true` to also wipe the trail).
`GET /api/tracking/{id}/trail` returns just the recorded points.

**Orbit ring** (the closed ellipse, nice in 3D): `api.orbit(id, { points: 180 })` returns `scene: [[x, y, z], ...]`.
The ring is correct for `at`. Because the scene is Earth-fixed, the ring drifts west by the Earth's rotation. Either refetch it
every few minutes, or rotate the ring line each frame:
`ring.rotation.y = -orbit.earthRotationRadPerSec * (simTime - Date.parse(orbit.at)) / 1000`.

---

## 6. Time controls (pause / speed / rewind)

The frontend owns a **simulation clock**: `simTime += realDelta * speed` (speed can be negative to rewind, 0 to pause).

- **Animation:** `positionAtClient(satrec, new Date(simTime))` for every satellite each frame (§4).
- **Clicked satellite:** call `api.track(id, { at: new Date(simTime).toISOString() })` when the user stops scrubbing,
  so the path and labels are centred on the simulated time ("now" = the simulated time).
- **Server positions at a time** (small sets, or without satellite.js): `api.positions({ ids: [25544, 48274], at })`.
- Show `tleAgeDays` and dim the view when the user scrubs more than about 7 days from the TLE epoch (accuracy drops).

---

## 7. 3D zones

`GET /api/zones` returns every zone shell, ready to draw:

```json
{ "id": "LEO", "label": "Low Earth Orbit", "innerKm": 160, "outerKm": 2000,
  "innerRadius": 1.02511, "outerRadius": 1.31392, "orbital": true, "color": "#4FC3F7",
  "description": "ISS, Starlink, ...", "liveCount": 10748 }
```

| Zone | Altitude | Scene radius | Kind |
|---|---|---|---|
| `LEO` | 160 – 2,000 km | 1.025 – 1.314 | orbital |
| `MEO` | 2,000 – 35,586 km | 1.314 – 6.586 | orbital |
| `GEO` | 35,586 – 35,986 km | 6.586 – 6.648 | orbital (geostationary belt) |
| `HEO` | above 35,986 km | above 6.648 | orbital |
| `INNER_VAN_ALLEN` | 1,000 – 6,000 km | 1.157 – 1.942 | overlay (radiation) |
| `OUTER_VAN_ALLEN` | 13,000 – 60,000 km | 3.040 – 10.418 | overlay (radiation) |

- **Draw:** a translucent `SphereGeometry(outerRadius)` per zone (`opacity` about 0.05, `side: BackSide`,
  `depthWrite: false`). The GEO belt looks best as a thin torus or ring at radius about 6.62 in the equatorial plane (XZ).
- **Legend:** `label`, `color`, `liveCount`.
- **Every position carries `zone`**, so colour points by zone or filter "show only GEO" with no extra call.
- **Orbital zones are exclusive** (each satellite is in exactly one). The Van Allen overlays overlap them.
- **List a zone:** `GET /api/zones/GEO/satellites?group=weather`.
- **Click a spot on the globe:** convert the hit point to lat/lon, then
  `GET /api/zones/region?lat=..&lon=..&radiusKm=1000&minAltKm=0&maxAltKm=2000` returns the satellites in that 3D
  cylinder, nearest first, with `groundDistanceKm`.

Scene point to lat/lon (inverse of `toScene`): `lat = asin(y/r)`, `lon = atan2(-z, x)` (in radians, then convert to degrees).

---

## 8. Satellites above me (user GPS)

```js
navigator.geolocation.getCurrentPosition(async ({ coords }) => {
  const sky = await api.overhead({
    lat: coords.latitude, lon: coords.longitude, heightM: coords.altitude ?? 0,
    minElevation: 10,            // degrees above the horizon; 10 skips trees and buildings
    group: 'stations',           // optional; omit for all groups
  });
  placeUserPin(sky.observer);    // observer.x/y/z = pin position in scene units
  sky.satellites.forEach(s => highlight(s.id, `${s.name}: ${s.compass}, ${s.elevationDeg}° up, ${s.rangeKm} km`));
}, err => showManualLocationInput());
```

Each satellite in the response carries `azimuthDeg` (0 = N, 90 = E), `elevationDeg` (90 = overhead), `compass`
("NE"), `rangeKm` and the full `position`. They are sorted highest first.

**Next passes**: `api.passes(25544, { lat, lon, hours: 24 })`

```json
{ "rise": "2026-12-20T05:53:36Z", "riseCompass": "NW", "peak": "2026-12-20T05:56:54Z",
  "peakElevationDeg": 74.9, "peakCompass": "SW", "set": "2026-12-20T06:00:12Z", "setCompass": "SE",
  "durationSec": 396, "quality": "excellent", "inProgress": false }
```

UI copy example: *"ISS rises in the NW at 11:23, climbs to 75° in the SW, sets in the SE at 11:30 (6 min 36 s). Excellent pass."*
Convert times with `toLocaleTimeString()`.

Show a **sky dome** with `azimuthDeg` and `elevationDeg`: `r = 1 - elevation/90`, `angle = azimuth`. North is up.

**Privacy:** the location is sent only as query parameters for that request. The backend does not store or log it.
Ask permission only when the user opens the "above me" feature, and offer a manual city or lat/lon input as a fallback.

---

## 9. Performance and good manners

| Do | Don't |
|---|---|
| Fetch `/api/satellites?group=` once per group and cache it for the session | refetch the catalogue every frame or poll it |
| One SSE stream filtered with `group` or `ids` | open one stream per satellite |
| Debounce the search box (250 ms) and use `size=10` for suggestions | search on every keystroke without a debounce |
| `track` and `orbit` when a satellite is clicked | fetch the track for every satellite |
| `DELETE /api/tracking/{id}` when the panel closes | leave follows open (they expire after 30 min anyway) |

Typical latencies on a laptop: detail and position about 10 ms; track about 25 ms; search about 60 ms; zones and overhead about 150 ms;
full Starlink snapshot about 600 ms.

## 10. Data freshness

- Server positions update every **5 s** (`computedAt` on snapshots).
- After a server restart the catalogue reloads in about 20 s (the server's default store is in-memory). Poll `/api/etl/status` and show a "Loading satellite data..." banner until `lastRun.status` is set (§4).
- TLEs refresh every **6 h** from CelesTrak. `GET /api/groups` gives `updatedAt` and `source` (`celestrak` = live,
  `fallback` = bundled sample, `kept` = last good data because the refresh failed). Show a small "offline data"
  badge when `source !== 'celestrak'`.
- Attribution to show in the UI: *"Orbital data: CelesTrak (celestrak.org)"*.
