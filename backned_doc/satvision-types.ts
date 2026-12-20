/**
 * SatVision API: response types.
 * Base URL: http://localhost:8081/satvision   (all endpoints start with /api)
 * Times are ISO-8601 UTC strings. Distances in km, speeds in km/s, angles in degrees.
 * Scene coordinates: Earth radius = 1, Y-up (North Pole = +Y), Earth-fixed, lon 0° = +X, lon 90°E = -Z.
 */

export type IsoTime = string;
export type OrbitClass = 'LEO' | 'MEO' | 'GEO' | 'HEO';
export type OrbitalZone = 'LEO' | 'MEO' | 'GEO' | 'HEO';
export type ZoneId = OrbitalZone | 'INNER_VAN_ALLEN' | 'OUTER_VAN_ALLEN';
export type GroupId = 'stations' | 'visual' | 'starlink' | 'gps-ops' | 'weather';

export interface ApiError {
  status: number;          // 400 | 404 | 409 | 503
  error: string;
  message: string;
  path: string;
  timestamp: IsoTime;
}

// ---------- catalogue ----------

export interface GroupSummary {
  id: GroupId;
  label: string;
  color: string;           // suggested point colour, e.g. "#4FC3F7"
  count: number;
  updatedAt: IsoTime | null;
  source: 'celestrak' | 'fallback' | 'kept' | null;
}

export interface CatalogItem {
  id: number;              // NORAD id
  name: string;
  groups: GroupId[];
  orbitClass: OrbitClass;
  tle: [string, string];   // satellite.twoline2satrec(tle[0], tle[1])
}

export interface CatalogResponse {
  group: GroupId | 'all';
  count: number;
  generatedAt: IsoTime;
  items: CatalogItem[];
}

export interface SatelliteSummary {
  id: number;
  name: string;
  intlDesignator: string;
  groups: GroupId[];
  orbitClass: OrbitClass;
  inclinationDeg: number;
  periodMinutes: number;
  apogeeKm: number;
  perigeeKm: number;
  tleEpoch: IsoTime;
}

export interface PageResponse<T> {
  items: T[];
  total: number;
  page: number;
  size: number;
}

/** Full entity (as stored by the server). */
export interface Satellite {
  noradId: number;
  name: string;
  intlDesignator: string;
  groups: GroupId[];
  tleLine1: string;
  tleLine2: string;
  tleEpoch: IsoTime;
  inclinationDeg: number;
  eccentricity: number;
  raanDeg: number;
  argPerigeeDeg: number;
  meanAnomalyDeg: number;
  meanMotionRevPerDay: number;
  periodMinutes: number;
  semiMajorAxisKm: number;
  apogeeKm: number;
  perigeeKm: number;
  orbitClass: OrbitClass;
  updatedAt: IsoTime;
}

export interface SatelliteDetail {
  satellite: Satellite;
  position: SatellitePosition;
  tleAgeDays: number;      // > ~7: accuracy is degraded
}

// ---------- movement ----------

export interface SatellitePosition {
  id: number;
  t: IsoTime;
  lat: number;
  lon: number;             // [-180, 180)
  altKm: number;
  speedKmS: number;
  x: number;               // scene units
  y: number;
  z: number;
  zone: OrbitalZone;
}

export interface PositionSnapshot {
  computedAt: IsoTime | null;
  count: number;
  positions: SatellitePosition[];
}

// ---------- click & track ----------

export type TrackPhase = 'PAST' | 'NOW' | 'FUTURE';

export interface TrackPoint {
  t: IsoTime;
  offsetSec: number;       // negative = past
  label: string;           // "now", "-30 min", "+1 h 15 min", "+45 s"
  phase: TrackPhase;
  lat: number;
  lon: number;
  altKm: number;
  speedKmS: number;
  x: number;
  y: number;
  z: number;
  zone: OrbitalZone;
}

