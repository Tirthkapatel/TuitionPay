'use strict';
// Your Tuition Classes — fees server API.
// Jay Swaminarayan. All user-facing messages are in English.
const crypto = require('crypto');
const net = require('net');
const tls = require('tls');
const { YEARS, isValidYear, isOldYear, todayStr, buildLedger, ledgerTotals, allocate, daysBetween, parseCsv, yearStart } = require('./domain');
const { hashPassword, verifyPassword, signToken, verifyToken, hashResetToken } = require('./auth');
const { defaultStore, tursoDiagnostics } = require('./store');
const { sendFcmV1, fcmConfigured } = require('./fcm');

const METHODS = ['cash', 'upi_qr', 'shree_hari_pay'];
const UPI_RE = /^[a-zA-Z0-9.\-_]{2,}@[a-zA-Z][a-zA-Z0-9]{1,}$/;
const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const VERSION_RE = /^\d+\.\d+(\.\d+)?$/;

// SINGLE ADMIN rule: exactly this email is admin, nobody else, ever.
// Role is always re-derived from the email (signup, login, every request),
// so a stored role can never grant admin to another account, and this
// account can never be demoted. Admin never sees passwords/PINs: hashes and
// FCM tokens are never included in any API response or backup.
const ADMIN_EMAIL = (process.env.ADMIN_EMAIL || 'admin@example.com').toLowerCase();
function roleForEmail(email) {
  return String(email || '').trim().toLowerCase() === ADMIN_EMAIL ? 'admin' : 'teacher';
}

const SUPPORT_CATEGORIES = ['bug', 'crash', 'payment', 'suggestion', 'other'];
const ACTIVITY_TYPES = ['app_open', 'app_close', 'login', 'student_added', 'student_deleted', 'fee_collected', 'batch_changed'];
const MAX_MESSAGE_LEN = 5000;
const MAX_SCREENSHOT_B64_LEN = 2800000; // ~2 MB decoded image

function id() { return crypto.randomUUID(); }
function num(v, fallback = 0) { const n = Number(v); return Number.isFinite(n) ? n : fallback; }
function publicUser(u) {
  return {
    id: u.id, name: u.name, email: u.email, phone: u.phone, role: roleForEmail(u.email),
    pinResetRequired: Boolean(u.pinResetRequired), createdAt: u.createdAt,
  };
}
function cleanStr(v, max = 200) { return String(v === undefined || v === null ? '' : v).trim().slice(0, max); }
function deviceFields(body) {
  return {
    deviceModel: cleanStr(body.deviceModel), osVersion: cleanStr(body.osVersion),
    appVersion: cleanStr(body.appVersion, 50),
  };
}
// Newest first; insertion order breaks ties (same-millisecond timestamps).
function newestFirst(arr) {
  return arr.map((x, i) => [x, i])
    .sort((a, b) => String(b[0].createdAt || b[0].sentAt || '').localeCompare(String(a[0].createdAt || a[0].sentAt || '')) || b[1] - a[1])
    .map(([x]) => x);
}
// Recursively strip anything that looks like a credential from client meta.
const CREDENTIAL_KEY_RE = /password|passwd|secret|token|credential|authorization|otp|(^|_)pin($|_)|^pin$/i;
function stripCredentials(value, depth = 0) {
  if (depth > 5 || value === null || typeof value !== 'object') {
    return typeof value === 'string' ? value.slice(0, 500) : value;
  }
  if (Array.isArray(value)) return value.slice(0, 50).map(v => stripCredentials(v, depth + 1));
  const out = {};
  for (const [k, v] of Object.entries(value).slice(0, 50)) {
    if (CREDENTIAL_KEY_RE.test(k)) continue;
    out[k] = stripCredentials(v, depth + 1);
  }
  return out;
}
function supportView(record, { withScreenshot = false } = {}) {
  const { screenshotBase64, ...rest } = record;
  return { ...rest, hasScreenshot: Boolean(screenshotBase64 || record.screenshotUrl),
    ...(withScreenshot && screenshotBase64 ? { screenshotBase64 } : {}) };
}
function publicConfig(c, currentYear) {
  return {
    greeting: 'Jay Swaminarayan', announcement: c.announcement || '',
    maintenance: Boolean(c.maintenance), maintenanceMode: Boolean(c.maintenanceMode),
    maintenanceMessageGu: c.maintenanceMessageGu || '', maintenanceMessageEn: c.maintenanceMessageEn || '',
    maintenanceEtaText: c.maintenanceEtaText || '',
    forceUpdate: Boolean(c.forceUpdate),
    minVersion: c.minVersion, minSupportedVersion: c.minSupportedVersion || c.minVersion,
    latestVersion: c.latestVersion,
    updateMessageGu: c.updateMessageGu || '', updateMessageEn: c.updateMessageEn || '',
    updateUrl: c.updateUrl || '', currentYear, years: YEARS,
  };
}

class HttpError extends Error {
  constructor(status, message, code) { super(message); this.status = status; this.code = code; }
}
function fail(status, message, code) { throw new HttpError(status, message, code); }
const ERROR_CODES = { 400: 'BAD_REQUEST', 401: 'UNAUTHORIZED', 403: 'FORBIDDEN', 404: 'NOT_FOUND',
  409: 'CONFLICT', 413: 'PAYLOAD_TOO_LARGE', 501: 'NOT_IMPLEMENTED', 500: 'INTERNAL_ERROR' };
// Every error response has exactly this shape; never a stack trace.
function errorBody(status, message, code) {
  return { error: { code: code || ERROR_CODES[status] || 'ERROR', message } };
}

// ---- email (password reset) via SMTP, only when configured ----
// Env: SMTP_HOST, SMTP_PORT (587 STARTTLS / 465 implicit TLS), SMTP_USER,
// SMTP_PASS, SMTP_FROM, optional APP_RESET_URL (link base; token appended).
// The reset token is sent only to the account's own email; never logged,
// never returned to the admin or any API caller.
function smtpConfigured(env) { return Boolean(env.SMTP_HOST && env.SMTP_FROM); }
async function sendResetEmail(env, toEmail, token) {
  const host = env.SMTP_HOST, port = Number(env.SMTP_PORT || 587);
  const secure = port === 465 || env.SMTP_SECURE === 'true';
  const resetUrl = env.APP_RESET_URL
    ? `${env.APP_RESET_URL}${env.APP_RESET_URL.includes('?') ? '&' : '?'}token=${encodeURIComponent(token)}` : '';
  const bodyText = [
    'Jay Swaminarayan,', '',
    'A password reset was requested for your Your Tuition Classes account.',
    resetUrl ? `Open this link within 1 hour to set a new password:\n${resetUrl}`
             : `Use this reset token in the app within 1 hour:\n${token}`,
    '', 'If you did not request this, you can ignore this email.',
  ].join('\r\n');
  const message = [
    `From: ${env.SMTP_FROM}`, `To: ${toEmail}`,
    'Subject: Your Tuition Classes - password reset',
    'Content-Type: text/plain; charset=utf-8', '', bodyText, '.',
  ].join('\r\n');

  let socket = secure
    ? tls.connect({ host, port, servername: host })
    : net.connect({ host, port });
  socket.setTimeout(10000);
  let buffer = '';
  const waiters = [];
  function onData(chunk) {
    buffer += chunk.toString('utf8');
    // A complete reply ends with "<code> " (space) on its last line.
    if (/^\d{3} [^\n]*\n$/m.test(buffer) || /\n\d{3} [^\n]*\n$/.test(buffer)) {
      const reply = buffer; buffer = '';
      const w = waiters.shift(); if (w) w.resolve(reply);
    }
  }
  function attach() { socket.on('data', onData); }
  attach();
  const reply = () => new Promise((resolve, reject) => {
    waiters.push({ resolve, reject });
    socket.once('error', reject);
    socket.once('timeout', () => reject(new Error('SMTP timeout')));
  });
  async function cmd(line, expect = /^[23]/) {
    if (line !== null) socket.write(line + '\r\n');
    const r = await reply();
    if (!expect.test(r)) throw new Error(`SMTP rejected a step (${r.slice(0, 3)}).`);
    return r;
  }
  try {
    await cmd(null); // greeting
    await cmd('EHLO shree-hari-tuition');
    if (!secure && env.SMTP_STARTTLS !== 'false') {
      await cmd('STARTTLS', /^220/);
      socket.removeListener('data', onData);
      socket = tls.connect({ socket, servername: host });
      socket.setTimeout(10000);
      buffer = ''; attach();
      await new Promise((resolve, reject) => { socket.once('secureConnect', resolve); socket.once('error', reject); });
      await cmd('EHLO shree-hari-tuition');
    }
    if (env.SMTP_USER && env.SMTP_PASS) {
      await cmd('AUTH LOGIN', /^334/);
      await cmd(Buffer.from(env.SMTP_USER).toString('base64'), /^334/);
      await cmd(Buffer.from(env.SMTP_PASS).toString('base64'), /^235/);
    }
    await cmd(`MAIL FROM:<${env.SMTP_FROM}>`);
    await cmd(`RCPT TO:<${toEmail}>`);
    await cmd('DATA', /^354/);
    await cmd(message);
    socket.write('QUIT\r\n');
  } finally { socket.destroy(); }
}

