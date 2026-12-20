# SatVision: 3D satellite explorer

SatVision shows thousands of real satellites moving around a 3D Earth in the browser. You can search for a
satellite, click it to see its past and future path with times, speed time up or rewind it, show the orbital
zones (LEO, MEO, GEO and the Van Allen belts) and see which satellites are above you right now.

Orbital data comes from [CelesTrak](https://celestrak.org) (free, no API key).

| Part | Tech | Docs |
|---|---|---|
| [`frontend/`](frontend/) | Static Three.js app (ES modules, no build step) | [frontend/README.md](frontend/README.md) |
| [`backend/`](backend/) | Spring Boot 4 service (Java 17): ETL, SGP4 orbit maths, REST + SSE API | [backend/README.md](backend/README.md) |
| [`backned_doc/`](backned_doc/) | API integration guide, full API reference, TypeScript types | [backned_doc/README.md](backned_doc/README.md) |
| [`frontend_doc/`](frontend_doc/) | Original frontend contract between `data.js` and `scene.js` | [FRONTEND_GUIDE.md](frontend_doc/FRONTEND_GUIDE.md) |
| [`deploy/`](deploy/) | nginx snippet for the production server | [satvision.conf](deploy/nginx/satvision.conf) |
| [`.github/workflows/`](.github/workflows/) | Build and deploy to the VPS | see [Deploy](#deploy) |

---

## Tech stack

### Frontend

| Area | Technology |
|---|---|
| Language | Plain JavaScript (ES modules), HTML5, CSS3. No framework, no bundler, no build step |
| 3D rendering | [Three.js](https://threejs.org) 0.161 (WebGL): InstancedMesh for thousands of satellites, custom GLSL day/night Earth shader, OrbitControls, BufferGeometryUtils |
| Orbit maths in the browser | [satellite.js](https://github.com/shashwatak/satellite-js) 5.0 (SGP4/SDP4 propagation from TLEs) |
| Module loading | Browser import map, libraries from the jsDelivr CDN |
| Earth textures | three.js and three-globe example textures (day, night lights, clouds) from jsDelivr |
| Browser APIs | Fetch, Server-Sent Events (EventSource), Geolocation, Pointer Events, `matchMedia` |
| Offline fallback | `mock-data.js`: demo circular orbits when the server is unreachable |

### Backend

| Area | Technology |
|---|---|
| Language / runtime | Java 17 |
| Framework | Spring Boot 4.2 (Spring Web MVC, Validation, Actuator, Scheduling) |
| Build | Maven (with the Maven wrapper `mvnw`) |
| Orbit maths | [predict4java](https://github.com/davidmoten/predict4java) 1.3 (SGP4/SDP4), plus own GMST, WGS84, ECI/ECEF and observer (azimuth/elevation) maths |
| Storage | In-memory key-value store (default) or **Redis 6.2+** via Spring Data Redis (sets, sorted sets, hashes, GEO index), switched with one setting |
| APIs | REST (JSON) and Server-Sent Events for live positions |
| Data source | [CelesTrak GP API](https://celestrak.org/NORAD/elements/) (TLEs; bundled sample TLEs as a fallback) |
| Tests | JUnit 5, Spring Boot Test (`spring-boot-starter-webmvc-test`) |

### Infrastructure and delivery

| Area | Technology |
|---|---|
| Hosting | Linux VPS (Ubuntu), OpenJDK 17 JRE |
| Web server / reverse proxy | nginx (static frontend + proxy to the backend, SSE-friendly) |
| CI/CD | GitHub Actions (`actions/setup-java`, `appleboy/scp-action`, `appleboy/ssh-action`) |
| Packaging | One executable Spring Boot JAR that also contains the frontend; or the frontend served by nginx on its own |
| Health checks | Spring Boot Actuator `/actuator/health` (includes which store is active) |

---

## How it fits together

```
                         every 6 h
 CelesTrak  ──────────────────────────►  backend (Spring Boot, :8081/satvision)
 (TLE data)                               ├─ ETL: download, validate, store TLEs (memory or Redis)
                                          ├─ SGP4: live positions every 5 s, tracks, passes, zones
                                          └─ REST /api/...  +  SSE /api/positions/stream
                                                     │
                                                     ▼  JSON (TLEs, tracks, zones, sky)
 browser  ◄──────────────────────────────  frontend (Three.js)
                                           ├─ propagates every satellite in the browser (satellite.js)
                                           └─ asks the server for search, tracks, zones, "above me"
```

- The browser downloads TLEs once per group and computes every satellite's position itself each frame, so
  the animation stays smooth with thousands of satellites.
- The server does the work that needs the whole catalogue or careful maths: search, timed tracks, zone
  counts, passes over the user and the live position stream.
- If the server is unreachable, the frontend falls back to demo orbits and says so in its status card.
  It switches to real data on its own when the server comes back.

---

## Quick start (local)

**You need:** Java 17+. Redis is optional.

```bash
cd backend
./mvnw clean package                              # Windows: mvnw.cmd clean package
java -jar target/locationservice-0.0.1-SNAPSHOT.jar
```

Open **http://localhost:8081/satvision/**. The JAR serves both the API and the frontend from the same origin.

On first start the server downloads satellite data from CelesTrak, which takes about 20 seconds. The status
card shows **LOADING** until it is done, then **LIVE DATA**. Without internet access the server uses its
bundled sample TLEs and the card shows **SAMPLE DATA**.

### Working on the frontend only

The frontend has no build step. Serve the folder over HTTP (browsers block ES modules on `file://`):

```bash
cd frontend
python -m http.server 8000                        # or: npx serve .
```

Open http://localhost:8000. It calls the backend at `http://localhost:8081/satvision` by default. To point it
at another backend, add `?api=https://host/satvision` to the page URL.

Edits to `frontend/` show up on refresh. You only need to rebuild the JAR to ship them inside it.

---

## Features

| Feature | Where to find it |
|---|---|
| Real satellites on a day/night Earth with the real sun position | the globe |
| Group filters: Space Stations, Brightest, Starlink, GPS, Weather | sidebar → Groups |
| Search by name or NORAD id | sidebar → Search |
| Click a satellite: details, past path (solid) and future path (dashed) with local times | click or tap a satellite |
| Pause, speed up (60×, 600×), rewind, jump back to now | sidebar → Time |
| Turn the globe to your location, list the satellites above you, show the highest one's path and its next pass over you | sidebar → 📍 Above me (needs HTTPS or localhost) |
| LEO / MEO / GEO shells and Van Allen belts, with live counts | sidebar → 🌐 Zones |
| Every orbit path at once plus per-group statistics | sidebar → 🛰 All paths |
| Works on phones: the sidebar becomes a bottom sheet | screens 720 px wide or less |

---

## Deploy

Production is one VPS with nginx in front. Three manually or automatically triggered GitHub Actions
workflows deploy it:

| Workflow | Trigger | What it does |
|---|---|---|
| **SatVision Production Deployment** ([Production-deploy.yml](.github/workflows/Production-deploy.yml)) | manual | Runs the tests, builds one JAR containing the API and the frontend, copies it to `/opt/satvision_backend/satvision.jar` and keeps the previous JAR as `satvision.jar.prev` |
| **SatVision Production Restart** ([Production-Task-Update.yml](.github/workflows/Production-Task-Update.yml)) | after a successful deployment, or manual | Restarts the JAR and waits for `/satvision/actuator/health` to report UP |
| **SatVision Frontend Deployment** ([Frontend-deploy.yml](.github/workflows/Frontend-deploy.yml)) | push to `main` touching `frontend/` or `deploy/nginx/`, or manual | Syntax-checks the JS, publishes `frontend/` to `/var/www/satvision` for nginx and installs the nginx snippet. The backend is not touched |

**Secrets** (*Settings → Secrets and variables → Actions*): `VPS_HOST`, `VPS_USER`, `VPS_SSH_KEY`.

With nginx, the public URLs are:

| URL | Served by |
|---|---|
| `http://<host>/` | redirects to `/satvision/` |
| `http://<host>/satvision/` | the static frontend in `/var/www/satvision` |
| `http://<host>/satvision/api/...` | proxied to the backend on `127.0.0.1:8081` |

One-time server setup and rollback steps are in [backend/README.md](backend/README.md#1b-deploy-github-actions--vps)
and [frontend/README.md](frontend/README.md#deploy).

---

## Repository layout

```
.github/workflows/   CI/CD (backend JAR, restart, frontend to nginx)
backend/             Spring Boot service; its JAR also packages ../frontend as static content
backned_doc/         API guide, API reference, TypeScript types for every response
deploy/nginx/        nginx location blocks (/satvision/ and /satvision/api/)
frontend/            index.html, app.js, scene.js, data.js, config.js, satvision-api.js, mock-data.js
frontend_doc/        original frontend contract (data.js ↔ scene.js)
```

## Known limits

- Positions use SGP4. They are accurate to about 1 km near the TLE date and drift by a few km per day after it.
  The info panel shows the TLE age.
- Starlink is about 10,500 satellites. The frontend loads at most 1,500 of them so the animation stays smooth
  (see `MAX_PER_GROUP` in [frontend/config.js](frontend/config.js)).
- There is no authentication. Keep `POST /api/etl/run` behind a firewall or gateway on a public server.
- "Above me" uses browser geolocation, which only works on `https://` or `localhost`.

## Credits

Orbital data: CelesTrak (celestrak.org). 3D: [Three.js](https://threejs.org). Browser orbit maths:
[satellite.js](https://github.com/shashwatak/satellite-js). Server orbit maths:
[predict4java](https://github.com/davidmoten/predict4java).
