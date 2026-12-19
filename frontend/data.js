// data.js  —  FRIEND's file (data / propagation).  THIS IS A PLACEHOLDER.
// Replace the internals with real CelesTrak TLEs + satellite.js propagation,
// but keep the two exported function signatures exactly as below.
//
// Contract this file must expose:
//   loadSatellites(group?) -> Promise<[{ id, name, group, ...}]>
//   positionAt(sat, date)  -> { x, y, z, altKm, speedKmS }   // x,y,z in Earth radii
//
// So long as these two shapes hold, scene.js does not care how they're produced.

const EARTH_RADIUS_KM = 6371;
const MU = 398600;            // Earth's gravitational parameter (km^3/s^2) — for real periods
const DEG = Math.PI / 180;
const GROUPS = ['ISS', 'Starlink', 'GPS'];

// realistic altitude (km) and inclination (deg) per group
const SPEC = {
  ISS:      { alt: 420,   altJitter: 15,  inc: 51.6 },
  Starlink: { alt: 550,   altJitter: 40,  inc: 53.0 },
  GPS:      { alt: 20200, altJitter: 150, inc: 55.0 },
};

export async function loadSatellites(group) {
  const list = [];
  const n = group ? 60 : 200;
  for (let i = 0; i < n; i++) {
    const g = group || GROUPS[i % GROUPS.length];
    const s = SPEC[g];
    const altKm = s.alt + (Math.random() * 2 - 1) * s.altJitter;
    const a = EARTH_RADIUS_KM + altKm;                          // semi-major axis
    const periodMin = (2 * Math.PI * Math.sqrt(a ** 3 / MU)) / 60;   // Kepler's third law

    list.push({
      id: `${g}-${i}`,
      name: `${g} ${i}`,
      group: g,
      // mock orbital elements — NOT a real TLE; just enough to animate plausibly
      _orbit: {
        radius: a / EARTH_RADIUS_KM,
        inc: (s.inc + (Math.random() * 2 - 1) * 2) * DEG,   // inclination
        raan: Math.random() * Math.PI * 2,                  // ascending node — spreads orbits in 3D
        phase: Math.random() * Math.PI * 2,
        period: periodMin,
        altKm,
      },
    });
  }
  return list;
}

export function positionAt(sat, date) {
  const o = sat._orbit;
  const tMin = date.getTime() / 60000;
  const ang = o.phase + (tMin / o.period) * Math.PI * 2;

  // position in the orbital plane
  const px = o.radius * Math.cos(ang);
  const pz = o.radius * Math.sin(ang);

  // tilt by inclination (about X)
  const iy = pz * Math.sin(o.inc);
  const iz = pz * Math.cos(o.inc);

  // rotate the ascending node (about Y) so orbits don't all cross the same points
  const x = px * Math.cos(o.raan) - iz * Math.sin(o.raan);
  const z = px * Math.sin(o.raan) + iz * Math.cos(o.raan);
  const y = iy;

  const speedKmS = (2 * Math.PI * o.radius * EARTH_RADIUS_KM) / (o.period * 60);
  return { x, y, z, altKm: o.altKm, speedKmS };
}