// ---- FCM push (HTTP v1, src/fcm.js), only when configured ----
// Env FIREBASE_SERVICE_ACCOUNT (service-account JSON string; secret, never
// logged or returned). Without it every push is a graceful no-op and admin
// notifications queue honestly as 'queued_no_fcm_config'. The old legacy
// server-key API (FCM_SERVER_KEY) was shut down by Google and is not used.

function createApp(options = {}) {
  const store = options.store || defaultStore();
  const now = options.now || (() => new Date());
  const env = options.env || process.env;
  const fetchImpl = options.fetchImpl || fetch;

  async function handler(req, res) {
    const send = (status, body, headers = {}) => {
      const text = typeof body === 'string' ? body : JSON.stringify(body);
      res.writeHead(status, {
        'Content-Type': headers['Content-Type'] || 'application/json; charset=utf-8',
        'Access-Control-Allow-Origin': '*',
        'Access-Control-Allow-Headers': 'Content-Type, Authorization, X-Observer-Secret',
        'Access-Control-Allow-Methods': 'GET, POST, PUT, DELETE, OPTIONS',
        ...headers,
      });
      res.end(text);
    };
    if (req.method === 'OPTIONS') return send(204, '');

    let url;
    try { url = new URL(req.url, 'http://localhost'); } catch { return send(400, errorBody(400, 'Bad URL.')); }
    const path = url.pathname.replace(/\/+$/, '') || '/';
    const query = Object.fromEntries(url.searchParams.entries());

    let body = {};
    if (['POST', 'PUT', 'PATCH'].includes(req.method)) {
      let raw;
      try { raw = await readBody(req); }
      catch (e) { return send(e.status || 400, errorBody(e.status || 400, e.message || 'Could not read request body.')); }
      if (raw) {
        try { body = JSON.parse(raw); } catch { return send(400, errorBody(400, 'Request body must be valid JSON.')); }
        if (!body || typeof body !== 'object' || Array.isArray(body)) {
          return send(400, errorBody(400, 'Request body must be a JSON object.'));
        }
      }
    }

    let db;
    try { db = await store.load(); }
    catch (e) {
      console.error('[shree-hari] storage load failed:', e && e.message);
      if (path === '/api/health' || path === '/') {
        // Diagnostic only: error class/message, never env values or tokens.
        const msg = String((e && e.message) || e).replace(/eyJ[A-Za-z0-9._-]+/g, '[token]').slice(0, 300);
        return send(200, { ok: false, app: 'Your Tuition Classes', storage: store.kind, storageError: msg, diag: store.kind === 'turso' ? tursoDiagnostics() : undefined });
      }
      return send(500, errorBody(500, 'Something went wrong on the server. Please try again.'));
    }
    const today = todayStr(now());
    const currentYear = db.controls.currentYear || '2026-27';
    let dirty = false;
    const markDirty = () => { dirty = true; };

    // ---- helpers bound to this request ----
    async function authUser() {
      const header = req.headers.authorization || '';
      const token = header.startsWith('Bearer ') ? header.slice(7) : '';
      const payload = verifyToken(token);
      if (!payload) fail(401, 'Please log in again.');
      const user = db.users.find(u => u.id === payload.sub);
      if (!user) fail(401, 'Please log in again.');
      // Session invalidation: force password reset / password change bumps
      // tokenVersion, which kills every previously issued token.
      if (Number(payload.tv || 0) !== Number(user.tokenVersion || 0)) fail(401, 'Please log in again.');
      // Self-heal: role always comes from the email, never from storage.
      const derived = roleForEmail(user.email);
      if (user.role !== derived) { user.role = derived; markDirty(); await store.save(db); }
      return user;
    }
    function requireAdmin(user) {
      if (user.email !== ADMIN_EMAIL || user.role !== 'admin') fail(403, 'Only an admin can do this.');
    }
    // ---- FCM helpers (tokens are secrets: never in any response) ----
    function tokensForUsers(users) {
      const ids = new Set(users.map(u => u.id));
      const tokens = db.fcm_tokens.filter(t => ids.has(t.userId)).map(t => t.token);
      // Legacy single-token field from before fcm_tokens existed.
      for (const u of users) if (u.fcmToken) tokens.push(u.fcmToken);
      return [...new Set(tokens.filter(Boolean))];
    }
    // Push to the given users. Never throws: missing Firebase config is a
    // no-op, send failures are reported in the result, dead tokens pruned.
    async function notifyUsers(users, title, bodyText, data = {}) {
      const tokens = tokensForUsers(users);
      const base = { configured: fcmConfigured(env), recipientUsers: users.length,
        recipientCount: tokens.length, success: 0, failure: 0 };
      if (!base.configured || !tokens.length) return base;
      try {
        const r = await sendFcmV1(env, fetchImpl, tokens, { title, body: bodyText, data });
        if (r.invalidTokens.length) {
          const dead = new Set(r.invalidTokens);
          db.fcm_tokens = db.fcm_tokens.filter(t => !dead.has(t.token));
          for (const u of db.users) if (dead.has(u.fcmToken)) delete u.fcmToken;
          markDirty(); await store.save(db);
        }
        return { ...base, success: r.success, failure: r.failure };
      } catch (e) {
        return { ...base, failure: tokens.length, error: cleanStr(e && e.message, 200) };
      }
    }
    const adminUsers = () => db.users.filter(u => u.email === ADMIN_EMAIL);
    // Maintenance / update pushes when admin config actually changes
    // (re-saving the same values never spams everyone again).
    async function notifyConfigChange(before, after) {
      const maintBefore = Boolean(before.maintenanceMode || before.maintenance);
      const maintAfter = Boolean(after.maintenanceMode || after.maintenance);
      if (!maintBefore && maintAfter) {
        return notifyUsers(db.users, 'TuitionPay maintenance',
          after.maintenanceMessageEn || 'The app is under maintenance for a short time. Please try again later.',
          { type: 'maintenance', route: 'home', channel: 'tuitionpay_updates' });
      }
      if (maintBefore && !maintAfter) {
        return notifyUsers(db.users, 'TuitionPay is back',
          'Maintenance is over. You can use the app again.',
          { type: 'maintenance_end', route: 'home', channel: 'tuitionpay_updates' });
      }
      const verChanged = ['latestVersion', 'minSupportedVersion', 'minVersion']
        .some(k => String(before[k] || '') !== String(after[k] || ''));
      if (verChanged && after.latestVersion) {
        return notifyUsers(db.users, 'TuitionPay update available',
          after.updateMessageEn || `Version ${after.latestVersion} is available. Please update the app.`,
          { type: 'update', route: 'home', channel: 'tuitionpay_updates', version: after.latestVersion });
      }
      return null;
    }
    function yearParam(value) {
      const y = value || currentYear;
      if (!isValidYear(y)) fail(400, `Academic year must be one of: ${YEARS.join(', ')}.`);
      return y;
    }
    function assertWritableYear(year) {
      if (isOldYear(year, currentYear)) {
        fail(403, `Academic year ${year} is archived and read-only. Changes are allowed only in ${currentYear} and later years.`);
      }
    }
    function studentPayments(student) {
      return db.payments.filter(p => p.studentId === student.id && p.year === student.year);
    }
    function ledgerFor(student) {
      const rows = buildLedger(student, studentPayments(student), today);
      return { rows, totals: ledgerTotals(rows, today) };
    }
    function studentView(student) {
      const { totals } = ledgerFor(student);
      return { ...student, pendingTotal: totals.pendingTotal, dueTillToday: totals.dueTillToday, paidTotal: totals.paidTotal };
    }
    function nextReceiptNo(year) {
      const n = (db.receiptSeq[year] || 0) + 1;
      db.receiptSeq[year] = n;
      return `SH-${yearStart(year)}-${String(n).padStart(4, '0')}`;
    }
    function recordPayment(student, amount, method, utr, allocations, note, clientId) {
      const payment = {
        id: id(), studentId: student.id, studentName: student.name, year: student.year,
        amount, method, utr: utr || '', allocations, note: note || '',
        // clientId = the phone's local payment id. Offline-queue retries send
        // the same clientId, so a retry can never double-collect (see collect).
        ...(clientId ? { clientId } : {}),
        receiptNo: nextReceiptNo(student.year), createdAt: now().toISOString(),
      };
      db.payments.push(payment);
      markDirty();
      return payment;
    }
    function validateStudentInput(input, base = {}) {
      const s = { ...base };
      if (input.name !== undefined) s.name = String(input.name).trim();
      if (!s.name) fail(400, 'Student name is required.');
      if (input.std !== undefined) s.std = num(input.std);
      if (!Number.isInteger(s.std) || s.std < 1 || s.std > 12) fail(400, 'Standard (std) must be between 1 and 12.');
      if (input.parentPhone !== undefined) s.parentPhone = String(input.parentPhone).replace(/[\s-]/g, '');
      s.parentPhone = s.parentPhone || '';
      if (s.parentPhone && !/^\+?\d{10,13}$/.test(s.parentPhone)) fail(400, 'Parent phone number looks invalid.');
      if (input.joiningDate !== undefined) s.joiningDate = String(input.joiningDate);
      if (!s.joiningDate) s.joiningDate = today;
      if (!/^\d{4}-\d{2}-\d{2}$/.test(s.joiningDate)) fail(400, 'Joining date must be YYYY-MM-DD.');
      if (input.feeAmount !== undefined) s.feeAmount = num(input.feeAmount, NaN);
      if (!Number.isFinite(s.feeAmount) || s.feeAmount < 0) fail(400, 'Fee amount is required and must be 0 or more. The teacher sets the fee; it is never fixed by the app.');
      if (input.feeType !== undefined) s.feeType = String(input.feeType);
      s.feeType = s.feeType || 'monthly';
      if (!['monthly', 'yearly'].includes(s.feeType)) fail(400, 'Fee type must be monthly or yearly.');
      if (input.dueDay !== undefined) s.dueDay = num(input.dueDay);
      s.dueDay = s.dueDay || 5;
      if (!Number.isInteger(s.dueDay) || s.dueDay < 1 || s.dueDay > 28) fail(400, 'Due day must be between 1 and 28.');
      if (input.discount !== undefined) s.discount = num(input.discount);
      s.discount = s.discount || 0;
      if (s.discount < 0) fail(400, 'Discount cannot be negative.');
      if (input.openingBalance !== undefined) s.openingBalance = num(input.openingBalance);
      s.openingBalance = s.openingBalance || 0;
      if (s.openingBalance < 0) fail(400, 'Opening balance cannot be negative.');
      if (input.batchTime !== undefined) s.batchTime = String(input.batchTime);
      s.batchTime = s.batchTime || '';
      if (input.active !== undefined) s.active = Boolean(input.active);
      if (s.active === undefined) s.active = true;
      return s;
    }

    try {
      const route = `${req.method} ${path}`;
      const studentMatch = path.match(/^\/api\/students\/([^/]+)$/);
      const ledgerMatch = path.match(/^\/api\/students\/([^/]+)\/ledger$/);
      const roleMatch = path.match(/^\/api\/admin\/users\/([^/]+)\/role$/);
      const adminSupportMatch = path.match(/^\/api\/admin\/support\/([^/]+)\/([^/]+)(\/(resolve|reply))?$/);
      const adminActivityUserMatch = path.match(/^\/api\/admin\/activity\/users\/([^/]+)$/);
      const forceResetMatch = path.match(/^\/api\/admin\/users\/([^/]+)\/(force-password-reset|force-pin-reset)$/);

      // ---------- public ----------
      if (route === 'GET /api/health' || route === 'GET /') {
        return send(200, { ok: true, app: 'Your Tuition Classes', greeting: 'Jay Swaminarayan', storage: store.kind, currentYear, pushConfigured: fcmConfigured(env) });
      }
      if (route === 'GET /api/app-config') {
        return send(200, publicConfig(db.controls, currentYear));
      }


      // ---------- TuitionPay auto-confirm observer (own gateway) ----------
      // Teacher phone NotificationListener posts bank/UPI notification text.
      // Shared secret header; exact unique-paise amount matches a pending
      // order. No YouPI/third-party code. UTR dedupe = idempotent.
      if (route === 'POST /api/gateway/observer') {
        const secret = env.GATEWAY_OBSERVER_SECRET || '';
        const given = String(req.headers['x-observer-secret'] || '');
        if (!secret) fail(503, 'Gateway observer is not configured on the server.');
        const a = Buffer.from(given), b = Buffer.from(secret);
        if (a.length !== b.length || !crypto.timingSafeEqual(a, b)) fail(401, 'Invalid observer secret.');
        const rawText = cleanStr(body.rawText || body.text || '', 1000);
        let amountPaise = Math.round(num(body.amountPaise, NaN));
        if (!Number.isFinite(amountPaise) || amountPaise <= 0) {
          const m = rawText.match(/(?:₹|Rs\.?|INR)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)/i);
          if (m) amountPaise = Math.round(parseFloat(m[1].replace(/,/g, '')) * 100);
        }
        let utr = cleanStr(body.utr || '', 40).replace(/[^A-Za-z0-9]/g, '');
        if (!utr) { const um = rawText.match(/\b\d{12}\b/); if (um) utr = um[0]; }
        if (!Number.isFinite(amountPaise) || amountPaise <= 0) fail(400, 'Could not read payment amount.');
        const nowMs = now().getTime();
        // Idempotent: same UTR already recorded -> report, never double-collect.
        if (utr && db.payments.some(p => p.utr === utr)) {
          return send(200, { ok: true, matched: true, duplicate: true, utr });
        }
        const order = db.payment_orders
          .filter(o => o.status === 'pending' && o.amountPaise === amountPaise &&
            new Date(o.expiresAt).getTime() >= nowMs)
          .sort((x, y) => x.createdAt.localeCompare(y.createdAt))[0];
        const event = { id: id(), amountPaise, utr, sender: cleanStr(body.sender, 200),
          source: cleanStr(body.source, 100), rawText, matchedOrderId: order ? order.id : '',
          createdAt: now().toISOString() };
        db.observer_events.push(event);
        if (!order) { markDirty(); await store.save(db);
          return send(200, { ok: true, matched: false, amountPaise, utr }); }
        const student = db.students.find(s => s.id === order.studentId);
        if (!student) fail(404, 'Student for this order was not found.');
        const { rows } = ledgerFor(student);
        let allocations;
        try { allocations = allocate(rows, order.amount); }
        catch (e) { if (e.code === 'OVERPAY') fail(400, e.message); throw e; }
        const payment = recordPayment(student, order.amount, 'shree_hari_pay', utr,
          allocations, `Auto-confirm ${order.code}`, order.id);
        order.status = 'paid'; order.paidAt = now().toISOString();
        order.utr = utr; order.paymentId = payment.id; order.receiptNo = payment.receiptNo;
        markDirty(); await store.save(db);
        return send(200, { ok: true, matched: true, orderId: order.id, code: order.code,
          receiptNo: payment.receiptNo, studentName: student.name, amount: order.amount });
      }

      // ---------- auth ----------
      if (route === 'POST /api/auth/signup') {
        const name = String(body.name || '').trim();
        const email = String(body.email || '').trim().toLowerCase();
        const phone = String(body.phone || '').replace(/[\s-]/g, '');
        const password = String(body.password || '');
        if (!name) fail(400, 'Name is required.');
        if (!EMAIL_RE.test(email)) fail(400, 'A valid email is required.');
        if (!/^\+?\d{10,13}$/.test(phone)) fail(400, 'A valid phone number is required.');
        if (password.length < 6) fail(400, 'Password must be at least 6 characters.');
        if (db.users.some(u => u.email === email)) fail(409, 'This email is already registered. Please log in.');
        if (db.users.some(u => u.phone === phone)) fail(409, 'This phone number is already registered. Please log in.');
        // Single admin: only ADMIN_EMAIL is admin; everyone else is a
        // teacher, regardless of signup order. Nobody can be promoted.
        const user = {
          id: id(), name, email, phone, passwordHash: hashPassword(password),
          role: roleForEmail(email), pinResetRequired: false, tokenVersion: 0,
          createdAt: now().toISOString(),
        };
        db.users.push(user); markDirty();
        await store.save(db);
        return send(201, { token: signToken(user), user: publicUser(user), greeting: 'Jay Swaminarayan' });
      }
      if (route === 'POST /api/auth/login') {
        const identifier = String(body.identifier || body.email || body.phone || '').trim().toLowerCase();
        const user = db.users.find(u => u.email === identifier || u.phone === identifier.replace(/[\s-]/g, ''));
        if (!user || !verifyPassword(body.password || '', user.passwordHash)) {
          fail(401, 'Email/phone or password is incorrect.');
        }
        const derived = roleForEmail(user.email);
        if (user.role !== derived) { user.role = derived; markDirty(); await store.save(db); }
        return send(200, { token: signToken(user), user: publicUser(user), greeting: 'Jay Swaminarayan' });
      }
      if (route === 'POST /api/auth/forgot') {
        const email = String(body.email || '').trim().toLowerCase();
        const user = db.users.find(u => u.email === email);
        let devToken;
        if (user) {
          const token = crypto.randomBytes(24).toString('hex');
          db.resetTokens = db.resetTokens.filter(t => t.userId !== user.id);
          db.resetTokens.push({ userId: user.id, tokenHash: hashResetToken(token), expiresAt: Date.now() + 3600 * 1000 });
          markDirty(); await store.save(db);
          if (env.NODE_ENV !== 'production') devToken = token;
          if (smtpConfigured(env)) {
            try { await sendResetEmail(env, user.email, token); }
            catch (e) { console.error('[shree-hari] reset email failed:', e && e.message); }
          }
        }
        return send(200, { ok: true, message: 'If this email is registered, a password reset token has been created.', ...(devToken ? { devToken } : {}) });
      }
      if (route === 'POST /api/auth/reset') {
        const tokenHash = hashResetToken(body.token || '');
        const entry = db.resetTokens.find(t => t.tokenHash === tokenHash && t.expiresAt > Date.now());
        if (!entry) fail(400, 'Reset token is invalid or expired. Please request a new one.');
        if (String(body.newPassword || '').length < 6) fail(400, 'Password must be at least 6 characters.');
        const user = db.users.find(u => u.id === entry.userId);
        if (!user) fail(400, 'Reset token is invalid or expired. Please request a new one.');
        user.passwordHash = hashPassword(body.newPassword);
        user.tokenVersion = Number(user.tokenVersion || 0) + 1; // kill old sessions
        db.resetTokens = db.resetTokens.filter(t => t.userId !== user.id);
        markDirty(); await store.save(db);
        return send(200, { ok: true, message: 'Password updated. Please log in.' });
      }

      // Everything below needs login.
      const user = await authUser();

      if (route === 'GET /api/me' || route === 'GET /api/users/me') {
        return send(200, { user: publicUser(user), greeting: 'Jay Swaminarayan' });
      }
      if (route === 'POST /api/fcm/register' || route === 'POST /api/users/me/fcm-token') {
        const token = cleanStr(body.token, 4096);
        if (!token) fail(400, 'FCM token is required.');
        const ts = now().toISOString();
        // One row per device token; re-registering (or a different user
        // logging in on the same phone) moves the token to this user.
        let row = db.fcm_tokens.find(t => t.token === token);
        if (!row) { row = { id: id(), token, createdAt: ts }; db.fcm_tokens.push(row); }
        row.userId = user.id;
        row.platform = cleanStr(body.platform, 30) || 'android';
        row.deviceModel = cleanStr(body.deviceModel, 200);
        row.appVersion = cleanStr(body.appVersion, 50);
        row.updatedAt = ts;
        user.fcmToken = token; // legacy mirror
        user.fcmTokenUpdatedAt = ts;
        markDirty(); await store.save(db);
        // The token itself is never echoed back.
        return send(200, { ok: true, tokenUpdatedAt: ts, pushConfigured: fcmConfigured(env) });
      }
      if (route === 'POST /api/fcm/unregister') {
        const token = cleanStr(body.token, 4096);
        if (token) {
          db.fcm_tokens = db.fcm_tokens.filter(t => !(t.token === token && t.userId === user.id));
          if (user.fcmToken === token) delete user.fcmToken;
          markDirty(); await store.save(db);
        }
        return send(200, { ok: true });
      }
      if (route === 'POST /api/users/me/pin-reset-done') {
        user.pinResetRequired = false;
        markDirty(); await store.save(db);
        return send(200, { ok: true, user: publicUser(user) });
      }

      // ---------- support (contact messages + bug tickets) ----------
      if (route === 'POST /api/support/messages') {
        const message = cleanStr(body.message, MAX_MESSAGE_LEN);
        if (!message) fail(400, 'Message is required.');
        const clientId = cleanStr(body.clientId, 100);
        if (clientId) {
          const existing = db.support_messages.find(r => r.userId === user.id && r.clientId === clientId);
          if (existing) return send(200, { ok: true, deduplicated: true, message: supportView(existing) });
        }
        const record = {
          id: id(), userId: user.id, userName: user.name, email: user.email,
          ...(clientId ? { clientId } : {}),
          ...deviceFields(body), message, createdAt: now().toISOString(),
          type: 'contact', status: 'open',
        };
        db.support_messages.push(record); markDirty(); await store.save(db);
        if (user.email !== ADMIN_EMAIL) {
          await notifyUsers(adminUsers(), 'New support message',
            `${user.name}: ${message.slice(0, 140)}`,
            { type: 'support', route: 'adminTickets', channel: 'tuitionpay_admin' });
        }
        return send(201, { ok: true, message: supportView(record) });
      }
      if (route === 'POST /api/support/tickets') {
        const category = cleanStr(body.category, 30).toLowerCase();
        if (!SUPPORT_CATEGORIES.includes(category)) {
          fail(400, `Category must be one of: ${SUPPORT_CATEGORIES.join(', ')}.`);
        }
        const description = cleanStr(body.description, MAX_MESSAGE_LEN);
        if (!description) fail(400, 'Description is required.');
        let screenshotBase64 = '';
        if (body.screenshotBase64) {
          screenshotBase64 = String(body.screenshotBase64).replace(/^data:[^;]+;base64,/, '').trim();
          if (screenshotBase64.length > MAX_SCREENSHOT_B64_LEN) {
            fail(413, 'Screenshot is too large. Please attach an image under 2 MB.');
          }
          if (!/^[A-Za-z0-9+/=\s]+$/.test(screenshotBase64)) fail(400, 'Screenshot data is not valid base64.');
        }
        let screenshotUrl = '';
        if (body.screenshotUrl) {
          screenshotUrl = cleanStr(body.screenshotUrl, 2048);
          let parsed; try { parsed = new URL(screenshotUrl); } catch { fail(400, 'Screenshot URL is invalid.'); }
          if (!['http:', 'https:'].includes(parsed.protocol)) fail(400, 'Screenshot URL must start with http:// or https://.');
        }
        const clientId = cleanStr(body.clientId, 100);
        if (clientId) {
          const existing = db.support_tickets.find(r => r.userId === user.id && r.clientId === clientId);
          if (existing) return send(200, { ok: true, deduplicated: true, ticket: supportView(existing) });
        }
        const record = {
          id: id(), userId: user.id, userName: user.name, email: user.email,
          ...(clientId ? { clientId } : {}),
          ...deviceFields(body), category, description,
          ...(screenshotBase64 ? { screenshotBase64 } : {}),
          ...(screenshotUrl ? { screenshotUrl } : {}),
          createdAt: now().toISOString(), type: 'ticket', status: 'open',
        };
        db.support_tickets.push(record); markDirty(); await store.save(db);
        if (user.email !== ADMIN_EMAIL) {
          await notifyUsers(adminUsers(), `New report (${category})`,
            `${user.name}: ${description.slice(0, 140)}`,
            { type: 'support', route: 'adminTickets', channel: 'tuitionpay_admin' });
        }
        return send(201, { ok: true, ticket: supportView(record) });
      }
      if (route === 'GET /api/admin/support') {
        requireAdmin(user);
        const status = query.status ? cleanStr(query.status, 20).toLowerCase() : '';
        if (status && !['open', 'resolved'].includes(status)) fail(400, 'Status filter must be open or resolved.');
        const pick = arr => newestFirst(arr.filter(r => !status || r.status === status)).map(r => supportView(r));
        const messages = pick(db.support_messages);
        const tickets = pick(db.support_tickets);
        const items = newestFirst([
          ...messages.map(m => ({ ...m, kind: 'messages' })),
          ...tickets.map(t => ({ ...t, kind: 'tickets' })),
        ]);
        return send(200, { messages, tickets, items });
      }
      if (adminSupportMatch && (req.method === 'GET' || req.method === 'POST')) {
        requireAdmin(user);
        const kindRaw = adminSupportMatch[1].toLowerCase();
        const kind = { message: 'messages', messages: 'messages', ticket: 'tickets', tickets: 'tickets' }[kindRaw];
        if (!kind) fail(404, 'Support kind must be messages or tickets.');
        const record = db[`support_${kind}`].find(r => r.id === adminSupportMatch[2]);
        if (!record) fail(404, 'Support item not found.');
        if (req.method === 'POST') {
          const action = adminSupportMatch[4];
          if (action === 'reply') {
            const message = cleanStr(body.message, 2000);
            if (!message) fail(400, 'Reply message is required.');
            const reply = { message, by: user.email, at: now().toISOString() };
            record.replies = Array.isArray(record.replies) ? record.replies : [];
            record.replies.push(reply);
            record.reply = message; record.repliedAt = reply.at; record.repliedBy = user.email;
            markDirty(); await store.save(db);
            const target = db.users.filter(u => u.id === record.userId);
            const push = await notifyUsers(target, 'Reply from TuitionPay support',
              message.slice(0, 180),
              { type: 'support_reply', route: 'contactDeveloper', channel: 'tuitionpay_support' });
            return send(200, { ok: true, item: supportView(record), push });
          }
          if (action !== 'resolve') fail(404, 'This API route does not exist.');
          record.status = 'resolved';
          record.resolvedAt = now().toISOString();
          record.resolvedBy = user.email;
          markDirty(); await store.save(db);
          return send(200, { ok: true, item: supportView(record) });
        }
        if (adminSupportMatch[3]) fail(404, 'This API route does not exist.');
        return send(200, { item: supportView(record, { withScreenshot: true }) });
      }

      // ---------- activity ----------
      if (route === 'POST /api/activity/events') {
        const type = cleanStr(body.type, 40).toLowerCase();
        if (!ACTIVITY_TYPES.includes(type)) fail(400, `Activity type must be one of: ${ACTIVITY_TYPES.join(', ')}.`);
        if (body.meta !== undefined && (typeof body.meta !== 'object' || body.meta === null || Array.isArray(body.meta))) {
          fail(400, 'meta must be an object.');
        }
        const clientId = cleanStr(body.clientId, 100);
        if (clientId) {
          const existing = db.activity_logs.find(r => r.userId === user.id && r.clientId === clientId);
          if (existing) return send(200, { ok: true, deduplicated: true, event: existing });
        }
        const record = {
          id: id(), userId: user.id, type,
          ...(clientId ? { clientId } : {}),
          description: cleanStr(body.description, 500),
          meta: stripCredentials(body.meta || {}),
          ...deviceFields(body), timestamp: now().toISOString(), createdAt: now().toISOString(),
        };
        db.activity_logs.push(record); markDirty(); await store.save(db);
        return send(201, { ok: true, event: record });
      }
      if (route === 'GET /api/admin/activity/users') {
        requireAdmin(user);
        const users = db.users.map(u => {
          const logs = newestFirst(db.activity_logs.filter(l => l.userId === u.id));
          const last = logs[0];
          return {
            id: u.id, name: u.name, email: u.email, role: roleForEmail(u.email),
            lastSeen: last ? last.timestamp : null,
            lastDevice: last ? last.deviceModel : '',
            lastOsVersion: last ? last.osVersion : '', lastAppVersion: last ? last.appVersion : '',
            totalLogins: logs.filter(l => l.type === 'login').length,
            totalEvents: logs.length,
          };
        });
        users.sort((a, b) => String(b.lastSeen || '').localeCompare(String(a.lastSeen || '')));
        return send(200, { users });
      }
      if (adminActivityUserMatch && req.method === 'GET') {
        requireAdmin(user);
        const target = db.users.find(u => u.id === adminActivityUserMatch[1]);
        if (!target) fail(404, 'User not found.');
        const events = newestFirst(db.activity_logs.filter(l => l.userId === target.id));
        return send(200, { user: publicUser(target), events });
      }

      // ---------- admin notifications (FCM v1) ----------
      if (route === 'POST /api/admin/notifications') {
        requireAdmin(user);
        const title = cleanStr(body.title, 200);
        const bodyText = cleanStr(body.body, 2000);
        if (!title) fail(400, 'Notification title is required.');
        if (!bodyText) fail(400, 'Notification body is required.');
        // App sends target 'all' or 'specific' + targetEmail; user id and
        // bare email are accepted too.
        const target = cleanStr(body.target, 200) || 'all';
        const targetEmail = cleanStr(body.targetEmail, 200).toLowerCase();
        let recipients;
        if (target === 'all') recipients = db.users;
        else {
          const key = (target === 'specific' ? targetEmail : target).toLowerCase();
          const targetUser = db.users.find(u => u.id === target || u.email === key);
          if (!targetUser) fail(404, 'Target user not found. Use target "all", "specific" with targetEmail, or a user id.');
          recipients = [targetUser];
        }
        const record = {
          id: id(), title, body: bodyText, target,
          ...(targetEmail ? { targetEmail } : {}),
          sentAt: now().toISOString(), createdAt: now().toISOString(),
          sentBy: user.id, sentByEmail: user.email,
          recipientUsers: recipients.length, recipientCount: 0,
          status: 'queued_no_fcm_config',
        };
        const push = await notifyUsers(recipients, title, bodyText,
          { type: 'admin', route: cleanStr(body.route, 50) || 'home', channel: 'tuitionpay_general' });
        record.recipientCount = push.recipientCount;
        record.fcmResult = { success: push.success, failure: push.failure };
        if (!push.configured) record.status = 'queued_no_fcm_config';
        else if (!push.recipientCount) record.status = 'no_recipients';
        else record.status = push.success > 0 ? 'sent' : 'failed';
        if (push.error) record.error = push.error;
        db.admin_notifications.push(record); markDirty(); await store.save(db);
        return send(201, { ok: true, notification: record });
      }
      if (route === 'GET /api/admin/notifications') {
        requireAdmin(user);
        return send(200, { notifications: newestFirst(db.admin_notifications) });
      }

      // ---------- admin app config ----------
      if (route === 'POST /api/admin/app-config') {
        requireAdmin(user);
        const c = { ...db.controls };
        for (const k of ['latestVersion', 'minSupportedVersion']) {
          if (body[k] !== undefined) {
            const v = cleanStr(body[k], 30);
            if (!VERSION_RE.test(v)) fail(400, `${k} must be a version like 1.2.0.`);
            c[k] = v;
          }
        }
        if (c.minSupportedVersion) c.minVersion = c.minSupportedVersion;
        for (const k of ['updateMessageGu', 'updateMessageEn', 'maintenanceMessageGu', 'maintenanceMessageEn', 'maintenanceEtaText']) {
          if (body[k] !== undefined) c[k] = cleanStr(body[k], 1000);
        }
        if (body.updateUrl !== undefined) {
          const v = cleanStr(body.updateUrl, 2048);
          if (v) {
            let parsed; try { parsed = new URL(v); } catch { fail(400, 'updateUrl is invalid.'); }
            if (!['http:', 'https:'].includes(parsed.protocol)) fail(400, 'updateUrl must start with http:// or https://.');
          }
          c.updateUrl = v;
        }
        if (body.maintenanceMode !== undefined) {
          if (typeof body.maintenanceMode !== 'boolean') fail(400, 'maintenanceMode must be true or false.');
          c.maintenanceMode = body.maintenanceMode;
          c.maintenance = body.maintenanceMode;
        }
        const beforeCfg = { ...db.controls };
        db.controls = c; markDirty(); await store.save(db);
        const push = await notifyConfigChange(beforeCfg, db.controls);
        return send(200, { ok: true, ...publicConfig(db.controls, db.controls.currentYear || currentYear),
          ...(push ? { push } : {}) });
      }

      // ---------- force resets (admin; never reveals any credential) ----------
      if (forceResetMatch && req.method === 'POST') {
        requireAdmin(user);
        const targetKey = decodeURIComponent(forceResetMatch[1]).toLowerCase();
        const target = db.users.find(u => u.id === forceResetMatch[1] || u.email === targetKey);
        if (!target) fail(404, 'User not found.');
        if (forceResetMatch[2] === 'force-pin-reset') {
          // PIN lives only on the user's phone; the client clears it and
          // asks for a new one when it sees pinResetRequired. The server
          // never knows or stores the PIN itself.
          target.pinResetRequired = true;
          markDirty(); await store.save(db);
          return send(200, { ok: true, user: publicUser(target) });
        }
        const token = crypto.randomBytes(24).toString('hex');
        db.resetTokens = db.resetTokens.filter(t => t.userId !== target.id);
        db.resetTokens.push({ userId: target.id, tokenHash: hashResetToken(token), expiresAt: Date.now() + 3600 * 1000 });
        target.tokenVersion = Number(target.tokenVersion || 0) + 1; // invalidate sessions
        markDirty(); await store.save(db);
        let emailHook = 'not_configured';
        if (smtpConfigured(env)) {
          try { await sendResetEmail(env, target.email, token); emailHook = 'sent'; }
          catch (e) {
            console.error('[shree-hari] force-reset email failed:', e && e.message);
            emailHook = 'failed';
          }
        }
        // Token/password are never returned here.
        return send(200, { ok: true, emailHook, user: publicUser(target) });
      }

      // ---------- dashboard / pending / reports ----------
      if (route === 'GET /api/dashboard') {
        const year = yearParam(query.year);
        const students = db.students.filter(s => s.year === year && s.active);
        let pendingTotal = 0, dueTillToday = 0, paidTotal = 0;
        const pendingList = [];
        for (const s of students) {
          const { rows, totals } = ledgerFor(s);
          pendingTotal += totals.pendingTotal;
          dueTillToday += totals.dueTillToday;
          paidTotal += totals.paidTotal;
          if (totals.pendingTotal > 0) {
            pendingList.push({ studentId: s.id, name: s.name, std: s.std, parentPhone: s.parentPhone, pendingTotal: totals.pendingTotal, overdueDays: overdueDays(rows, today) });
          }
        }
        pendingList.sort((a, b) => b.overdueDays - a.overdueDays || b.pendingTotal - a.pendingTotal);
        const monthPrefix = today.slice(0, 7);
        let collectedToday = 0, collectedMonth = 0, onlineToday = 0;
        for (const p of db.payments.filter(p => p.year === year)) {
          const day = todayStr(new Date(p.createdAt));
          if (day === today) { collectedToday += p.amount; if (p.method !== 'cash') onlineToday += p.amount; }
          if (day.slice(0, 7) === monthPrefix) collectedMonth += p.amount;
        }
        return send(200, {
          year, greeting: 'Jay Swaminarayan', students: students.length,
          collectedToday, collectedMonth, pendingTotal, dueTillToday, paidTotal, onlineToday,
          pendingList: pendingList.slice(0, 20),
        });
      }
      if (route === 'GET /api/pending') {
        const year = yearParam(query.year);
        const list = [];
        for (const s of db.students.filter(s => s.year === year && s.active)) {
          const { rows, totals } = ledgerFor(s);
          if (totals.pendingTotal <= 0) continue;
          const oldest = rows.filter(r => r.pending > 0 && r.dueDate <= today).sort((a, b) => a.dueDate < b.dueDate ? -1 : 1)[0];
          list.push({
            studentId: s.id, name: s.name, std: s.std, parentPhone: s.parentPhone, batchTime: s.batchTime,
            pendingTotal: totals.pendingTotal, dueTillToday: totals.dueTillToday, paidTotal: totals.paidTotal,
            oldestDueDate: oldest ? oldest.dueDate : null, overdueDays: overdueDays(rows, today),
          });
        }
        list.sort((a, b) => b.overdueDays - a.overdueDays || b.pendingTotal - a.pendingTotal);
        return send(200, { year, pending: list, pendingTotal: list.reduce((s, x) => s + x.pendingTotal, 0) });
      }
      if (route === 'GET /api/reports') {
        const year = yearParam(query.year);
        const students = db.students.filter(s => s.year === year && s.active);
        const byMonthMap = {};
        for (const p of db.payments.filter(p => p.year === year)) {
          const month = todayStr(new Date(p.createdAt)).slice(0, 7);
          byMonthMap[month] = (byMonthMap[month] || 0) + p.amount;
        }
        const byMonth = Object.entries(byMonthMap).sort().map(([month, collected]) => ({ month, collected }));
        const byClassMap = {};
        let dueTillToday = 0, paidTotal = 0, pendingTotal = 0;
        for (const s of students) {
          const { totals } = ledgerFor(s);
          const c = byClassMap[s.std] || (byClassMap[s.std] = { std: s.std, students: 0, dueTillToday: 0, paidTotal: 0, pendingTotal: 0 });
          c.students++; c.dueTillToday += totals.dueTillToday; c.paidTotal += totals.paidTotal; c.pendingTotal += totals.pendingTotal;
          dueTillToday += totals.dueTillToday; paidTotal += totals.paidTotal; pendingTotal += totals.pendingTotal;
        }
        const byClass = Object.values(byClassMap).sort((a, b) => a.std - b.std);
        const collectedTotal = db.payments.filter(p => p.year === year).reduce((s, p) => s + p.amount, 0);
        return send(200, {
          year, byMonth, byClass,
          totals: { students: students.length, dueTillToday, paidTotal, pendingTotal, collectedTotal },
          percentCollected: dueTillToday > 0 ? Math.round((paidTotal / dueTillToday) * 10000) / 100 : 100,
        });
      }

      // ---------- students ----------
      if (route === 'GET /api/students') {
        const year = yearParam(query.year);
        let list = db.students.filter(s => s.year === year);
        const status = query.status || 'active';
        if (status === 'active') list = list.filter(s => s.active);
        else if (status === 'inactive') list = list.filter(s => !s.active);
        else if (status !== 'all') list = list.filter(s => s.active);
        let views = list.map(studentView);
        if (status === 'pending') views = views.filter(v => v.pendingTotal > 0);
        if (status === 'paid') views = views.filter(v => v.pendingTotal === 0);
        if (query.q) {
          const q = query.q.toLowerCase();
          views = views.filter(v => v.name.toLowerCase().includes(q) || (v.parentPhone || '').includes(q));
        }
        views.sort((a, b) => a.std - b.std || a.name.localeCompare(b.name));
        return send(200, { year, students: views });
      }
      if (route === 'POST /api/students') {
        const year = yearParam(body.year);
        const clientId = cleanStr(body.clientId, 100);
        if (clientId) {
          const existing = db.students.find(x => x.clientId === clientId);
          if (existing) return send(200, { student: studentView(existing), deduplicated: true });
        }
        assertWritableYear(year);
        const student = { id: id(), year, ...(clientId ? { clientId } : {}),
          ...validateStudentInput(body), createdAt: now().toISOString() };
        db.students.push(student); markDirty(); await store.save(db);
        return send(201, { student: studentView(student) });
      }
      if (ledgerMatch && req.method === 'GET') {
        const student = db.students.find(s => s.id === ledgerMatch[1]);
        if (!student) fail(404, 'Student not found.');
        if (query.year && query.year !== student.year) fail(400, `This student belongs to ${student.year}, not ${query.year}.`);
        const { rows, totals } = ledgerFor(student);
        return send(200, {
          student: studentView(student), year: student.year, today, rows, totals,
          formula: 'Pending = Due till today - Paid',
          payments: studentPayments(student).sort((a, b) => b.createdAt.localeCompare(a.createdAt)),
        });
      }
      if (studentMatch && req.method === 'GET') {
        const student = db.students.find(s => s.id === studentMatch[1]);
        if (!student) fail(404, 'Student not found.');
        return send(200, { student: studentView(student) });
      }
      if (studentMatch && req.method === 'PUT') {
        const student = db.students.find(s => s.id === studentMatch[1]);
        if (!student) fail(404, 'Student not found.');
        assertWritableYear(student.year);
        if (body.year && body.year !== student.year) fail(400, 'A student cannot be moved to another academic year. Use Promote instead.');
        Object.assign(student, validateStudentInput(body, student));
        markDirty(); await store.save(db);
        return send(200, { student: studentView(student) });
      }
      if (studentMatch && req.method === 'DELETE') {
        const student = db.students.find(s => s.id === studentMatch[1]);
        if (!student) fail(404, 'Student not found.');
        assertWritableYear(student.year);
        student.active = false; // soft delete: payment history is kept
        markDirty(); await store.save(db);
        return send(200, { ok: true, message: `${student.name} has been removed from the active list. Payment history is kept.` });
      }

      // ---------- collect / payments ----------
      if (route === 'POST /api/collect') {
        const clientId = cleanStr(body.clientId, 100);
        if (clientId) {
          const existing = db.payments.find(p => p.clientId === clientId);
          if (existing) {
            const owner = db.students.find(s => s.id === existing.studentId);
            const after = owner ? ledgerFor(owner) : null;
            return send(200, {
              payment: existing, receiptNo: existing.receiptNo,
              allocations: existing.allocations, deduplicated: true,
              pendingAfter: after ? after.totals.pendingTotal : null,
              totals: after ? after.totals : null,
              message: `Jay Swaminarayan. Rs ${existing.amount} received. Receipt ${existing.receiptNo}.`,
            });
          }
        }
        const student = db.students.find(s => s.id === body.studentId);
        if (!student) fail(404, 'Student not found.');
        if (!student.active) fail(400, 'This student is not active.');
        assertWritableYear(student.year);
        const amount = num(body.amount, NaN);
        if (!Number.isFinite(amount) || amount <= 0) fail(400, 'Amount must be more than 0.');
        const method = String(body.method || 'cash');
        if (!METHODS.includes(method)) fail(400, `Method must be one of: ${METHODS.join(', ')}.`);
        const { rows } = ledgerFor(student);
        let allocations;
        try { allocations = allocate(rows, amount); }
        catch (e) { if (e.code === 'OVERPAY') fail(400, e.message); throw e; }
        const payment = recordPayment(student, amount, method, body.utr ? String(body.utr) : '', allocations, body.note ? String(body.note) : '', clientId);
        await store.save(db);
        const after = ledgerFor(student);
        return send(201, {
          payment, receiptNo: payment.receiptNo, allocations,
          pendingAfter: after.totals.pendingTotal, totals: after.totals,
          message: `Jay Swaminarayan. Rs ${amount} received from ${student.name}. Receipt ${payment.receiptNo}.`,
        });
      }

      // ---------- TuitionPay auto-confirm orders ----------
      if (route === 'POST /api/gateway/orders') {
        const student = db.students.find(s => s.id === body.studentId);
        if (!student) fail(404, 'Student not found.');
        if (!student.active) fail(400, 'This student is not active.');
        assertWritableYear(student.year);
        const amount = num(body.amount, NaN);
        if (!Number.isFinite(amount) || amount <= 0 || !Number.isInteger(amount)) {
          fail(400, 'Amount must be a whole number of rupees above 0.');
        }
        const { rows } = ledgerFor(student);
        try { allocate(rows, amount); }
        catch (e) { if (e.code === 'OVERPAY') fail(400, e.message); throw e; }
        const nowMs = now().getTime();
        // Expire stale orders, then pick a paise suffix unused by any
        // pending order so the exact QR amount identifies this order.
        for (const o of db.payment_orders) {
          if (o.status === 'pending' && new Date(o.expiresAt).getTime() < nowMs) o.status = 'expired';
        }
        const used = new Set(db.payment_orders
          .filter(o => o.status === 'pending').map(o => o.amountPaise));
        let suffix = 0;
        for (let sfx = 1; sfx <= 99; sfx++) {
          if (!used.has(amount * 100 + sfx)) { suffix = sfx; break; }
        }
        if (!suffix) fail(409, 'Too many pending orders for this amount. Try again in a few minutes.');
        const order = {
          id: id(), code: 'TP' + crypto.randomBytes(3).toString('hex').toUpperCase(),
          studentId: student.id, studentName: student.name, year: student.year,
          amount, suffix, amountPaise: amount * 100 + suffix,
          amountText: (amount + suffix / 100).toFixed(2),
          status: 'pending', utr: '', paymentId: '', receiptNo: '',
          createdAt: now().toISOString(),
          expiresAt: new Date(nowMs + 15 * 60 * 1000).toISOString(),
        };
        db.payment_orders.push(order);
        markDirty(); await store.save(db);
        return send(201, { order });
      }
      const orderMatch = path.match(/^\/api\/gateway\/orders\/([^/]+)$/);
      if (req.method === 'GET' && orderMatch) {
        const order = db.payment_orders.find(o => o.id === orderMatch[1]);
        if (!order) fail(404, 'Order not found.');
        if (order.status === 'pending' && new Date(order.expiresAt).getTime() < now().getTime()) {
          order.status = 'expired'; markDirty(); await store.save(db);
        }
        return send(200, { order });
      }
      if (route === 'GET /api/payments') {
        const year = yearParam(query.year);
        let list = db.payments.filter(p => p.year === year);
        if (query.studentId) list = list.filter(p => p.studentId === query.studentId);
        list = [...list].sort((a, b) => b.createdAt.localeCompare(a.createdAt));
        return send(200, { year, payments: list, total: list.reduce((s, p) => s + p.amount, 0) });
      }

      // ---------- fee structure (suggestion only, never hardcoded) ----------
      if (route === 'GET /api/fee-structure') {
        const year = yearParam(query.year);
        const items = db.feeStructure[year] || defaultFeeStructure();
        return send(200, { year, items, note: 'Suggested fees only. The teacher can set a different fee for any student.' });
      }
      if (route === 'PUT /api/fee-structure') {
        const year = yearParam(body.year || query.year);
        assertWritableYear(year);
        if (!Array.isArray(body.items)) fail(400, 'items must be a list of {std, suggestedFee, feeType}.');
        const items = body.items.map(it => {
          const std = num(it.std);
          if (!Number.isInteger(std) || std < 1 || std > 12) fail(400, 'Each fee-structure row needs std between 1 and 12.');
          const suggestedFee = it.suggestedFee === null || it.suggestedFee === undefined || it.suggestedFee === '' ? null : num(it.suggestedFee, NaN);
          if (suggestedFee !== null && (!Number.isFinite(suggestedFee) || suggestedFee < 0)) fail(400, 'Suggested fee must be 0 or more.');
          const feeType = it.feeType || 'monthly';
          if (!['monthly', 'yearly'].includes(feeType)) fail(400, 'Fee type must be monthly or yearly.');
          return { std, suggestedFee, feeType };
        });
        db.feeStructure[year] = items; markDirty(); await store.save(db);
        return send(200, { year, items });
      }

      // ---------- import ----------
      if (route === 'POST /api/import/preview' || route === 'POST /api/import/confirm') {
        const year = yearParam(body.year);
        const rows = Array.isArray(body.rows) ? body.rows : (body.csv ? parseCsv(body.csv) : null);
        if (!rows) fail(400, 'Send rows[] or csv text.');
        const checked = checkImportRows(db, year, rows, today);
        if (route.endsWith('/preview')) {
          return send(200, {
            year, totalRows: rows.length,
            validCount: checked.filter(r => r.status === 'ok').length,
            duplicateCount: checked.filter(r => r.status === 'duplicate').length,
            errorCount: checked.filter(r => r.status === 'error').length,
            rows: checked,
          });
        }
        assertWritableYear(year);
        const imported = [];
        for (const r of checked) {
          if (r.status !== 'ok') continue;
          const d = r.data;
          const student = {
            id: id(), year, name: d.name, std: d.std, parentPhone: d.parentPhone,
            joiningDate: d.joiningDate, feeAmount: d.feeAmount, feeType: d.feeType,
            dueDay: d.dueDay, discount: 0, openingBalance: d.openingPending,
            batchTime: d.batchTime || '', active: true, createdAt: now().toISOString(),
          };
          db.students.push(student);
          if (d.paidSoFar > 0) {
            // Paid-so-far applies to fee rows (not the opening balance, which is
            // by definition still pending). Oldest fee row first.
            const ledgerRows = buildLedger(student, [], today).filter(x => x.key !== 'opening');
            const allocations = allocate(ledgerRows, d.paidSoFar);
            recordPayment(student, d.paidSoFar, 'cash', '', allocations, 'Imported: paid so far from notebook');
          }
          imported.push(studentView(student));
        }
        if (!imported.length) fail(400, 'No valid rows to import. Fix the error/duplicate rows from the preview first.');
        await store.save(db);
        return send(201, {
          year, importedCount: imported.length,
          skipped: checked.filter(r => r.status !== 'ok'),
          students: imported,
        });
      }
      if (route === 'POST /api/import/ocr') {
        // OCR adapter interface: with OCR_API_KEY set, wire a real OCR provider
        // here. Without a key we return clearly-labelled demo extraction only.
        if (!env.OCR_API_KEY) {
          return send(200, {
            demo: true,
            message: 'Demo extraction only: no OCR key is configured on the server (OCR_API_KEY). Check every row before confirming.',
            rows: [
              { name: 'Demo Student One', std: 8, feeAmount: 0, feeType: 'monthly', paidSoFar: 0, openingPending: 0, parentPhone: '' },
              { name: 'Demo Student Two', std: 10, feeAmount: 0, feeType: 'monthly', paidSoFar: 0, openingPending: 0, parentPhone: '' },
            ],
          });
        }
        fail(501, 'OCR provider is not wired yet. Add the provider call in src/app.js (/api/import/ocr) using OCR_API_KEY.');
      }

      // ---------- promote ----------
      if (route === 'POST /api/promote') {
        const fromYear = yearParam(body.fromYear);
        const toYear = yearParam(body.toYear);
        if (yearStart(toYear) !== yearStart(fromYear) + 1) fail(400, 'Promote must go to the next academic year (for example 2025-26 to 2026-27).');
        assertWritableYear(toYear);
        const created = [], skipped = [];
        for (const s of db.students.filter(x => x.year === fromYear && x.active)) {
          if (s.std >= 12) { skipped.push({ name: s.name, reason: 'Standard 12 completed; not promoted.' }); continue; }
          const duplicate = db.students.some(x => x.year === toYear && x.active &&
            x.name.toLowerCase() === s.name.toLowerCase() && (x.parentPhone || '') === (s.parentPhone || ''));
          if (duplicate) { skipped.push({ name: s.name, reason: `Already present in ${toYear}.` }); continue; }
          const { totals } = ledgerFor(s);
          const student = {
            id: id(), year: toYear, name: s.name, std: s.std + 1, parentPhone: s.parentPhone,
            joiningDate: `${yearStart(toYear)}-06-01`, feeAmount: s.feeAmount, feeType: s.feeType,
            dueDay: s.dueDay, discount: s.discount, openingBalance: totals.pendingTotal,
            batchTime: s.batchTime, active: true, createdAt: now().toISOString(),
          };
          db.students.push(student);
          created.push(studentView(student));
        }
        markDirty(); await store.save(db);
        return send(201, {
          fromYear, toYear, createdCount: created.length, skipped,
          students: created,
          note: 'Pending amount from the old year is carried as opening balance. Fees are copied; change them per student if needed.',
        });
      }

      // ---------- settings ----------
      if (route === 'GET /api/settings') {
        return send(200, { settings: { ...db.settings, currentYear }, greeting: 'Jay Swaminarayan' });
      }
      if (route === 'PUT /api/settings') {
        const s = { ...db.settings };
        if (body.upiId !== undefined) {
          const upiId = String(body.upiId).trim();
          if (upiId && !UPI_RE.test(upiId)) fail(400, 'UPI ID format looks wrong. Example: name@okbank.');
          if (upiId && upiId !== db.settings.upiId && !String(body.holderName || '').trim()) {
            fail(400, 'Please confirm the account holder name for the new UPI ID before saving.');
          }
          s.upiId = upiId;
        }
        if (body.holderName !== undefined) s.holderName = String(body.holderName).trim();
        if (body.language !== undefined) {
          if (!['en', 'gu'].includes(body.language)) fail(400, 'Language must be en (English) or gu (Gujarati).');
          s.language = body.language;
        }
        if (body.darkMode !== undefined) s.darkMode = Boolean(body.darkMode);
        if (body.serverUrl !== undefined) s.serverUrl = String(body.serverUrl).trim();
        if (body.currentYear !== undefined) {
          requireAdmin(user);
          db.controls.currentYear = yearParam(body.currentYear);
        }
        db.settings = s; markDirty(); await store.save(db);
        return send(200, { settings: { ...db.settings, currentYear: db.controls.currentYear } });
      }

      // ---------- admin ----------
      if (route === 'GET /api/admin/controls') {
        requireAdmin(user);
        return send(200, { controls: db.controls });
      }
      if (route === 'PUT /api/admin/controls') {
        requireAdmin(user);
        const c = { ...db.controls };
        for (const k of ['announcement', 'minVersion', 'latestVersion', 'updateUrl', 'gatewayUrl',
          'minSupportedVersion', 'updateMessageGu', 'updateMessageEn',
          'maintenanceMessageGu', 'maintenanceMessageEn', 'maintenanceEtaText']) {
          if (body[k] !== undefined) c[k] = cleanStr(body[k], 1000);
        }
        for (const k of ['latestVersion', 'minSupportedVersion', 'minVersion']) {
          if (body[k] !== undefined && !VERSION_RE.test(c[k])) fail(400, `${k} must be a version like 1.2.0.`);
        }
        if (body.minSupportedVersion !== undefined) c.minVersion = c.minSupportedVersion;
        if (body.minVersion !== undefined && body.minSupportedVersion === undefined) c.minSupportedVersion = c.minVersion;
        for (const k of ['maintenance', 'forceUpdate', 'maintenanceMode']) {
          if (body[k] !== undefined) c[k] = Boolean(body[k]);
        }
        if (body.maintenanceMode !== undefined) c.maintenance = c.maintenanceMode;
        if (body.maintenance !== undefined && body.maintenanceMode === undefined) c.maintenanceMode = c.maintenance;
        if (body.currentYear !== undefined) c.currentYear = yearParam(body.currentYear);
        const beforeControls = { ...db.controls };
        db.controls = c; markDirty(); await store.save(db);
        const push = await notifyConfigChange(beforeControls, db.controls);
        return send(200, { controls: db.controls, ...(push ? { push } : {}) });
      }
      if (route === 'GET /api/admin/users') {
        requireAdmin(user);
        return send(200, { users: db.users.map(publicUser) });
      }
      if (roleMatch && (req.method === 'PUT' || req.method === 'POST')) {
        requireAdmin(user);
        const target = db.users.find(u => u.id === roleMatch[1]);
        if (!target) fail(404, 'User not found.');
        if (!['admin', 'teacher'].includes(body.role)) fail(400, 'Role must be admin or teacher.');
        // Single-admin rule: no other email can become admin, and the admin
        // email can never be demoted.
        if (body.role === 'admin' && target.email !== ADMIN_EMAIL) {
          fail(403, 'Only the fixed admin account can be admin. Other users cannot be promoted.', 'SINGLE_ADMIN_ONLY');
        }
        if (body.role === 'teacher' && target.email === ADMIN_EMAIL) {
          fail(403, 'The admin account cannot be demoted.', 'SINGLE_ADMIN_ONLY');
        }
        target.role = roleForEmail(target.email); markDirty(); await store.save(db);
        return send(200, { user: publicUser(target) });
      }
      if (route === 'GET /api/admin/backup') {
        requireAdmin(user);
        const backup = {
          app: 'Your Tuition Classes', exportedAt: now().toISOString(),
          users: db.users.map(publicUser), students: db.students, payments: db.payments,
          feeStructure: db.feeStructure, settings: db.settings, controls: db.controls,
          receiptSeq: db.receiptSeq,
          // No password hashes, no FCM tokens, no screenshot blobs in backup.
          support_messages: db.support_messages.map(r => supportView(r)),
          support_tickets: db.support_tickets.map(r => supportView(r)),
          activity_logs: db.activity_logs, admin_notifications: db.admin_notifications,
        };
        return send(200, JSON.stringify(backup, null, 2), {
          'Content-Type': 'application/json; charset=utf-8',
          'Content-Disposition': `attachment; filename="shree-hari-backup-${today}.json"`,
        });
      }
      if (route === 'GET /api/admin/gateway') {
        requireAdmin(user);
        const gatewayUrl = env.GATEWAY_URL || db.controls.gatewayUrl || '';
        return send(200, {
          configured: Boolean(gatewayUrl), gatewayUrl, mode: 'sandbox',
          message: gatewayUrl
            ? 'Online Payments gateway URL is configured (sandbox). Live payments stay blocked until provider KYC, HTTPS hosting and risk acknowledgement are done.'
            : 'Online Payments gateway is not configured. Set GATEWAY_URL (or Admin > Controls > gatewayUrl) to the sandbox gateway URL.',
          paymentsByMethod: METHODS.map(m => ({
            method: m,
            count: db.payments.filter(p => p.method === m).length,
            total: db.payments.filter(p => p.method === m).reduce((s, p) => s + p.amount, 0),
          })),
        });
      }

      fail(404, 'This API route does not exist.');
    } catch (e) {
      if (e instanceof HttpError) return send(e.status, errorBody(e.status, e.message, e.code));
      console.error('[shree-hari] server error:', e && e.message);
      return send(500, errorBody(500, 'Something went wrong on the server. Please try again.'));
    }
  }

  return handler;
}

