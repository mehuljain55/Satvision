# Orbit — Frontend Integration Guide

How the frontend is built and exactly how to plug the **data layer** (real TLEs)
and the **sidebar UI** into it. If you keep the contract below, the 3D code needs
**zero changes**.

---

## 1. Architecture

```
┌─────────────┐     list of sats      ┌──────────────┐
│  data.js    │ ────────────────────► │  scene.js    │
│ (your half) │   positionAt(sat,t)   │ (3D / visuals)│
└─────────────┘ ◄──────────────────── └──────────────┘
      ▲                                       ▲
      │ fetch TLEs                            │ initScene / hooks
      │ (direct or via backend)      ┌──────────────┐
┌─────────────┐                      │  index.html  │  ← bootstrap + UI
│  backend/   │ ──── /api/tles ────► │ (wires both) │
└─────────────┘                      └──────────────┘
```

- **`scene.js`** owns everything you *see*: Earth (day/night), sun, satellite
  models, orbit trails, picking, analytics. **Do not edit it to add data** — it
  only talks to `data.js` through the contract.
- **`data.js`** is the data layer. Right now it returns **mock** orbits. Your job
  is to replace its internals with real TLEs — keeping the two function
  signatures identical.
- **`index.html`** is the bootstrap: it calls `initScene`, loads the data, and
  wires the buttons/panels. The sidebar goes here (or in a file it imports).

---

## 2. Repo layout

```
frontend/
  index.html     bootstrap + UI (add the sidebar here)
  scene.js       3D visuals — DO NOT change for data work
  data.js        data layer — YOUR file
backend/
  ...            optional TLE proxy/cache (see §5)
```

---

## 3. The contract (the only thing that matters)

`data.js` must export exactly these two functions:

```js
// Return the list of satellites. `group` is optional ("ISS" | "Starlink" | "GPS").
loadSatellites(group?) -> Promise<Array<{
  id:    string | number,   // unique id
  name:  string,            // display name
  group: string,            // used for colour + analytics grouping
  ...anything               // opaque payload YOU use inside positionAt (e.g. satrec)
}>>

// Return where a satellite is at a given time.
positionAt(sat, date: Date) -> {
  x: number, y: number, z: number,   // position in EARTH RADII (see §4)
  altKm:    number,                  // altitude above surface, km
  speedKmS: number,                  // speed, km/s
}
```

That's it. `scene.js` calls `positionAt` for every satellite every frame, so keep
it cheap (no `fetch`, no parsing — do that once in `loadSatellites`).

---

## 4. Coordinate system & units

- **Unit: Earth radius = 1.0.** A value in km becomes `km / 6371`.
- **Axes: Three.js convention — `y` is up (the spin axis).**
- `scene.js` already rotates the Earth mesh at the **true sidereal rate** (GMST)
  around `y`, and keeps satellites in a **fixed (inertial) frame** above it —
  which is the correct physics: satellites orbit an inertial frame; Earth turns
  underneath. So **`positionAt` should return inertial (ECI) coordinates**, not
  Earth-fixed ones.
- Mapping from satellite.js **ECI (km)** to our scene axes:

  ```js
  const x =  eci.x / 6371;
  const y =  eci.z / 6371;   // ECI z (spin axis) -> scene y (up)
  const z = -eci.y / 6371;   // keep it right-handed
  ```

---

## 5. Implementing the real `data.js`

