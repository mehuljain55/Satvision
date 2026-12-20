// mock-data.js: offline fallback used by data.js when the backend can't be reached.
// Plausible fake orbits (circular, real altitudes/inclinations/periods), in the same inertial scene frame.

const EARTH_RADIUS_KM = 6371;
const MU = 398600;            // Earth's gravitational parameter (km^3/s^2)
const DEG = Math.PI / 180;

const SPEC = {
  stations: { label: 'Space Stations (demo)', color: '#FFD54F', alt: 420,   altJitter: 15,  inc: 51.6 },
  starlink: { label: 'Starlink (demo)',       color: '#4FC3F7', alt: 550,   altJitter: 40,  inc: 53.0 },
  'gps-ops':{ label: 'GPS (demo)',            color: '#81C784', alt: 20200, altJitter: 150, inc: 55.0 },
};

export function mockGroups() {
  return Object.entries(SPEC).map(([id, s]) => ({ id, label: s.label, color: s.color, count: 60, source: 'mock' }));
}

export function mockSatellites(groupIds) {
  const ids = (groupIds && groupIds.length ? groupIds : Object.keys(SPEC)).filter(g => SPEC[g]);
  const list = [];
  ids.forEach((g, gi) => {
    const s = SPEC[g];
    for (let i = 0; i < 60; i++) {
      const altKm = s.alt + (Math.random() * 2 - 1) * s.altJitter;
      const a = EARTH_RADIUS_KM + altKm;
      const periodMin = (2 * Math.PI * Math.sqrt(a ** 3 / MU)) / 60;   // Kepler's third law
      list.push({
        id: -(gi * 1000 + i + 1),            // negative ids: never collide with real NORAD ids
        name: `${s.label.replace(' (demo)', '')} ${i}`,
        group: s.label, groupId: g, color: s.color, mock: true,
        periodMinutes: periodMin,
        _orbit: {
          radius: a / EARTH_RADIUS_KM,
          inc: (s.inc + (Math.random() * 2 - 1) * 2) * DEG,
          raan: Math.random() * Math.PI * 2,
          phase: Math.random() * Math.PI * 2,
          period: periodMin,
          altKm,
        },
      });
    }
  });
  return list;
}

export function mockPositionAt(sat, date) {
  const o = sat._orbit;
  const ang = o.phase + (date.getTime() / 60000 / o.period) * Math.PI * 2;
  const px = o.radius * Math.cos(ang);
  const pz = o.radius * Math.sin(ang);
  const iy = pz * Math.sin(o.inc);
  const iz = pz * Math.cos(o.inc);
  const x = px * Math.cos(o.raan) - iz * Math.sin(o.raan);
  const z = px * Math.sin(o.raan) + iz * Math.cos(o.raan);
  const speedKmS = (2 * Math.PI * o.radius * EARTH_RADIUS_KM) / (o.period * 60);
  return { x, y: iy, z, altKm: o.altKm, speedKmS };
}