function overdueDays(rows, today) {
  let max = 0;
  for (const r of rows) {
    if (r.pending > 0 && r.dueDate < today) max = Math.max(max, daysBetween(r.dueDate, today));
  }
  return max;
}

function defaultFeeStructure() {
  // No amounts are hardcoded: every suggestion starts empty for the teacher to fill.
  return Array.from({ length: 12 }, (_, i) => ({ std: i + 1, suggestedFee: null, feeType: 'monthly' }));
}

function checkImportRows(db, year, rows, today) {
  const existing = db.students.filter(s => s.year === year && s.active);
  const seen = new Set();
  return rows.map((raw, index) => {
    const errors = [];
    const data = {
      name: String(raw.name || '').trim(),
      std: num(raw.std),
      feeAmount: num(raw.feeAmount, NaN),
      feeType: String(raw.feeType || 'monthly'),
      paidSoFar: num(raw.paidSoFar),
      openingPending: num(raw.openingPending !== undefined ? raw.openingPending : raw.openingBalance),
      parentPhone: String(raw.parentPhone || '').replace(/[\s-]/g, ''),
      joiningDate: String(raw.joiningDate || today),
      dueDay: num(raw.dueDay) || 5,
      batchTime: raw.batchTime ? String(raw.batchTime) : '',
    };
    if (!data.name) errors.push('Name is missing.');
    if (!Number.isInteger(data.std) || data.std < 1 || data.std > 12) errors.push('Standard (std) must be between 1 and 12.');
    if (!Number.isFinite(data.feeAmount) || data.feeAmount < 0) errors.push('Fee amount is missing or invalid. The teacher sets the fee.');
    if (!['monthly', 'yearly'].includes(data.feeType)) errors.push('Fee type must be monthly or yearly.');
    if (data.paidSoFar < 0) errors.push('Paid so far cannot be negative.');
    if (data.openingPending < 0) errors.push('Opening pending cannot be negative.');
    if (data.parentPhone && !/^\+?\d{10,13}$/.test(data.parentPhone)) errors.push('Parent phone number looks invalid.');
    if (!/^\d{4}-\d{2}-\d{2}$/.test(data.joiningDate)) errors.push('Joining date must be YYYY-MM-DD.');
    if (data.dueDay < 1 || data.dueDay > 28) errors.push('Due day must be between 1 and 28.');
    if (!errors.length && data.paidSoFar > 0) {
      const probe = { year, joiningDate: data.joiningDate, feeAmount: data.feeAmount, feeType: data.feeType, dueDay: data.dueDay, discount: 0, openingBalance: 0 };
      const payable = buildLedger(probe, [], today).reduce((s, r) => s + r.fee, 0);
      if (data.paidSoFar > payable) errors.push(`Paid so far Rs ${data.paidSoFar} is more than the total fee Rs ${payable} for this year.`);
    }
    if (errors.length) return { index, status: 'error', errors, data };

    const key = `${data.name.toLowerCase()}|${data.parentPhone}|${data.std}`;
    const duplicateExisting = existing.some(s =>
      s.name.toLowerCase() === data.name.toLowerCase() &&
      ((data.parentPhone && s.parentPhone === data.parentPhone) || s.std === data.std));
    if (duplicateExisting || seen.has(key)) {
      return { index, status: 'duplicate', errors: [], warning: duplicateExisting ? 'A student with this name already exists in this year.' : 'Duplicate row inside this import.', data };
    }
    seen.add(key);
    return { index, status: 'ok', errors: [], data };
  });
}

function readBody(req) {
  return new Promise((resolve, reject) => {
    let data = '';
    req.on('data', chunk => {
      data += chunk;
      if (data.length > 4 * 1024 * 1024) { // room for a capped screenshot
        const err = new Error('Request body is too large.');
        err.status = 413;
        reject(err); req.destroy();
      }
    });
    req.on('end', () => resolve(data));
    req.on('error', reject);
  });
}

module.exports = { createApp, ADMIN_EMAIL, roleForEmail };
