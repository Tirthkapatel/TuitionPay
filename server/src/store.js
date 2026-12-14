'use strict';
// Store abstraction: one JSON document holding the whole database.
// - Turso/libSQL when TURSO_DATABASE_URL + TURSO_AUTH_TOKEN are set
//   (document kept in a single-row `kv` table; fine for a single-tuition v1,
//   swap for normalised tables if it ever outgrows that).
// - Local JSON file data/db.json otherwise (dev + tests).
// - In-memory store for tests.
// The app code only uses load()/save(), so both paths behave identically.
const fs = require('fs');
const path = require('path');

function emptyDb() {
  return {
    users: [], students: [], payments: [],
    feeStructure: {}, // year -> [{std, suggestedFee, feeType}]
    settings: { upiId: '', holderName: '', language: 'en', darkMode: false, serverUrl: '' },
    controls: {
      announcement: '', maintenance: false, forceUpdate: false,
      minVersion: '1.0.0', latestVersion: '1.0.0', updateUrl: '',
      currentYear: '2026-27', gatewayUrl: '',
      // App-config (update prompt + maintenance screen), EN + GU.
      minSupportedVersion: '1.0.0', updateMessageGu: '', updateMessageEn: '',
      maintenanceMode: false, maintenanceMessageGu: '', maintenanceMessageEn: '',
      maintenanceEtaText: '',
    },
    receiptSeq: {}, // academic year -> last number issued
    resetTokens: [], // {userId, tokenHash, expiresAt} (hash only, never the token)
    support_messages: [], // contact messages from teachers
    support_tickets: [], // bug/crash/payment/suggestion/other tickets
    activity_logs: [], // per-user activity (credentials stripped on write)
    admin_notifications: [], // admin push history (honest send status)
    fcm_tokens: [], // {id,userId,token,platform,deviceModel,appVersion,createdAt,updatedAt} — never in API responses
    payment_orders: [], // TuitionPay auto-confirm orders (unique-paise QR)
    observer_events: [], // bank/UPI notification events from teacher phone
  };
}
function normalise(db) {
  const base = emptyDb();
  const out = { ...base, ...(db || {}) };
  out.settings = { ...base.settings, ...(db && db.settings) };
  out.controls = { ...base.controls, ...(db && db.controls) };
  // Keep legacy/new config aliases in sync for databases created earlier.
  if (!db || !db.controls || db.controls.maintenanceMode === undefined) {
    out.controls.maintenanceMode = Boolean(out.controls.maintenance);
  }
  if (!db || !db.controls || db.controls.minSupportedVersion === undefined) {
    out.controls.minSupportedVersion = out.controls.minVersion;
  }
  for (const k of ['users', 'students', 'payments', 'resetTokens',
    'support_messages', 'support_tickets', 'activity_logs', 'admin_notifications', 'payment_orders', 'observer_events', 'fcm_tokens']) {
    if (!Array.isArray(out[k])) out[k] = [];
  }
  return out;
}

function memoryStore(initial) {
  let db = normalise(initial ? JSON.parse(JSON.stringify(initial)) : null);
  return {
    kind: 'memory',
    async load() { return JSON.parse(JSON.stringify(db)); },
    async save(next) { db = JSON.parse(JSON.stringify(next)); },
  };
}

function fileStore(filePath) {
  const file = filePath || process.env.DB_FILE || path.join(__dirname, '..', 'data', 'db.json');
  return {
    kind: 'file',
    file,
    async load() {
      try { return normalise(JSON.parse(fs.readFileSync(file, 'utf8'))); }
      catch { return emptyDb(); }
    },
    async save(db) {
      fs.mkdirSync(path.dirname(file), { recursive: true });
      const tmp = file + '.tmp';
      fs.writeFileSync(tmp, JSON.stringify(db, null, 2));
      fs.renameSync(tmp, file); // atomic-ish replace
    },
  };
}

