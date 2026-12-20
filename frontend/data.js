// data.js: data layer. It talks to the SatVision backend and keeps the scene contract:
//
//   loadSatellites(groupIds?) -> Promise<[{ id, name, group, groupId, color, tle, satrec, periodMinutes, ... }]>
//   positionAt(sat, date)     -> { x, y, z, altKm, speedKmS }   // x,y,z in Earth radii, INERTIAL frame
//
// Frames. scene.js rotates the Earth mesh by GMST, so satellites must be in the inertial (ECI) frame:
//   scene = (eci.x, eci.z, -eci.y) / 6371
// The backend's x/y/z (tracks, observer pins) are Earth-fixed in the same axes, so scene.js attaches
// those to the Earth mesh, and they line up.
//
// If the backend is unreachable, it falls back to mock-data.js so the 3D demo still runs.

import * as satellite from 'satellite.js';
import { createSatVisionClient } from './satvision-api.js';
import { API_BASE, DEFAULT_GROUPS, MAX_PER_GROUP, DEFAULT_MAX_PER_GROUP } from './config.js';
import { mockGroups, mockSatellites, mockPositionAt } from './mock-data.js';

const EARTH_RADIUS_KM = 6371;

export const api = createSatVisionClient(API_BASE);

/** 'backend' once the API answered, 'mock' after falling back. */
export let dataSource = 'backend';

let groupCache = null;

/** Forget cached groups so the next load asks the backend again (e.g. after it comes back online). */
export function resetData() {
  groupCache = null;
  dataSource = 'backend';
}

/** Group chips: [{id, label, color, count, source}] from the backend (mock groups if offline). */
export async function loadGroups() {
  if (groupCache) return groupCache;
  try {
    groupCache = await api.groups();
    dataSource = 'backend';
  } catch (e) {
    console.warn('[data] backend unreachable, using mock data:', e.message);
    dataSource = 'mock';
    groupCache = mockGroups();
  }
  return groupCache;
}

/** Build a scene satellite from a backend catalogue item (or anything with id/name/tle). */
export function toSceneSat(item, groupInfo) {
  const satrec = satellite.twoline2satrec(item.tle[0], item.tle[1]);
  return {
    id: item.id,
    name: item.name,
    group: groupInfo?.label ?? item.groups?.[0] ?? 'Other',
    groupId: groupInfo?.id ?? item.groups?.[0],
    color: groupInfo?.color ?? '#FFFFFF',
    orbitClass: item.orbitClass,
    tle: item.tle,
    satrec,
    periodMinutes: (2 * Math.PI) / satrec.no,   // satrec.no = mean motion in rad/min
  };
}

/**
 * Load satellites for the given backend group ids (default: DEFAULT_GROUPS).
 * A satellite in several groups appears once, with the first requested group's label and colour.
 */
export async function loadSatellites(groupIds) {
  const groups = await loadGroups();
  const wanted = groupIds && groupIds.length ? groupIds : DEFAULT_GROUPS;
  if (dataSource === 'mock') return mockSatellites(wanted);

  const byId = new Map();
  const catalogs = await Promise.all(wanted.map(g => api.catalog(g).catch(e => {
    console.warn(`[data] group ${g} failed:`, e.message);
    return { items: [] };
  })));
  wanted.forEach((g, i) => {
    const info = groups.find(x => x.id === g) || { id: g, label: g, color: '#FFFFFF' };
    const cap = MAX_PER_GROUP[g] ?? DEFAULT_MAX_PER_GROUP;
    for (const item of catalogs[i].items.slice(0, cap)) {
      if (!byId.has(item.id)) byId.set(item.id, toSceneSat(item, info));
    }
  });
  return [...byId.values()];
}

/** Fetch one satellite by NORAD id (e.g. a search hit that isn't loaded) as a scene satellite. */
export async function loadOne(id) {
  const d = await api.satellite(id);
  const s = d.satellite;
  const groups = await loadGroups();
  const info = groups.find(g => s.groups.includes(g.id));
  return toSceneSat({ id: s.noradId, name: s.name, groups: s.groups, orbitClass: s.orbitClass,
                      tle: [s.tleLine1, s.tleLine2] }, info);
}

const ZERO = { x: 0, y: 0, z: 0, altKm: 0, speedKmS: 0 };

/** Inertial scene position at `date`. Called for every satellite every frame, so keep it cheap. */
export function positionAt(sat, date) {
  if (sat._orbit) return mockPositionAt(sat, date);
  const pv = satellite.propagate(sat.satrec, date);
  const eci = pv && pv.position;
  if (!eci) return ZERO;                      // decayed / bad elements: hidden inside the Earth
  const gd = satellite.eciToGeodetic(eci, satellite.gstime(date));
  const v = pv.velocity;
  return {
    x: eci.x / EARTH_RADIUS_KM,
    y: eci.z / EARTH_RADIUS_KM,               // ECI z (spin axis) -> scene y (up)
    z: -eci.y / EARTH_RADIUS_KM,
    altKm: gd.height,
    speedKmS: v ? Math.hypot(v.x, v.y, v.z) : 0,
  };
}
