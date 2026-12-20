# SatVision API reference

Base URL: `http://localhost:8081/satvision`. All examples below are real responses (trimmed with `…`).
Times are ISO-8601 UTC. Types are in [`satvision-types.ts`](satvision-types.ts).

- [Error format](#error-format)
- Catalogue: [groups](#get-apigroups) · [catalogue](#get-apisatellites) · [search](#get-apisatellitessearch) · [detail](#get-apisatellitesid)
- Movement: [position](#get-apisatellitesidposition) · [positions](#get-apipositions) · [stream (SSE)](#get-apipositionsstream)
- Click and track: [track](#get-apisatellitesidtrack) · [orbit](#get-apisatellitesidorbit) · [follow](#post-apitrackingid) · [unfollow](#delete-apitrackingid) · [trail](#get-apitrackingidtrail)
- Zones: [zones](#get-apizones) · [in zone](#get-apizoneszonesatellites) · [region](#get-apizonesregion)
- Sky: [overhead](#get-apiskyoverhead) · [passes](#get-apiskypassesid)
- Ops: [ETL status](#get-apietlstatus) · [run ETL](#post-apietlrun) · [health](#get-actuatorhealth)

---

## Common objects

### `SatellitePosition`

```json
{ "id": 25544, "t": "2026-12-19T17:52:25.485918Z",
  "lat": -26.45319, "lon": -51.68843, "altKm": 422.822, "speedKmS": 7.6586,
  "x": 0.591865, "y": -0.475031, "z": 0.749120, "zone": "LEO" }
```

| Field | Meaning |
|---|---|
| `lat`, `lon` | degrees; lon in [-180, 180) |
| `altKm` | altitude above the WGS84 ellipsoid |
| `speedKmS` | inertial orbital speed |
| `x, y, z` | scene coordinates (Earth radius = 1, Y-up, Earth-fixed): see README §2 |
| `zone` | `LEO`, `MEO`, `GEO` or `HEO` |

### `SatelliteSummary`

```json
{ "id": 25544, "name": "ISS (ZARYA)", "intlDesignator": "98067A", "groups": ["visual","stations"],
  "orbitClass": "LEO", "inclinationDeg": 51.6317, "periodMinutes": 92.908,
  "apogeeKm": 421.7, "perigeeKm": 412.2, "tleEpoch": "2026-12-19T09:12:58.042Z" }
```

`orbitClass` is the satellite's orbit type (fixed). `zone` (on positions) is where it is at that instant. For circular orbits
they match. For elliptical (HEO) orbits, `zone` changes along the orbit.

### Error format

```json
{ "status": 404, "error": "Not Found", "message": "Satellite 999999999 not found",
  "path": "/satvision/api/satellites/999999999", "timestamp": "2026-12-19T17:52:25Z" }
```

| Status | When |
|---|---|
| 400 | invalid or missing parameter (`"overhead.lat: must be less than or equal to 90"`) |
| 404 | unknown satellite id or unknown group |
| 409 | `POST /api/etl/run` while an ETL is already running |
| 503 | data store unavailable (only possible when the server runs with Redis) |

---

## Catalogue

### `GET /api/groups`

Filter chips. Groups are fixed in config: `stations`, `visual`, `starlink`, `gps-ops`, `weather`.

```json
[
  { "id": "stations", "label": "Space Stations", "color": "#FFD54F", "count": 11,
    "updatedAt": "2026-12-19T17:52:03.943Z", "source": "celestrak" },
  { "id": "visual",   "label": "Brightest",      "color": "#FFFFFF", "count": 154,   … },
  { "id": "starlink", "label": "Starlink",       "color": "#4FC3F7", "count": 10536, … },
  { "id": "gps-ops",  "label": "GPS",            "color": "#81C784", "count": 32,    … },
  { "id": "weather",  "label": "Weather",        "color": "#FFB74D", "count": 74,    … }
]
```

`source`: `celestrak` (live), `fallback` (bundled sample, offline), `kept` (refresh failed, previous data kept), `null` (not loaded yet).

### `GET /api/satellites`

The catalogue with TLEs, for client-side propagation.

| Param | Type | Default | |
|---|---|---|---|
| `group` | string | all groups | e.g. `starlink` (404 if unknown) |

```json
{ "group": "stations", "count": 11, "generatedAt": "2026-12-19T17:52:25.461Z",
  "items": [
    { "id": 25544, "name": "ISS (ZARYA)", "groups": ["visual","stations"], "orbitClass": "LEO",
      "tle": ["1 25544U 98067A   26353.38400512  .00003768  00000+0  74167-4 0  9994",
              "2 25544  51.6317 103.4869 0006919 144.9440 215.2005 15.49923112600465"] }, … ] }
```

Items are sorted by name. Starlink is about 10,500 items (about 1.7 MB), so cache it.

### `GET /api/satellites/search`

| Param | Type | Default | |
|---|---|---|---|
| `q` | string | – | name (case-insensitive) or NORAD id. Empty = list all (with filters) |
| `group` | string | – | only this group |
| `orbitClass` | `LEO`\|`MEO`\|`GEO`\|`HEO` | – | |
| `page` | int ≥ 0 | 0 | |
| `size` | 1–200 | 20 | |

Ranking: exact NORAD id → name prefix matches (A–Z) → substring matches.

`GET /api/satellites/search?q=iss&size=3`

```json
{ "items": [ { "id": 49044, "name": "ISS (NAUKA)", … }, { "id": 25544, "name": "ISS (ZARYA)", … } ],
  "total": 2, "page": 0, "size": 3 }
```

### `GET /api/satellites/{id}`

Info panel. Optional `at` (ISO time) gives the position at that time instead of now.

```json
{ "satellite": {
    "noradId": 25544, "name": "ISS (ZARYA)", "intlDesignator": "98067A", "groups": ["visual","stations"],
    "tleLine1": "1 25544U 98067A   26353.38400512 …", "tleLine2": "2 25544  51.6317 …",
    "tleEpoch": "2026-12-19T09:12:58.042Z",
    "inclinationDeg": 51.6317, "eccentricity": 0.0006919, "raanDeg": 103.4869, "argPerigeeDeg": 144.944,
    "meanAnomalyDeg": 215.2005, "meanMotionRevPerDay": 15.49923112, "periodMinutes": 92.908,
    "semiMajorAxisKm": 6795.09, "apogeeKm": 421.7, "perigeeKm": 412.2, "orbitClass": "LEO",
    "updatedAt": "2026-12-19T17:51:43.632Z" },
  "position": { "id": 25544, "t": "…", "lat": -26.45273, "lon": -51.68889, "altKm": 422.822,
                "speedKmS": 7.6586, "x": 0.591861, "y": -0.475023, "z": 0.749127, "zone": "LEO" },
  "tleAgeDays": 0.36 }
```

---

## Movement

### `GET /api/satellites/{id}/position`

| Param | Default |
|---|---|
| `at` | now |

Returns a single [`SatellitePosition`](#satelliteposition).

### `GET /api/positions`

| Param | Type | |
|---|---|---|
| `group` | string | one group, **or** |
| `ids` | comma list | `ids=25544,48274` (takes priority over `group`) |
| `at` | ISO time | omit = latest server tick (fast); set = computed for that time |

With neither `group` nor `ids`, it returns all satellites.

```json
{ "computedAt": "2026-12-19T17:52:22Z", "count": 2,
  "positions": [ { "id": 48274, "t": "2026-12-19T17:52:22Z", "lat": -9.6922, "lon": 108.94692, "altKm": 392.596, … },
                 { "id": 25544, … } ] }
```

### `GET /api/positions/stream`

Server-Sent Events. One event named `positions` per tick (every 5 s). Same params as above, without `at`.

```
event:positions
id:2026-12-19T17:52:54Z
data:{"computedAt":"2026-12-19T17:52:54Z","count":1,"positions":[{"id":25544,"lat":-27.77919,…,"zone":"LEO"}]}
```

```js
const es = new EventSource(`${BASE}/api/positions/stream?ids=25544`);
es.addEventListener('positions', e => update(JSON.parse(e.data).positions));
```

`EventSource` reconnects on its own. Close it with `es.close()`.

---

## Click and track

### `GET /api/satellites/{id}/track`

Time-stamped path around a reference time.

| Param | Type | Default | Limits |
|---|---|---|---|
| `at` | ISO time | now | reference ("now") time |
| `minutesBack` | int | half an orbit (ISS ≈ 47) | 0–1440 |
| `minutesAhead` | int | one orbit (ISS ≈ 93) | 0–1440 |
| `stepSeconds` | int | auto (about 240 points) | 1–3600; the server raises it so there are at most 2000 points |

```json
{ "satellite": { "id": 25544, "name": "ISS (ZARYA)", … },
  "referenceTime": "2026-12-19T17:52:25Z", "stepSeconds": 300, "nowIndex": 2,
  "points": [
    { "t": "2026-12-19T17:42:25Z", "offsetSec": -600, "label": "-10 min", "phase": "PAST",
      "lat": 3.46384, "lon": -74.93814, "altKm": 413.199, "speedKmS": 7.66, "x": 0.27621, "y": 0.064337, "z": 1.026396, "zone": "LEO" },
    { "t": "2026-12-19T17:47:25Z", "offsetSec": -300, "label": "-5 min", "phase": "PAST", … },
    { "t": "2026-12-19T17:52:25Z", "offsetSec": 0, "label": "now", "phase": "NOW", … },
    { "t": "2026-12-19T17:57:25Z", "offsetSec": 300, "label": "+5 min", "phase": "FUTURE", … }, … ],
  "mapSegments": [[0, 6]],
  "zoneTransitions": [],
  "recordedTrail": [ /* SatellitePosition[] recorded while followed */ ],
  "followingUntil": "2026-12-19T17:57:26.090Z",
  "tleAgeDays": 0.36,
  "accuracyHint": "high: TLE is 0.36 days from this time" }
```

| Field | Use |
|---|---|
| `points[].label` | `"now"`, `"-30 min"`, `"+1 h 15 min"`, `"+45 s"`: timeline ticks and tooltips |
| `points[].phase` | `PAST` / `NOW` / `FUTURE`: style the line |
| `nowIndex` | index of the `NOW` point |
| `mapSegments` | `[start, end]` inclusive index ranges that don't cross ±180° longitude (2D map polylines) |
| `zoneTransitions` | `[{t, label, from, to, pointIndex}]`: the satellite changes altitude zone |
| `recordedTrail` | actual positions recorded by the server while followed (empty if never followed) |
| `followingUntil` | `null` = not followed |
| `accuracyHint` | starts with `high` (< 3 days), `moderate` (< 14 days) or `low` |

### `GET /api/satellites/{id}/orbit`

One full revolution as a closed loop.

| Param | Default | Limits |
|---|---|---|
| `at` | now | |
| `points` | 180 | 16–720 (returns `points + 1`; the last point closes the loop) |

```json
{ "id": 25544, "at": "2026-12-19T17:52:25.542Z", "periodMinutes": 92.908, "pointCount": 181,
  "scene": [[0.592876, -0.472883, 0.75033], [0.688856, -0.70102, 0.415991], …],
  "eciKm": [[…, …, …], …],
  "gmstRad": 6.22121232, "earthRotationRadPerSec": 7.292115e-5 }
```

`scene` is valid at `at`. To keep it aligned as time passes:
`line.rotation.y = -earthRotationRadPerSec * secondsSince(at)`. `eciKm` is the inertial ring in km, for apps that render in ECI.

### `POST /api/tracking/{id}`

Start (or extend) server-side trail recording. While a satellite is followed, every 5 s tick appends its position to the trail (max 720 points = 1 h).

| Param | Default | Limits |
|---|---|---|
| `minutes` | 30 | 1–1440 |

```json
{ "id": 25544, "following": true, "followingUntil": "2026-12-19T17:57:26.090Z", "trailPoints": 0 }
```

### `DELETE /api/tracking/{id}`

| Param | Default |
|---|---|
| `clearTrail` | `false` |

```json
{ "id": 25544, "following": false, "followingUntil": null, "trailPoints": 5 }
```

### `GET /api/tracking/{id}/trail`

`SatellitePosition[]`, oldest first.

---

## Zones

### `GET /api/zones`

```json
{ "computedAt": "2026-12-19T17:52:22Z",
  "zones": [
    { "id": "LEO", "label": "Low Earth Orbit", "innerKm": 160, "outerKm": 2000, "innerRadius": 1.02511, "outerRadius": 1.31392,
      "orbital": true, "color": "#4FC3F7", "description": "ISS, Starlink, …", "liveCount": 10748 },
    { "id": "MEO", "innerKm": 2000, "outerKm": 35586, "innerRadius": 1.31392, "outerRadius": 6.58562, "liveCount": 35, … },
    { "id": "GEO", "innerKm": 35586, "outerKm": 35986, "innerRadius": 6.58562, "outerRadius": 6.64841, "liveCount": 21, … },
    { "id": "HEO", "innerKm": 35986, "outerKm": 400000, "innerRadius": 6.64841, "outerRadius": 63.78449, "liveCount": 0, … },
    { "id": "INNER_VAN_ALLEN", "innerKm": 1000, "outerKm": 6000, "orbital": false, "liveCount": 8, … },
    { "id": "OUTER_VAN_ALLEN", "innerKm": 13000, "outerKm": 60000, "orbital": false, "liveCount": 55, … } ] }
```

`liveCount` comes from the latest tick (0 before the first tick).

### `GET /api/zones/{zone}/satellites`

| Param | Default | |
|---|---|---|
| `zone` (path) | – | `LEO`, `MEO`, `GEO`, `HEO`, `INNER_VAN_ALLEN` or `OUTER_VAN_ALLEN` |
| `group` | all | |
| `at` | latest tick | |
| `limit` | 5000 | 1–20000 |

Returns `{computedAt, count, positions: SatellitePosition[]}`.

### `GET /api/zones/region`

3D cylinder: ground distance ≤ `radiusKm` from (`lat`, `lon`) **and** `minAltKm ≤ alt ≤ maxAltKm`. Nearest first.

| Param | Default | Limits |
|---|---|---|
| `lat`, `lon` | required | ±90 / ±180 |
| `radiusKm` | 1000 | 1–20000 |
| `minAltKm`, `maxAltKm` | 0, 100000 | |
| `group` | all | |
| `limit` | 200 | 1–5000 |

```json
{ "computedAt": "2026-12-19T17:52:22Z", "lat": 28.61, "lon": 77.21, "radiusKm": 1500, "minAltKm": 0, "maxAltKm": 2000,
  "count": 3,
  "hits": [ { "name": "STARLINK-37562", "groundDistanceKm": 153.6,
              "position": { "id": 69208, "lat": 28.21242, "lon": 78.71319, "altKm": 463.638, … } }, … ] }
```

---

## Sky (user location)

The frontend sends the user's GPS location as query params. **It is not stored or logged.**

### `GET /api/sky/overhead`

Satellites above the observer's horizon, highest first.

| Param | Default | Limits |
|---|---|---|
| `lat`, `lon` | required | ±90 / ±180 |
| `heightM` | 0 | -500 to 9000 (use `coords.altitude` if available) |
| `minElevation` | 10 | -5 to 90 degrees |
| `group` | all | |
| `at` | latest tick | time travel |
| `limit` | 200 | 1–5000 |

```json
{ "computedAt": "2026-12-19T17:52:22Z",
  "observer": { "lat": 28.61, "lon": 77.21, "heightM": 216, "x": 0.194354, "y": 0.478861, "z": -0.856146 },
  "minElevationDeg": 10, "count": 3,
  "satellites": [
    { "id": 28480, "name": "CZ-2C R/B", "orbitClass": "LEO", "azimuthDeg": 46.44, "elevationDeg": 71.39,
      "compass": "NE", "rangeKm": 891.4, "position": { … } },
    { "id": 69208, "name": "STARLINK-37562", "azimuthDeg": 106.3, "elevationDeg": 70.34, "compass": "ESE", "rangeKm": 490.0, … },
    { "id": 32384, "name": "GPS BIIRM-5 (PRN 29)", "orbitClass": "MEO", "elevationDeg": 69.98, "compass": "SSE", "rangeKm": 20381.1, … } ] }
```

`observer.x/y/z` is where to put the "you are here" pin in the scene.

### `GET /api/sky/passes/{id}`

Upcoming passes of one satellite over the observer. Rise and set times are accurate to about 1 s.

| Param | Default | Limits |
|---|---|---|
| `lat`, `lon` | required | |
| `heightM` | 0 | |
| `minElevation` | 10 | 0–90 |
| `from` | now | |
| `hours` | 24 | 1–72 |

```json
{ "satellite": { "id": 25544, "name": "ISS (ZARYA)", … },
  "observer": { "lat": 28.61, "lon": 77.21, … },
  "from": "2026-12-19T17:52:25Z", "to": "2026-12-20T17:52:25Z", "minElevationDeg": 10, "count": 3,
  "passes": [
    { "rise": "2026-12-19T20:09:23Z", "riseAzimuthDeg": 134.0, "riseCompass": "SE",
      "peak": "2026-12-19T20:09:56Z", "peakElevationDeg": 10.3, "peakAzimuthDeg": 124.5, "peakCompass": "SE",
      "set":  "2026-12-19T20:10:29Z", "setAzimuthDeg": 114.9, "setCompass": "ESE",
      "durationSec": 66, "quality": "low", "inProgress": false },
    { "rise": "2026-12-19T21:43:07Z", "riseCompass": "WSW", "peakElevationDeg": 43.4, "setCompass": "NNE",
      "durationSec": 386, "quality": "good", … },
    { "rise": "2026-12-20T05:53:36Z", "riseCompass": "NW", "peakElevationDeg": 74.9, "setCompass": "SE",
      "durationSec": 396, "quality": "excellent", … } ] }
```

`quality`: `excellent` (peak ≥ 60°), `good` (≥ 30°), `low`. `inProgress: true` = the satellite was already up at `from`.
Passes are geometric (above the horizon), not "visible to the naked eye" (no sunlight or darkness check).

---

## Ops

### `GET /api/etl/status`

```json
{ "running": false, "streamSubscribers": 0, "store": "memory",
  "lastRun": { "runId": "48172306", "startedAt": "2026-12-19T17:51:43.632Z", "finishedAt": "2026-12-19T17:52:04.189Z",
               "status": "OK", "totalSatellites": 10804,
               "groups": [ { "group": "stations", "source": "celestrak", "fetched": 11, "loaded": 11, "rejected": 0, "message": "ok" }, … ] } }
```

`store` is `memory` or `redis` (informational). `lastRun` is `{}` until the first ETL finishes. `status` is `OK`, `DEGRADED` (some groups use fallback or kept data) or `PARTIAL` (a group failed).

### `POST /api/etl/run`

Runs the ETL now and returns the report (about 20 s). Returns 409 if an ETL is already running. Ops only; don't call it from the UI.

### `GET /actuator/health`

`{"status":"UP","components":{"store":{"status":"UP","details":{"type":"memory","configured":"memory"}},…}}`
