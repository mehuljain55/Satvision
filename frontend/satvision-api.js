/**
 * SatVision API client: a dependency-free ES module.
 *
 *   import { createSatVisionClient, positionAtClient, toScene } from './satvision-api.js';
 *   const api = createSatVisionClient('http://localhost:8081/satvision');
 *
 * Types: see satvision-types.ts. Every method returns a Promise of the parsed JSON, and throws
 * SatVisionError (with .status and .body = ApiError) on a non-2xx response.
 */

export const EARTH_RADIUS_KM = 6371;

export class SatVisionError extends Error {
  constructor(status, body) {
    super(body?.message || `HTTP ${status}`);
    this.name = 'SatVisionError';
    this.status = status;
    this.body = body;
  }
}

/** @param {string} baseUrl e.g. 'http://localhost:8081/satvision' (no trailing slash needed) */
export function createSatVisionClient(baseUrl) {
  const base = baseUrl.replace(/\/+$/, '');

  const toIso = (v) => (v instanceof Date ? v.toISOString() : v);

  function url(path, params = {}) {
    const u = new URL(base + path);
    for (const [k, v] of Object.entries(params)) {
      if (v === undefined || v === null || v === '') continue;
      u.searchParams.set(k, Array.isArray(v) ? v.join(',') : String(toIso(v)));
    }
    return u.toString();
  }

  async function request(method, path, params, init = {}) {
    const res = await fetch(url(path, params), { method, headers: { Accept: 'application/json' }, ...init });
    const text = await res.text();
    const body = text ? JSON.parse(text) : null;
    if (!res.ok) throw new SatVisionError(res.status, body);
    return body;
  }

  const get = (path, params, init) => request('GET', path, params, init);

  return {
    // ---- catalogue ----
    /** @returns {Promise<import('./satvision-types').GroupSummary[]>} */
    groups: () => get('/api/groups'),
    /** @returns {Promise<import('./satvision-types').CatalogResponse>} */
    catalog: (group) => get('/api/satellites', { group }),
    /** @param {{q?:string, group?:string, orbitClass?:string, page?:number, size?:number}} opts */
    search: (opts = {}, init) => get('/api/satellites/search', opts, init),
    /** @returns {Promise<import('./satvision-types').SatelliteDetail>} */
    satellite: (id, { at } = {}) => get(`/api/satellites/${id}`, { at }),

    // ---- movement ----
    position: (id, { at } = {}) => get(`/api/satellites/${id}/position`, { at }),
    /** @param {{group?:string, ids?:number[], at?:string|Date}} opts */
    positions: (opts = {}) => get('/api/positions', opts),
    /**
     * Live positions over SSE (one snapshot every ~5 s).
     * @param {{group?:string, ids?:number[]}} opts
     * @param {(snap: import('./satvision-types').PositionSnapshot) => void} onSnapshot
     * @returns {() => void} unsubscribe
     */
    streamPositions(opts, onSnapshot, onError) {
      const es = new EventSource(url('/api/positions/stream', opts));
      es.addEventListener('positions', (e) => onSnapshot(JSON.parse(e.data)));
      if (onError) es.onerror = onError;
      return () => es.close();
    },

    // ---- click & track ----
    /** @param {{at?:string|Date, minutesBack?:number, minutesAhead?:number, stepSeconds?:number}} opts */
    track: (id, opts = {}) => get(`/api/satellites/${id}/track`, opts),
    /** @param {{at?:string|Date, points?:number}} opts */
    orbit: (id, opts = {}) => get(`/api/satellites/${id}/orbit`, opts),
    follow: (id, { minutes } = {}) => request('POST', `/api/tracking/${id}`, { minutes }),
    unfollow: (id, { clearTrail = false } = {}) => request('DELETE', `/api/tracking/${id}`, { clearTrail }),
    trail: (id) => get(`/api/tracking/${id}/trail`),

    // ---- zones ----
    zones: () => get('/api/zones'),
    /** @param {'LEO'|'MEO'|'GEO'|'HEO'|'INNER_VAN_ALLEN'|'OUTER_VAN_ALLEN'} zone */
    inZone: (zone, opts = {}) => get(`/api/zones/${zone}/satellites`, opts),
    /** @param {{lat:number, lon:number, radiusKm?:number, minAltKm?:number, maxAltKm?:number, group?:string, limit?:number}} opts */
    region: (opts) => get('/api/zones/region', opts),

    // ---- sky (user GPS) ----
    /** @param {{lat:number, lon:number, heightM?:number, minElevation?:number, group?:string, at?:string|Date, limit?:number}} opts */
    overhead: (opts) => get('/api/sky/overhead', opts),
    /** @param {{lat:number, lon:number, heightM?:number, minElevation?:number, from?:string|Date, hours?:number}} opts */
    passes: (id, opts) => get(`/api/sky/passes/${id}`, opts),

    // ---- ops ----
    etlStatus: () => get('/api/etl/status'),
    health: () => fetch(base + '/actuator/health').then((r) => r.json()),
  };
}

/**
 * Same mapping the backend uses for x/y/z. Earth radius = 1, Y-up, Earth-fixed,
 * lon 0 = +X, lon 90E = -Z. Matches THREE.SphereGeometry with an equirectangular texture.
 */
export function toScene(latDeg, lonDeg, altKm) {
  const r = 1 + altKm / EARTH_RADIUS_KM;
  const lat = (latDeg * Math.PI) / 180;
  const lon = (lonDeg * Math.PI) / 180;
  return { x: r * Math.cos(lat) * Math.cos(lon), y: r * Math.sin(lat), z: -r * Math.cos(lat) * Math.sin(lon) };
}

/** Inverse of toScene: scene point (e.g. a raycast hit on the globe) to lat/lon/alt. */
export function fromScene(x, y, z) {
  const r = Math.hypot(x, y, z);
  return {
    lat: (Math.asin(y / r) * 180) / Math.PI,
    lon: (Math.atan2(-z, x) * 180) / Math.PI,
    altKm: (r - 1) * EARTH_RADIUS_KM,
  };
}

/**
 * Client-side propagation with satellite.js (global `satellite`, or pass the module as `sat`).
 * Produces the same shape and coordinates as the backend's SatellitePosition (minus id and zone).
 * @returns {{x:number,y:number,z:number,lat:number,lon:number,altKm:number,speedKmS:number}|null}
 */
export function positionAtClient(satrec, date, sat = globalThis.satellite) {
  const pv = sat.propagate(satrec, date);
  if (!pv || !pv.position || !pv.velocity) return null; // decayed / invalid TLE
  const gd = sat.eciToGeodetic(pv.position, sat.gstime(date));
  const lat = sat.degreesLat(gd.latitude);
  const lon = sat.degreesLong(gd.longitude);
  const altKm = gd.height;
  const v = pv.velocity;
  return { ...toScene(lat, lon, altKm), lat, lon, altKm, speedKmS: Math.hypot(v.x, v.y, v.z) };
}

/** Orbital zone for an altitude, same as the backend's `zone` field. */
export function zoneOf(altKm) {
  if (altKm < 2000) return 'LEO';
  if (altKm < 35586) return 'MEO';
  if (altKm < 35986) return 'GEO';
  return 'HEO';
}
