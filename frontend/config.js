// config.js: one place for frontend settings.
//
// API base URL resolution, in order:
//   1. ?api=http://host:port/satvision in the page URL (handy for testing a remote backend)
//   2. same origin: when the page is served by the backend JAR at http://host:8081/satvision/
//   3. own domain served at / (e.g. https://satvision.godigital.systems): API on the same origin
//   4. local dev default: the backend on http://localhost:8081/satvision (frontend on any local port)

const params = new URLSearchParams(location.search);

function resolveApiBase() {
  if (params.get('api')) return params.get('api').replace(/\/+$/, '');
  const path = location.pathname;
  const idx = path.indexOf('/satvision');
  if (location.protocol.startsWith('http') && idx >= 0) {
    return location.origin + path.slice(0, idx) + '/satvision';
  }
  // 3. own (sub)domain, e.g. https://satvision.godigital.systems/ : nginx proxies /api and /actuator
  const local = ['localhost', '127.0.0.1', ''].includes(location.hostname);
  if (location.protocol.startsWith('http') && !local) return location.origin;
  return 'http://localhost:8081/satvision';
}

export const API_BASE = resolveApiBase();

// Groups shown on first load (backend group ids). Starlink is opt-in because it's ~10k satellites.
export const DEFAULT_GROUPS = ['stations', 'visual', 'gps-ops', 'weather'];

// Max satellites taken from one group (keeps the per-frame propagation smooth).
export const MAX_PER_GROUP = { starlink: 1500 };
export const DEFAULT_MAX_PER_GROUP = 3000;

// Simulation speed at start (1 = real time). The time controls change it at runtime.
export const DEFAULT_TIME_SCALE = 60;