function cleanEnv(v) {
  // Tolerate pasted values with surrounding spaces or quotes.
  return String(v || '').trim().replace(/^["']|["']$/g, '').trim();
}

function normaliseTursoUrl(raw) {
  // Tolerate common paste mistakes: quotes, spaces/newlines inside,
  // trailing slash or path, https:// instead of libsql://, missing scheme.
  let u = cleanEnv(raw).replace(/\s+/g, '');
  if (!u) return u;
  if (!/^[a-z][a-z0-9+.-]*:\/\//i.test(u)) u = 'libsql://' + u;
  u = u.replace(/^https?:\/\//i, 'libsql://');
  try {
    const parsed = new URL(u);
    u = 'libsql://' + parsed.host; // drop any path/query pasted along
  } catch { /* keep as-is; client will surface the error */ }
  return u;
}

function normaliseToken(raw) {
  return cleanEnv(raw).replace(/\s+/g, '');
}

// Safe diagnostics for /api/health: shape only, never secret values.
function tursoDiagnostics() {
  const rawUrl = process.env.TURSO_DATABASE_URL || '';
  const rawToken = process.env.TURSO_AUTH_TOKEN || '';
  const url = normaliseTursoUrl(rawUrl);
  const token = normaliseToken(rawToken);
  let host = '';
  try { host = new URL(url).host; } catch { host = '(unparseable)'; }
  return {
    urlSet: Boolean(cleanEnv(rawUrl)),
    urlScheme: (cleanEnv(rawUrl).match(/^([a-z][a-z0-9+.-]*):\/\//i) || [])[1] || '(none)',
    urlHost: host, // database hostname is not a secret
    urlHadPath: /:\/\/[^/]+\/.+/.test(cleanEnv(rawUrl)),
    tokenSet: Boolean(token),
    tokenLength: token.length,
    tokenParts: token ? token.split('.').length : 0, // JWT = 3
    tokenHadSpaces: /\s/.test(String(rawToken).trim()),
  };
}

function tursoStore(rawUrl, rawToken) {
  const url = normaliseTursoUrl(rawUrl);
  const authToken = normaliseToken(rawToken);
  let clientPromise = null;
  async function client() {
    if (!clientPromise) {
      clientPromise = (async () => {
        let mod;
        try {
          // Static require of the pure-HTTP entry: Vercel's file tracing
          // follows require() but not a dynamic import(), and the HTTP
          // client needs no native binary or WebSocket in serverless.
          mod = require('@libsql/client/http');
        } catch (e) {
          throw new Error('@libsql/client is not installed: ' + (e && e.message));
        }
        const c = mod.createClient({ url, authToken });
        await c.execute("CREATE TABLE IF NOT EXISTS kv (k TEXT PRIMARY KEY, v TEXT NOT NULL)");
        return c;
      })().catch(e => { clientPromise = null; throw e; });
    }
    return clientPromise;
  }
  return {
    kind: 'turso',
    async load() {
      const c = await client();
      const rs = await c.execute({ sql: "SELECT v FROM kv WHERE k = 'db'", args: [] });
      if (!rs.rows.length) return emptyDb();
      return normalise(JSON.parse(rs.rows[0].v));
    },
    async save(db) {
      const c = await client();
      await c.execute({
        sql: "INSERT INTO kv (k, v) VALUES ('db', ?) ON CONFLICT(k) DO UPDATE SET v = excluded.v",
        args: [JSON.stringify(db)],
      });
    },
  };
}

function defaultStore() {
  const url = cleanEnv(process.env.TURSO_DATABASE_URL);
  const token = cleanEnv(process.env.TURSO_AUTH_TOKEN);
  if (url && token) return tursoStore(url, token);
  return fileStore();
}

module.exports = { emptyDb, normalise, memoryStore, fileStore, tursoStore, defaultStore, normaliseTursoUrl, normaliseToken, tursoDiagnostics };