export interface ZoneTransition {
  t: IsoTime;
  label: string;
  from: OrbitalZone;
  to: OrbitalZone;
  pointIndex: number;
}

export interface TrackResponse {
  satellite: SatelliteSummary;
  referenceTime: IsoTime;
  stepSeconds: number;
  nowIndex: number;
  points: TrackPoint[];
  mapSegments: [number, number][];   // inclusive index ranges not crossing ±180°
  zoneTransitions: ZoneTransition[];
  recordedTrail: SatellitePosition[];
  followingUntil: IsoTime | null;
  tleAgeDays: number;
  accuracyHint: string;              // starts with "high" | "moderate" | "low"
}

export interface OrbitResponse {
  id: number;
  at: IsoTime;
  periodMinutes: number;
  pointCount: number;
  scene: [number, number, number][];   // valid at `at`; rotate around +Y by -earthRotationRadPerSec * dt
  eciKm: [number, number, number][];
  gmstRad: number;
  earthRotationRadPerSec: number;
}

export interface FollowResponse {
  id: number;
  following: boolean;
  followingUntil: IsoTime | null;
  trailPoints: number;
}

// ---------- zones ----------

export interface ZoneInfo {
  id: ZoneId;
  label: string;
  innerKm: number;
  outerKm: number;
  innerRadius: number;     // scene units
  outerRadius: number;
  orbital: boolean;        // false = overlay (Van Allen belts)
  color: string;
  description: string;
  liveCount: number | null;
}

export interface ZonesResponse {
  computedAt: IsoTime | null;
  zones: ZoneInfo[];
}

export interface RegionHit {
  position: SatellitePosition;
  name: string;
  groundDistanceKm: number;
}

export interface RegionResponse {
  computedAt: IsoTime | null;
  lat: number;
  lon: number;
  radiusKm: number;
  minAltKm: number;
  maxAltKm: number;
  count: number;
  hits: RegionHit[];
}

// ---------- sky (user GPS) ----------

export interface Observer {
  lat: number;
  lon: number;
  heightM: number;
  x: number;               // pin position in scene units
  y: number;
  z: number;
}

export interface VisibleSatellite {
  id: number;
  name: string | null;
  orbitClass: OrbitClass | null;
  azimuthDeg: number;      // 0 = N, 90 = E
  elevationDeg: number;    // 90 = overhead
  compass: string;         // "N", "NNE", ... "NNW"
  rangeKm: number;
  position: SatellitePosition;
}

export interface SkyResponse {
  computedAt: IsoTime | null;
  observer: Observer;
  minElevationDeg: number;
  count: number;
  satellites: VisibleSatellite[];
}

export interface Pass {
  rise: IsoTime;
  riseAzimuthDeg: number;
  riseCompass: string;
  peak: IsoTime;
  peakElevationDeg: number;
  peakAzimuthDeg: number;
  peakCompass: string;
  set: IsoTime;
  setAzimuthDeg: number;
  setCompass: string;
  durationSec: number;
  quality: 'excellent' | 'good' | 'low';
  inProgress: boolean;
}

export interface PassesResponse {
  satellite: SatelliteSummary;
  observer: Observer;
  from: IsoTime;
  to: IsoTime;
  minElevationDeg: number;
  count: number;
  passes: Pass[];
}

// ---------- ops ----------

export interface EtlGroupResult {
  group: GroupId;
  source: 'celestrak' | 'fallback' | 'kept' | 'failed';
  fetched: number;
  loaded: number;
  rejected: number;
  message: string;
}

export interface EtlReport {
  runId: string;
  startedAt: IsoTime;
  finishedAt: IsoTime;
  status: 'OK' | 'DEGRADED' | 'PARTIAL';
  totalSatellites: number;
  groups: EtlGroupResult[];
}

export interface EtlStatus {
  running: boolean;
  streamSubscribers: number;
  store: 'memory' | 'redis';
  lastRun: EtlReport | Record<string, never>;
}
