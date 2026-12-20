# SatVision backend (locationservice)

Spring Boot service behind the SatVision 3D satellite explorer. It pulls open satellite data, keeps the
catalogue and live positions in a store (**in-memory by default, Redis optional**), and serves REST and
Server-Sent Events APIs for the Three.js frontend.

- **Data source:** [CelesTrak GP API](https://celestrak.org/NORAD/elements/) (free, no API key). Groups:
  stations, brightest, Starlink, GPS and weather, about 10,800 satellites.
- **Orbit model:** SGP4/SDP4 through [predict4java](https://github.com/davidmoten/predict4java), plus our own
  ECI/ECEF/scene conversions (`orbit/GeoMath`).
- **Store:** holds entities, groups, the search index, live positions, the geo index, followed trails and
  cached orbit rings. Toggle it with `satvision.store.type` (`memory` by default, or `redis`). See [Storage](#storage-memory-or-redis).
- **Base URL:** `http://<host>:8081/satvision` (port `8081`, context path `/satvision`).
- **Frontend included:** the JAR also packages [`../frontend`](../frontend/README.md) as static content, so
  `http://<host>:8081/satvision/` is the 3D app and `http://<host>:8081/satvision/api/...` is the API, on the same
  origin with no CORS needed.

Back to the [project README](../README.md). Frontend integration docs are in [`../backned_doc/`](../backned_doc/README.md).

## Tech stack

| Area | Technology |
|---|---|
| Language / runtime | Java 17 |
| Framework | Spring Boot 4.2: `spring-boot-starter-webmvc`, `-validation`, `-actuator`, `-data-redis`, scheduling |
| Build | Maven with the wrapper (`mvnw` / `mvnw.cmd`) |
| Orbit maths | [predict4java](https://github.com/davidmoten/predict4java) 1.3 (SGP4/SDP4) + own `GeoMath` / `ObserverMath` |
| Storage | `InMemoryKeyValueStore` (default) or Redis 6.2+ through Spring Data Redis (Lettuce) |
| APIs | REST (JSON), Server-Sent Events (`SseEmitter`) |
| Data | CelesTrak GP API over HTTPS (`java.net.http`), bundled TLEs in `src/main/resources/fallback/` |
| Tests | JUnit 5, Spring Boot Test; no Redis or network needed |
| Ops | Actuator health (with a custom `store` indicator), GitHub Actions deploy to a VPS, nginx reverse proxy |

---

## 1. Run it

### Prerequisites

| Need | Version | Notes |
|---|---|---|
| Java | 17+ | builds with the bundled Maven wrapper |
| Redis | 6.2+ | **optional**, only for `STORE_TYPE=redis` (`GEOSEARCH` is used; Redis, Memurai, ElastiCache, Upstash, ...) |
| Outbound HTTPS | to `celestrak.org` | optional; without it the bundled sample TLEs are loaded |

### Build

```bash
./mvnw clean package          # Windows: mvnw.cmd clean package
# -> target/locationservice-0.0.1-SNAPSHOT.jar  (runs the tests; no Redis or network needed)
```

The build copies `../frontend/**` (`.html`, `.js`, `.css` and images) into the JAR's `static/` folder (see
`<resources>` in `pom.xml`). Build from inside `backend/` with the repository checked out, so `../frontend` exists.

### Storage: memory or Redis

Set it in `application.properties` (or with env vars):

```properties
satvision.store.type=memory              # default: in-process, no Redis needed   (env STORE_TYPE)
satvision.store.fallback-to-memory=true  # with type=redis: use memory if Redis is down at startup (env STORE_FALLBACK_TO_MEMORY)
```

| | `memory` (default) | `redis` |
|---|---|---|
| External dependency | none | Redis 6.2+ |
| Data after restart | reloaded by the startup ETL (about 20 s) | kept |
| Several app instances | each has its own copy | shared |
| Redis down at startup | n/a | falls back to memory with a warning (or fails if `fallback-to-memory=false`) |
| Memory use | about 310 MB process for 10.8k satellites | lower JVM heap, about 25 MB in Redis |

The active store shows in `/actuator/health` (`components.store.details.type`) and `/api/etl/status` (`store`).
The fallback is decided **at startup**: if Redis goes down while the app is running, requests return 503 until it comes back.

All storage goes through `store/KeyValueStore` (`InMemoryKeyValueStore` / `RedisKeyValueStore`), so the rest of the
code doesn't change when you switch.

### Run the JAR

```bash
java -jar target/locationservice-0.0.1-SNAPSHOT.jar
```

Override settings with environment variables or `--property=value`:

| Env var / property | Default | Purpose |
|---|---|---|
| `STORE_TYPE` | `memory` | `memory` or `redis` |
| `STORE_FALLBACK_TO_MEMORY` | `true` | with `redis`: run in memory if Redis is unreachable at startup |
| `REDIS_HOST` | `localhost` | Redis host |
| `REDIS_PORT` | `6379` | Redis port |
| `REDIS_PASSWORD` | *(empty)* | Redis password |
| `SERVER_PORT` | `8081` | HTTP port |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:*,http://127.0.0.1:*,null` | comma-separated origin patterns; add your frontend's deployed origin |
| `ETL_CRON` | `0 0 */6 * * *` | ETL schedule (CelesTrak asks for no more than one download per group every 2 h) |
| `POSITIONS_TICK_MS` | `5000` | how often live positions are recomputed and written to the store |
| `POSITIONS_ENABLED` | `true` | turn the live tick off (for example on a tiny instance) |

Example on a server:

```bash
# default: in-memory, no Redis
CORS_ALLOWED_ORIGINS=https://satvision.example.com java -Xms256m -Xmx768m -jar locationservice-0.0.1-SNAPSHOT.jar

# with Redis
STORE_TYPE=redis REDIS_HOST=10.0.0.5 REDIS_PASSWORD=secret \
CORS_ALLOWED_ORIGINS=https://satvision.example.com java -Xms256m -Xmx768m -jar locationservice-0.0.1-SNAPSHOT.jar
```

### Check it

```bash
# the 3D app:  http://localhost:8081/satvision/
curl http://localhost:8081/satvision/actuator/health        # status UP; components.store shows memory or redis
curl http://localhost:8081/satvision/api/etl/status         # last ETL run, per-group counts
curl "http://localhost:8081/satvision/api/satellites/search?q=iss"
```

On startup the ETL runs in the background. Live CelesTrak data takes about 20 s; `/api/etl/status` shows
`lastRun.status = OK` when it is done. The position tick starts writing positions within a few seconds after that.

---

## 1b. Deploy (GitHub Actions → VPS)

The workflows live at the **repository root** in [`.github/workflows/`](../.github/workflows/) (GitHub only reads
them there). Two of them handle the backend, the same pattern as the HRMS backend:

| Workflow | Trigger | What it does |
|---|---|---|
| **SatVision Production Deployment** (`Production-deploy.yml`) | manual (*Actions → Run workflow*) | builds in `backend/` with Java 17 and runs the unit tests, checks that the frontend (`static/index.html`) is inside the JAR, then copies the JAR to `/opt/satvision_backend/satvision.jar` over SCP. The previous JAR is kept as `satvision.jar.prev`. |
| **SatVision Production Restart** (`Production-Task-Update.yml`) | automatically after a successful deploy, or manually | frees port 8081, starts the JAR with `nohup` and `/opt/satvision_backend/.env`, then **waits for `/satvision/actuator/health` = UP**. If the service is not healthy within 90 s, it fails and prints the last 80 log lines. |

**GitHub secrets** (*Settings → Secrets and variables → Actions*): `VPS_HOST`, `VPS_USER`, `VPS_SSH_KEY`
(the same names as HRMS, so the same values work if it's the same server).

**One-time server setup**

```bash
sudo apt install -y openjdk-17-jre-headless curl          # enough for the default in-memory store
# only for STORE_TYPE=redis:  sudo apt install -y redis-server && sudo systemctl enable --now redis-server
sudo mkdir -p /opt/satvision_backend && sudo chown $USER:$USER /opt/satvision_backend
cp .env.example /opt/satvision_backend/.env      # then edit REDIS_*, CORS_ALLOWED_ORIGINS
```

The `VPS_USER` needs passwordless `sudo` for `mkdir/chown/lsof/ss/kill/systemctl` (same as HRMS).
Logs: `/opt/satvision_backend/logs/satvision-YYYY-MM-DD.log`.

**Rollback:** `cd /opt/satvision_backend && mv satvision.jar.prev satvision.jar`, then run the
*SatVision Production Restart* workflow manually.

The restart also checks that the frontend page is served at `/satvision/`.

**Reverse proxy (nginx):** the ready-made snippet is [`../deploy/nginx/satvision.conf`](../deploy/nginx/satvision.conf).
It serves the frontend from `/var/www/satvision` and proxies `/satvision/api/` and `/satvision/actuator/health` to
`127.0.0.1:8081`, with `proxy_buffering off` so the SSE stream (`/api/positions/stream`) stays live. The separate
**SatVision Frontend Deployment** workflow installs it and publishes the frontend; see
[frontend/README.md](../frontend/README.md#deploy). Behind nginx the page and the API share one origin, so no CORS setting is needed.

---

## 2. Architecture

```
            Extract                  Transform                        Load
CelesTrak ───────────► TleParser ─────────────────► EtlService ───────────────► Store (memory | Redis)
(or fallback/*.tle)    checksum, epoch, derived     merge groups, atomic        sv:sat:*, sv:group:*,
                       elements, orbit class        swap, lock, report          sv:idx:name, sv:groups
                                                                                     │
   every 5 s: PositionTickService ◄──── SatelliteCatalog (in-memory copy) ◄──────────┘
        │  SGP4 for every satellite → sv:pos:latest (hash) + sv:pos:geo (GEO)
        │  followed satellites       → sv:trail:{id} (capped list)
        └─ SSE fan-out               → /api/positions/stream
```

| Package | What it contains |
|---|---|
| `domain` | `Satellite` entity, `OrbitClass` (LEO/MEO/GEO/HEO), `Zone` (3D altitude shells and Van Allen belts) |
| `etl` | `CelesTrakClient` (extract + fallback), `TleParser` (transform), `EtlService` (orchestration, schedule, lock), `EtlReport` |
| `orbit` | `OrbitPropagator` (SGP4 + speed), `GeoMath` (GMST, WGS84, ECI↔ECEF, scene mapping), `ObserverMath` (azimuth/elevation) |
| `repository` | `RedisKeys` (every key in one place), `SatelliteRepository`, `PositionRepository`, `TrackingRepository` |
| `service` | `SatelliteService`, `TrackingService` (click → track / follow), `ZoneService`, `SkyService` (above me / passes), `PositionTickService`, `PositionStreamHub`, `SatelliteCatalog` |
| `web` | REST controllers + `GlobalExceptionHandler` (uniform `ApiError` JSON) |

### ETL behaviour

- **Schedule:** on startup (background thread) and on `satvision.etl.cron`; manual trigger with `POST /api/etl/run`.
- **Per group:** fetch → parse → validate (checksums, matching ids, line length) → derive period, apogee, perigee,
  semi-major axis and orbit class.
- **Merge:** a satellite in several groups (for example the ISS in `stations` and `visual`) is stored once, with `groups = [..]`.
- **Atomic load:** group sets and the name index are written to `:tmp` keys and `RENAME`d, so readers never see half a load.
- **Failure handling:** if a download fails, the group keeps its previous data (`source: kept`). If no data exists yet,
  it loads `src/main/resources/fallback/{group}.tle` (`source: fallback`). Status is `OK`, `DEGRADED` or `PARTIAL`.
- **Concurrency:** `SET NX` lock `sv:etl:lock` (10 min), so it is safe to run several instances.
- **Expiry:** entities have a 7-day TTL, so objects that leave every group age out on their own.

### Store keys

The same keys are used in both stores (Redis-style names, in-memory maps in memory mode). See `repository/RedisKeys.java`. In summary:

| Key | Type | Content |
|---|---|---|
| `sv:sat:{id}` | string | JSON `Satellite` |
| `sv:group:{group}` | set | NORAD ids |
| `sv:groups` | hash | group → JSON summary (count, source, updatedAt) |
| `sv:idx:name` | zset | `"lower name\|id"`, used for prefix (ZRANGEBYLEX) and substring (ZSCAN) search |
| `sv:catalog:version` | string | bumped after each load |
| `sv:pos:latest` | hash | id → JSON live position |
| `sv:pos:geo` | geo | sub-satellite points for region queries |
| `sv:pos:computedAt` | string | tick time |
| `sv:track:active` | zset | followed ids, score = expiry |
| `sv:trail:{id}` | list | recorded positions (max 720 = 1 h at 5 s) |
| `sv:orbit:{id}:{epoch}:{n}` | string | cached orbit ring (10 min TTL) |
| `sv:etl:last` / `sv:etl:lock` | string | last report / run lock |

Memory: about 25 MB for the full catalogue plus live positions.

---

## 3. API overview

All paths are under `/satvision`. Full reference with examples: [`../backned_doc/API_REFERENCE.md`](../backned_doc/API_REFERENCE.md).

| Method | Path | Purpose |
|---|---|---|
| GET | `/api/groups` | filter chips (counts, colours) |
| GET | `/api/satellites?group=` | catalogue with TLEs (client-side propagation) |
| GET | `/api/satellites/search` | name or NORAD search with filters and paging |
| GET | `/api/satellites/{id}` | info panel: entity + current position |
| GET | `/api/satellites/{id}/position?at=` | position at any time |
| GET | `/api/satellites/{id}/track` | click: past and future path with time labels |
| GET | `/api/satellites/{id}/orbit` | full orbit ring for 3D |
| GET | `/api/positions` | live snapshot (or `?at=` time travel) |
| GET | `/api/positions/stream` | SSE live positions |
| POST/DELETE | `/api/tracking/{id}` | start/stop server-side trail recording |
| GET | `/api/tracking/{id}/trail` | recorded trail |
| GET | `/api/zones` | 3D altitude shells + live counts |
| GET | `/api/zones/{zone}/satellites` | who is in a zone |
| GET | `/api/zones/region` | 3D cylinder query |
| GET | `/api/sky/overhead` | satellites above the user's GPS location |
| GET | `/api/sky/passes/{id}` | next passes over the user |
| GET | `/api/etl/status`, POST `/api/etl/run` | ETL ops |
| GET | `/actuator/health` | health |

---

## 4. Tests

```bash
./mvnw test
```

- `OrbitPhysicsTest`: real TLEs. The ISS is at 370–440 km and 7.55–7.75 km/s, with latitude bounded by its 51.6°
  inclination. GPS is at about 20,200 km and 3.87 km/s. The orbit ring closes. Checksums are validated.
  The scene axes match Three.js.
- `ObserverMathTest`: overhead is 90° elevation, the azimuth compass is correct, and far satellites are below the horizon.
- `TrackLabelTest`: human-readable time labels.
- `LocationserviceApplicationTests`: the Spring context wires up without Redis.
- `InMemoryKeyValueStoreTest`: the in-memory store matches the Redis behaviour the code relies on (TTL, RENAME, lex order, capped lists, geo radius).
- `InMemoryEndToEndTest`: full flow in memory mode, offline (ETL from fallback, tick, search, track, follow and trail, zones, overhead, region).
- `RedisFallbackTest`: `store.type=redis` with Redis unreachable starts in memory, and health shows it.

## 5. Known limits

- SGP4 accuracy is about 1 km near the TLE epoch and drifts by a few km a day. Each track response includes `tleAgeDays` and `accuracyHint`.
- Polar points are clamped to ±85.05° in the GEO index, so region queries centred on the poles are approximate.
- `/api/positions?group=starlink` returns about 10,500 positions (about 1.5 MB). For 60 fps animation, propagate
  on the client from `/api/satellites` TLEs, as the frontend guide describes.
- No authentication yet. Put `/api/etl/run` behind your gateway or a firewall when you deploy publicly.