Use [satellite.js](https://github.com/shashwatak/satellite-js) to turn TLEs into
positions. ESM build loads straight from a CDN:

```js
import * as satellite from 'https://cdn.jsdelivr.net/npm/satellite.js@5.0.0/+esm';

const EARTH_RADIUS_KM = 6371;

// CelesTrak TLE feeds (GROUP= keyword, TLE format)
const SOURCES = {
  ISS:      'https://celestrak.org/NORAD/elements/gp.php?GROUP=stations&FORMAT=tle',
  Starlink: 'https://celestrak.org/NORAD/elements/gp.php?GROUP=starlink&FORMAT=tle',
  GPS:      'https://celestrak.org/NORAD/elements/gp.php?GROUP=gps-ops&FORMAT=tle',
};

export async function loadSatellites(group) {
  const groups = group ? [group] : Object.keys(SOURCES);
  const out = [];
  for (const g of groups) {
    const text  = await (await fetch(SOURCES[g])).text();
    const lines = text.trim().split('\n');
    // TLE = 3 lines each: name, line1, line2
    for (let i = 0; i + 2 < lines.length; i += 3) {
      const name   = lines[i].trim();
      const satrec = satellite.twoline2satrec(lines[i + 1], lines[i + 2]);
      out.push({ id: satrec.satnum, name, group: g, satrec });  // satrec is the opaque payload
    }
  }
  return out;
}

export function positionAt(sat, date) {
  const pv = satellite.propagate(sat.satrec, date);
  const eci = pv.position;
  if (!eci) return { x: 0, y: 0, z: 0, altKm: 0, speedKmS: 0 };   // decayed / error

  const x =  eci.x / EARTH_RADIUS_KM;
  const y =  eci.z / EARTH_RADIUS_KM;
  const z = -eci.y / EARTH_RADIUS_KM;

  const gmst   = satellite.gstime(date);
  const geo    = satellite.eciToGeodetic(eci, gmst);
  const altKm  = geo.height;
  const v      = pv.velocity;
  const speedKmS = v ? Math.hypot(v.x, v.y, v.z) : 0;

  return { x, y, z, altKm, speedKmS };
}
```

**Tip — cap the counts.** Starlink alone is thousands of sats. For a smooth demo,
slice each group (e.g. first 300) in `loadSatellites`.

### CORS / the backend folder

CelesTrak usually allows cross-origin GETs, so the direct `fetch` above often just
works. If it's blocked (or you want caching / rate-limit protection), that's what
**`backend/`** is for — expose an endpoint that proxies and caches CelesTrak:

```
GET /api/tles?group=starlink   ->  returns the raw TLE text
```

Then point `SOURCES` at your backend instead:

```js
const SOURCES = {
  ISS:      '/api/tles?group=stations',
  Starlink: '/api/tles?group=starlink',
  GPS:      '/api/tles?group=gps-ops',
};
```

---

## 6. Frontend hooks (for the sidebar)

`scene.js` already exports everything the UI needs. Import and call these from
`index.html`:

| Function | What it does |
|---|---|
| `initScene(canvas)` | Set up renderer/earth/sun/loop. Call once. |
| `setSatellites(list)` | Hand it the array from `loadSatellites`. Rebuilds the fleet. |
| `setTime(date)` | Set the sim clock (the loop advances it by `TIME_SCALE`). |
| `onSelect(cb)` | `cb(sat)` fires on click. `sat` = `{id,name,group,altKm,speedKmS}`. |
| `onHover(cb)` | `cb(sat \| null, clientX, clientY)` fires as the mouse moves. |
| `nearestTo(lat, lon)` | Selects + returns the closest satellite (`+ distanceKm`). |
| `showAllTrails(on)` | Toggle every orbit line. |
| `getStats()` | `{ total, byGroup: { [group]: {count, altMin, altMax, speedSum} } }`. |

**Group filters** are the one thing not yet wired. Two easy ways:

1. Call `loadSatellites('Starlink')` and `setSatellites(...)` to show one group, or
2. (cleaner) add a `setVisibleGroups(['ISS','GPS'])` to `scene.js` later — ping me
   and I'll add it against the same contract.

**Time controls** (pause / speed / rewind): drive them through `setTime`. For a
pause, stop advancing the clock; for speed, change how far you jump each call. (If
you'd rather control the internal `TIME_SCALE`, I can expose a `setTimeScale(n)` —
one line.)

---

## 7. Suggested sidebar (in `index.html`)

```
┌────────────────────┐
│  ☑ ISS   ☑ Starlink │   group filters
│  ☑ GPS              │
├────────────────────┤
│  🔍 search by name  │   filter the list / fly-to
├────────────────────┤
│  ⏸ ▶ ⏩  time         │   pause / play / speed  -> setTime
├────────────────────┤
│  selected sat info  │   subscribe via onSelect
└────────────────────┘
```

The info panel can just register `onSelect`/`onHover` — the 3D side already fires
them, so the sidebar is pure DOM work.

---

## 8. Running locally

ES modules need HTTP, not `file://`:

```bash
cd frontend
python -m http.server 8000
# open http://localhost:8000
```

Check the console for `[scene] received N satellites` — that confirms
`data.js → index.html → scene.js` is wired.

---

## 9. Gotchas

- **Keep `positionAt` cheap.** It runs for every satellite every frame. Parse TLEs
  once in `loadSatellites`; only propagate in `positionAt`.
- **Real-time vs fast-forward.** `scene.js` runs the clock at `TIME_SCALE` (120×).
  Set it to `1` for true real-time once real data is in; higher to fast-forward.
  Positions stay physically correct either way.
- **"Near me" alignment.** It converts lat/lon on the globe and finds the closest
  satellite. With real ECI data it's accurate *if* the Earth's texture lines up
  with the inertial frame; if passes look rotated, there's a single constant
  offset to tune in `earthRotationY` (in `scene.js`) — tell me and I'll align it.
- **Don't fetch in a loop.** One fetch per group in `loadSatellites`, cache the
  `satrec` objects on each sat.
