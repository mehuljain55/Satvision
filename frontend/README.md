# SatVision frontend

A static Three.js app that draws real satellites around a 3D Earth. It is plain JavaScript in ES modules with
no framework and no build step: edit a file, refresh the browser.

Back to the [project README](../README.md). Backend API docs: [../backned_doc/](../backned_doc/README.md).

---

## Run it

Browsers block ES modules on `file://`, so serve the folder over HTTP.

**With the backend (recommended).** Build and run the backend JAR. It serves this folder too:

```bash
cd backend && ./mvnw clean package && java -jar target/locationservice-0.0.1-SNAPSHOT.jar
# open http://localhost:8081/satvision/
```

**Frontend only, for quick edits:**

```bash
cd frontend
python -m http.server 8000          # or: npx serve .
# open http://localhost:8000
```

It calls the backend at `http://localhost:8081/satvision`. If the backend isn't running, the page still works
with demo orbits and the status card shows **MOCK DATA**.

**Point at another backend:** add `?api=` to the URL, for example
`http://localhost:8000/?api=https://myserver.example.com/satvision`.

---

## Tech stack

| Area | Technology |
|---|---|
| Language | JavaScript (ES modules), HTML, CSS. No framework, no bundler |
| 3D | [Three.js](https://threejs.org) 0.161: WebGL renderer, InstancedMesh, custom GLSL shader for day/night, OrbitControls |
| Orbit maths | [satellite.js](https://github.com/shashwatak/satellite-js) 5.0 (SGP4 from TLEs) |
| Libraries | Loaded from the jsDelivr CDN through an import map in `index.html` |
| Browser APIs | Fetch, EventSource (SSE), Geolocation, Pointer Events, `matchMedia` |

---

## Files

| File | What it does |
|---|---|
| [index.html](index.html) | Page layout and all CSS (sidebar, info panel, status card, mobile layout), import map, `file://` warning |
| [app.js](app.js) | UI bootstrap: server status checks, group filters, search, time controls, info panel, "Above me", zones, all paths, toasts, mobile bottom sheet |
| [scene.js](scene.js) | Everything 3D: Earth with day/night and clouds, real sun position, satellites, picking, trails, timed tracks, zones, location marker, camera follow |
| [data.js](data.js) | Data layer: loads groups and TLEs from the backend and computes each satellite's position. Falls back to `mock-data.js` |
| [satvision-api.js](satvision-api.js) | API client: one function per backend endpoint |
| [config.js](config.js) | Settings: API URL, default groups, per-group limits, starting time speed |
| [mock-data.js](mock-data.js) | Demo orbits used when the backend can't be reached |

How they depend on each other:

```
index.html ─► app.js ─┬─► scene.js ──► data.js (positionAt)
                      ├─► data.js ──┬─► satvision-api.js ──► backend /api/...
                      │             └─► mock-data.js (offline)
                      └─► config.js
```

---

## Settings ([config.js](config.js))

| Setting | Default | Meaning |
|---|---|---|
| `API_BASE` | worked out automatically (see below) | backend base URL |
| `DEFAULT_GROUPS` | `stations`, `visual`, `gps-ops`, `weather` | groups shown on first load. Starlink is off at first because it is about 10,500 satellites |
| `MAX_PER_GROUP` | `{ starlink: 1500 }` | most satellites taken from one group |
| `DEFAULT_MAX_PER_GROUP` | `3000` | limit for every other group |
| `DEFAULT_TIME_SCALE` | `60` | starting time speed (1 = real time) |

`API_BASE` is chosen in this order:

1. `?api=...` in the page URL.
2. The same origin, when the page URL contains `/satvision` (served by the JAR or by nginx).
3. `http://localhost:8081/satvision` (local development).

---

## How it works

### Positions are computed in the browser

The backend sends each group's TLEs once (`GET /api/satellites?group=`). On every frame, `data.js`'s
`positionAt(sat, date)` runs SGP4 with satellite.js for each satellite. This keeps thousands of satellites
moving smoothly without any network calls per frame.

The server is used for things that need the whole catalogue or more work: search, satellite details, timed
paths (`/track`), zones, satellites overhead and passes.

### Coordinates

- 1 scene unit = 1 Earth radius (6,371 km). Y is up (the North Pole).
- Satellites are placed in the **inertial** frame: `scene = (eci.x, eci.z, -eci.y) / 6371`.
- The Earth mesh rotates by the real sidereal angle (GMST), so the ground turns under the satellites.
- Things from the backend that are fixed to the ground (tracks, the "you are here" marker) are added as
  **children of the Earth mesh**, so they turn with it and line up.

### Status card

| Badge | Meaning |
|---|---|
| **LIVE DATA** | real TLEs from CelesTrak via the server |
| **SAMPLE DATA** | the server couldn't reach CelesTrak and is using its bundled TLEs |
| **CACHED DATA** | the last CelesTrak refresh failed, so the server is using the previous good data |
| **LOADING** | the server is still downloading data (about 20 s after it starts) |
| **MOCK DATA** | the server can't be reached: demo orbits. Real data loads on its own when the server returns |
| **LAST LOADED** | the server went offline after real data was loaded. Satellites keep moving, but server features are off |

The page checks the server every 15 seconds.

### Features

| Feature | Notes |
|---|---|
| Group filters | checkboxes from `GET /api/groups`, with the group's colour and count |
| Search | name or NORAD id, 250 ms debounce. A result that isn't loaded is fetched and added to the scene |
| Click a satellite | info panel with altitude, speed, orbit details, TLE age, then the timed path: solid = past, dashed = future, labels in local time |
| Time controls | rewind 60×, pause, 1×, 60×, 600×, Now. The path refreshes when time moves past it |
| 📍 Above me | asks for your location, turns the globe to you and follows your spot as the Earth turns, lists satellites more than 10° above your horizon, selects the highest one to show its path, and shows its next pass over you. Drag the globe to take back control. Needs `https://` or `localhost` |
| 🌐 Zones | LEO / MEO / GEO / HEO shells and the Van Allen belts with live counts. Needs the server |
| 🛰 All paths | every loaded satellite's orbit plus per-group statistics |

### Phones and tablets

On screens 720 px wide or less:

- The sidebar becomes a bottom sheet with a **Menu / Hide** button. It starts closed, and closes when you
  pick a satellite so the globe and details stay visible.
- The info panel moves to the top of the screen.
- Tapping a satellite picks the nearest visible one within about 28 px, because fingers are bigger than
  satellites. There is no hover tooltip on touch screens.
- The page uses the visible screen height (`dvh`) and the iPhone safe areas.

---

## Change things

- **Another group:** add it on the backend in `application.properties` (`satvision.source.groups[n]`).
  It appears in the filters by itself. Add its id to `DEFAULT_GROUPS` if it should be on at first.
- **Performance:** lower `MAX_PER_GROUP` or `DEFAULT_MAX_PER_GROUP`. `positionAt` runs for every satellite on every
  frame, so keep it free of fetches and parsing.
- **Look of the globe and satellites:** `scene.js` (`SAT_SIZE`, textures, shader, colours).
- **New backend call:** add a function to `satvision-api.js` and call it from `app.js`.
  Types for every response are in [../backned_doc/satvision-types.ts](../backned_doc/satvision-types.ts).

Before pushing, check the syntax the same way CI does:

```bash
for f in frontend/*.js; do node --check "$f"; done
```

---

## Deploy

There are two ways to deploy:

1. **Inside the backend JAR.** `backend/pom.xml` copies this folder into the JAR as static content. The
   *SatVision Production Deployment* workflow builds and ships it; the app is then at
   `http://<host>:8081/satvision/`.
2. **On its own through nginx.** The *SatVision Frontend Deployment* workflow
   ([Frontend-deploy.yml](../.github/workflows/Frontend-deploy.yml)) runs on every push to `main` that changes
   `frontend/`. It syntax-checks the JS, copies the folder to `/var/www/satvision` and keeps the previous copy as
   `/var/www/satvision.prev`. nginx serves it at `http://<host>/satvision/` and proxies `/satvision/api/` to the
   backend ([deploy/nginx/satvision.conf](../deploy/nginx/satvision.conf)).

**One-time nginx setup:** add `include snippets/satvision.conf;` inside the `server { }` block of
`/etc/nginx/sites-enabled/default`, then `sudo nginx -t && sudo systemctl reload nginx`. The workflow
installs and updates the snippet itself.

**Rollback (nginx):**

```bash
sudo rm -rf /var/www/satvision && sudo mv /var/www/satvision.prev /var/www/satvision
```

The deployed commit is in `/var/www/satvision/version.txt`.

---

## Troubleshooting

| Symptom | Cause and fix |
|---|---|
| Status card says "Opened from a file" | The page was opened with `file://`. Serve it over HTTP (see [Run it](#run-it)) |
| **MOCK DATA** although the backend runs | Wrong API URL or CORS. Check the URL under "Connecting to server…", use `?api=`, or add your origin to the backend's `CORS_ALLOWED_ORIGINS` |
| "Above me" says it needs HTTPS | Browsers only give a location to `https://` or `localhost` pages |
| "Above me": permission denied | Allow location for the site in the browser's site settings, then click again |
| Black globe, no textures | The jsDelivr CDN is blocked. Textures and libraries load from it |
| Choppy animation | Too many satellites: turn Starlink off or lower `MAX_PER_GROUP` |
