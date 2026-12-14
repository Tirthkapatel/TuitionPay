'use strict';
const { test } = require('node:test');
const assert = require('node:assert/strict');
const http = require('http');
const { createApp, ADMIN_EMAIL } = require('../src/app');
const { memoryStore } = require('../src/store');
const { hashPassword } = require('../src/auth');

// Fixed "today": 11 Dec 2026 (IST). Academic year 2026-27, months Jun..Dec are due.
const NOW = () => new Date('2026-12-11T06:00:00Z');

async function start(initialDb, options = {}) {
  // env defaults to empty: no FCM/SMTP configured unless a test opts in.
  const server = http.createServer(createApp({ store: memoryStore(initialDb), now: NOW, env: {}, ...options }));
  await new Promise(r => server.listen(0, r));
  const base = `http://127.0.0.1:${server.address().port}`;
  async function call(method, path, body, token) {
    const res = await fetch(base + path, {
      method,
      headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    const text = await res.text();
    let json; try { json = JSON.parse(text); } catch { json = { raw: text }; }
    return { status: res.status, json, headers: res.headers };
  }
  async function signupAdmin() {
    const r = await call('POST', '/api/auth/signup', { name: 'Admin', email: ADMIN_EMAIL, phone: '9000000001', password: 'secret1' });
    assert.equal(r.status, 201, JSON.stringify(r.json));
    assert.equal(r.json.user.role, 'admin');
    return r.json;
  }
  async function signupTeacher(email = 'teacher@test.local', phone = '9000000002') {
    const r = await call('POST', '/api/auth/signup', { name: 'Teacher', email, phone, password: 'secret2' });
    assert.equal(r.status, 201, JSON.stringify(r.json));
    assert.equal(r.json.user.role, 'teacher');
    return r.json;
  }
  return { server, call, signupAdmin, signupTeacher, close: () => server.close() };
}

test('auth flow: only the fixed admin email is admin (any signup order), login by phone, forgot/reset', async () => {
  const s = await start();
  try {
    // Teacher signs up FIRST and still is not admin (no first-signup-admin).
    const first = await s.signupTeacher();
    assert.equal(first.user.role, 'teacher');
    const admin = await s.signupAdmin();
    assert.equal(admin.user.role, 'admin');
    assert.equal(admin.user.email, ADMIN_EMAIL);

    const dup = await s.call('POST', '/api/auth/signup', { name: 'X', email: ADMIN_EMAIL, phone: '9000000009', password: 'secret9' });
    assert.equal(dup.status, 409);

    const login = await s.call('POST', '/api/auth/login', { identifier: '9000000001', password: 'secret1' });
    assert.equal(login.status, 200);
    assert.ok(login.json.token);
    const bad = await s.call('POST', '/api/auth/login', { identifier: ADMIN_EMAIL, password: 'wrong-pass' });
    assert.equal(bad.status, 401);
    const me = await s.call('GET', '/api/me', undefined, login.json.token);
    assert.equal(me.json.user.email, ADMIN_EMAIL);
    const noAuth = await s.call('GET', '/api/me');
    assert.equal(noAuth.status, 401);

    const forgot = await s.call('POST', '/api/auth/forgot', { email: ADMIN_EMAIL });
    assert.equal(forgot.status, 200);
    assert.ok(forgot.json.devToken, 'devToken expected outside production');
    const reset = await s.call('POST', '/api/auth/reset', { token: forgot.json.devToken, newPassword: 'newsecret1' });
    assert.equal(reset.status, 200);
    const relogin = await s.call('POST', '/api/auth/login', { identifier: ADMIN_EMAIL, password: 'newsecret1' });
    assert.equal(relogin.status, 200);
  } finally { s.close(); }
});

test('ledger math: opening balance, partial, overdue, upcoming, pending formula', async () => {
  const s = await start();
  try {
    const { token } = await s.signupAdmin();
    const created = await s.call('POST', '/api/students', {
      year: '2026-27', name: 'Ledger Student', std: 8, parentPhone: '9876500011',
      joiningDate: '2026-10-01', feeAmount: 1000, feeType: 'monthly', dueDay: 5, openingBalance: 300,
    }, token);
    assert.equal(created.status, 201, JSON.stringify(created.json));
    const id = created.json.student.id;

    // Pay 1800: opening 300 + Oct 1000 + Nov 500 (partial). Dec unpaid.
    const collect = await s.call('POST', '/api/collect', { studentId: id, amount: 1800, method: 'cash' }, token);
    assert.equal(collect.status, 201, JSON.stringify(collect.json));
    assert.deepEqual(collect.json.allocations.map(a => [a.key, a.amount]),
      [['opening', 300], ['2026-10', 1000], ['2026-11', 500]]);

    const ledger = await s.call('GET', `/api/students/${id}/ledger?year=2026-27`, undefined, token);
    assert.equal(ledger.status, 200);
    const byKey = Object.fromEntries(ledger.json.rows.map(r => [r.key, r]));
    assert.equal(byKey['opening'].status, 'paid');
    assert.equal(byKey['2026-10'].status, 'paid');
    assert.equal(byKey['2026-11'].status, 'partial');
    assert.equal(byKey['2026-11'].pending, 500);
    assert.equal(byKey['2026-12'].status, 'overdue'); // due 5 Dec, today 11 Dec
    assert.equal(byKey['2027-01'].status, 'upcoming'); // future month, not pending
    assert.equal(byKey['2026-09'], undefined, 'months before joining must not exist');
    // Pending = Due till today - Paid = (300 + 3*1000) - 1800 = 1500
    assert.equal(ledger.json.totals.dueTillToday, 3300);
    assert.equal(ledger.json.totals.paidTotal, 1800);
    assert.equal(ledger.json.totals.pendingTotal, 1500);
    assert.equal(ledger.json.totals.pendingTotal, ledger.json.totals.dueTillToday - ledger.json.totals.paidTotal);
  } finally { s.close(); }
});

test('collect: advance into future months, overpay rejected, receipt number format', async () => {
  const s = await start();
  try {
    const { token } = await s.signupAdmin();
    const created = await s.call('POST', '/api/students', {
      year: '2026-27', name: 'Advance Student', std: 6, joiningDate: '2026-06-01',
      feeAmount: 500, feeType: 'monthly', dueDay: 5,
    }, token);
    const id = created.json.student.id;
    // Jun..Dec due = 3500, full year = 6000. Pay 4000 => 500 advance into January.
    const collect = await s.call('POST', '/api/collect', { studentId: id, amount: 4000, method: 'upi_qr', utr: 'UTR123' }, token);
    assert.equal(collect.status, 201, JSON.stringify(collect.json));
    assert.equal(collect.json.receiptNo, 'SH-2026-0001');
    assert.equal(collect.json.pendingAfter, 0);
    assert.equal(collect.json.totals.advancePaid, 500);
    const jan = collect.json.allocations.find(a => a.key === '2027-01');
    assert.equal(jan.amount, 500);

    // Remaining payable = 2000 (Feb..May). 2001 must be rejected.
    const over = await s.call('POST', '/api/collect', { studentId: id, amount: 2001, method: 'cash' }, token);
    assert.equal(over.status, 400);
    assert.match(over.json.error.message, /more than the total payable/);
    assert.equal(over.json.error.code, 'BAD_REQUEST');
    const exact = await s.call('POST', '/api/collect', { studentId: id, amount: 2000, method: 'cash' }, token);
    assert.equal(exact.status, 201);
    assert.equal(exact.json.receiptNo, 'SH-2026-0002');
    const history = await s.call('GET', '/api/payments?year=2026-27', undefined, token);
    assert.equal(history.json.payments.length, 2);
    assert.equal(history.json.total, 6000);
  } finally { s.close(); }
});

test('import preview flags duplicate + error rows, confirm imports valid rows (JSON and CSV)', async () => {
  const s = await start();
  try {
    const { token } = await s.signupAdmin();
    await s.call('POST', '/api/students', {
      year: '2026-27', name: 'Existing Student', std: 9, parentPhone: '9876500021',
      joiningDate: '2026-06-01', feeAmount: 900, feeType: 'monthly', dueDay: 5,
    }, token);
    const rows = [
      { name: 'Existing Student', std: 9, feeAmount: 900, feeType: 'monthly', paidSoFar: 0, openingPending: 0, parentPhone: '9876500021' },
      { name: 'Bad Row', std: 99, feeAmount: 900, feeType: 'monthly', paidSoFar: 0, openingPending: 0, parentPhone: '' },
      { name: 'New Student', std: 7, feeAmount: 700, feeType: 'monthly', paidSoFar: 1400, openingPending: 200, parentPhone: '9876500022', joiningDate: '2026-10-01' },
    ];
    const preview = await s.call('POST', '/api/import/preview', { year: '2026-27', rows }, token);
    assert.equal(preview.status, 200, JSON.stringify(preview.json));
    assert.equal(preview.json.validCount, 1);
    assert.equal(preview.json.duplicateCount, 1);
    assert.equal(preview.json.errorCount, 1);

    const confirm = await s.call('POST', '/api/import/confirm', { year: '2026-27', rows }, token);
    assert.equal(confirm.status, 201, JSON.stringify(confirm.json));
    assert.equal(confirm.json.importedCount, 1);
    assert.equal(confirm.json.skipped.length, 2);
    const imported = confirm.json.students[0];
    // Due till today: opening 200 + Oct,Nov,Dec 700*3 = 2300; paidSoFar 1400 -> pending 900
    assert.equal(imported.pendingTotal, 900);

    const csv = 'name,std,feeAmount,feeType,paidSoFar,openingPending,parentPhone,joiningDate\n"Csv, Student",4,400,monthly,0,0,9876500023,2026-06-01\n';
    const csvPreview = await s.call('POST', '/api/import/preview', { year: '2026-27', csv }, token);
    assert.equal(csvPreview.json.validCount, 1);
    assert.equal(csvPreview.json.rows[0].data.name, 'Csv, Student');
  } finally { s.close(); }
});

test('year isolation and old academic year is read-only for every mutation', async () => {
  const initial = {
    students: [{
      id: 'old-student-1', year: '2025-26', name: 'Old Year Student', std: 8, parentPhone: '9876500031',
      joiningDate: '2025-06-01', feeAmount: 800, feeType: 'monthly', dueDay: 5,
      discount: 0, openingBalance: 0, batchTime: '', active: true, createdAt: '2025-06-01T00:00:00Z',
    }],
  };
  const s = await start(initial);
  try {
    const { token } = await s.signupAdmin();
    const created = await s.call('POST', '/api/students', {
      year: '2026-27', name: 'Current Student', std: 8, joiningDate: '2026-06-01',
      feeAmount: 800, feeType: 'monthly', dueDay: 5,
    }, token);
    assert.equal(created.status, 201);
    const currentList = await s.call('GET', '/api/students?year=2026-27', undefined, token);
    const oldList = await s.call('GET', '/api/students?year=2025-26', undefined, token);
    assert.deepEqual(currentList.json.students.map(x => x.name), ['Current Student']);
    assert.deepEqual(oldList.json.students.map(x => x.name), ['Old Year Student']);

    const attempts = [
      ['POST', '/api/students', { year: '2025-26', name: 'Nope', std: 5, feeAmount: 500, feeType: 'monthly' }],
      ['PUT', '/api/students/old-student-1', { feeAmount: 1 }],
      ['DELETE', '/api/students/old-student-1', undefined],
      ['POST', '/api/collect', { studentId: 'old-student-1', amount: 100, method: 'cash' }],
      ['PUT', '/api/fee-structure', { year: '2025-26', items: [{ std: 8, suggestedFee: 900, feeType: 'monthly' }] }],
      ['POST', '/api/import/confirm', { year: '2025-26', rows: [{ name: 'Nope', std: 5, feeAmount: 500 }] }],
    ];
    for (const [method, path, body] of attempts) {
      const r = await s.call(method, path, body, token);
      assert.equal(r.status, 403, `${method} ${path} should be read-only, got ${r.status}: ${JSON.stringify(r.json)}`);
      assert.match(r.json.error.message, /read-only/);
      assert.equal(r.json.error.code, 'FORBIDDEN');
    }
    // Reading the old year still works.
    const ledger = await s.call('GET', '/api/students/old-student-1/ledger', undefined, token);
    assert.equal(ledger.status, 200);
  } finally { s.close(); }
});

test('role guard: teacher cannot use admin endpoints, nobody can be promoted to admin', async () => {
  const s = await start();
  try {
    const admin = await s.signupAdmin();
    const teacher = await s.call('POST', '/api/auth/signup', { name: 'Teacher', email: 'teacher@test.local', phone: '9000000002', password: 'secret2' });
    const tToken = teacher.json.token;
    for (const [method, path, body] of [
      ['GET', '/api/admin/controls', undefined],
      ['PUT', '/api/admin/controls', { announcement: 'Hi' }],
      ['GET', '/api/admin/users', undefined],
      ['GET', '/api/admin/backup', undefined],
      ['GET', '/api/admin/gateway', undefined],
      ['PUT', `/api/admin/users/${teacher.json.user.id}/role`, { role: 'admin' }],
    ]) {
      const r = await s.call(method, path, body, tToken);
      assert.equal(r.status, 403, `${method} ${path} as teacher should be 403, got ${r.status}`);
    }
    // Teacher can still do day-to-day work.
    const dash = await s.call('GET', '/api/dashboard?year=2026-27', undefined, tToken);
    assert.equal(dash.status, 200);

    // Single-admin rule: even the admin cannot promote another email.
    const promoteRole = await s.call('PUT', `/api/admin/users/${teacher.json.user.id}/role`, { role: 'admin' }, admin.token);
    assert.equal(promoteRole.status, 403);
    assert.equal(promoteRole.json.error.code, 'SINGLE_ADMIN_ONLY');
    // And the admin account cannot be demoted.
    const demote = await s.call('PUT', `/api/admin/users/${admin.user.id}/role`, { role: 'teacher' }, admin.token);
    assert.equal(demote.status, 403);
    assert.equal(demote.json.error.code, 'SINGLE_ADMIN_ONLY');
    // Teacher -> teacher is a harmless no-op.
    const noop = await s.call('PUT', `/api/admin/users/${teacher.json.user.id}/role`, { role: 'teacher' }, admin.token);
    assert.equal(noop.status, 200);
    assert.equal(noop.json.user.role, 'teacher');
    const backup = await s.call('GET', '/api/admin/backup', undefined, admin.token);
    assert.equal(backup.status, 200);
    assert.match(backup.headers.get('content-disposition') || '', /shree-hari-backup-/);
    assert.equal(backup.json.users.length, 2);
    assert.equal(backup.json.users[0].passwordHash, undefined, 'backup must not contain password hashes');
  } finally { s.close(); }
});

test('fee structure is suggestion only: defaults empty, student fee can differ', async () => {
  const s = await start();
  try {
    const { token } = await s.signupAdmin();
    const initial = await s.call('GET', '/api/fee-structure?year=2026-27', undefined, token);
    assert.equal(initial.json.items.length, 12);
    assert.ok(initial.json.items.every(i => i.suggestedFee === null), 'no fee amount may be hardcoded');

    const put = await s.call('PUT', '/api/fee-structure', {
      year: '2026-27',
      items: [{ std: 8, suggestedFee: 900, feeType: 'monthly' }, { std: 10, suggestedFee: 1500, feeType: 'monthly' }],
    }, token);
    assert.equal(put.status, 200);
    // A std-8 student with a different, teacher-set fee must be accepted as-is.
    const created = await s.call('POST', '/api/students', {
      year: '2026-27', name: 'Custom Fee Student', std: 8, joiningDate: '2026-12-01',
      feeAmount: 777, feeType: 'monthly', dueDay: 5,
    }, token);
    assert.equal(created.status, 201);
    const ledger = await s.call('GET', `/api/students/${created.json.student.id}/ledger`, undefined, token);
    assert.equal(ledger.json.rows[0].fee, 777);
  } finally { s.close(); }
});

test('dashboard, pending order, reports, settings UPI validation, app-config, promote', async () => {
  const s = await start();
  try {
    const { token } = await s.signupAdmin();
    const a = await s.call('POST', '/api/students', {
      year: '2026-27', name: 'Older Due', std: 8, joiningDate: '2026-06-01',
      feeAmount: 1000, feeType: 'monthly', dueDay: 5,
    }, token);
    const b = await s.call('POST', '/api/students', {
      year: '2026-27', name: 'Newer Due', std: 8, joiningDate: '2026-12-01',
      feeAmount: 1000, feeType: 'monthly', dueDay: 5,
    }, token);
    await s.call('POST', '/api/collect', { studentId: b.json.student.id, amount: 400, method: 'shree_hari_pay' }, token);

    const pending = await s.call('GET', '/api/pending?year=2026-27', undefined, token);
    assert.equal(pending.json.pending[0].name, 'Older Due', 'most overdue first');
    assert.ok(pending.json.pending[0].overdueDays > pending.json.pending[1].overdueDays);

    const dash = await s.call('GET', '/api/dashboard?year=2026-27', undefined, token);
    assert.equal(dash.json.students, 2);
    assert.equal(dash.json.collectedToday, 400);
    assert.equal(dash.json.onlineToday, 400);
    assert.equal(dash.json.dueTillToday, 8000); // 7000 + 1000
    assert.equal(dash.json.pendingTotal, 7600);

    const reports = await s.call('GET', '/api/reports?year=2026-27', undefined, token);
    assert.equal(reports.json.totals.dueTillToday, 8000);
    assert.equal(reports.json.percentCollected, 5); // 400 / 8000
    assert.equal(reports.json.byClass[0].std, 8);

    const badUpi = await s.call('PUT', '/api/settings', { upiId: 'not-a-upi', holderName: 'Someone' }, token);
    assert.equal(badUpi.status, 400);
    const noHolder = await s.call('PUT', '/api/settings', { upiId: 'yourname@okbank' }, token);
    assert.equal(noHolder.status, 400, 'changing UPI ID must confirm holder name');
    const goodUpi = await s.call('PUT', '/api/settings', { upiId: 'yourname@okbank', holderName: 'Your Tuition' }, token);
    assert.equal(goodUpi.status, 200);

    const config = await s.call('GET', '/api/app-config');
    assert.equal(config.status, 200);
    assert.equal(config.json.currentYear, '2026-27');
    assert.equal(config.json.greeting, 'Jay Swaminarayan');

    const promote = await s.call('POST', '/api/promote', { fromYear: '2026-27', toYear: '2027-28' }, token);
    assert.equal(promote.status, 201, JSON.stringify(promote.json));
    assert.equal(promote.json.createdCount, 2);
    const promotedOlder = promote.json.students.find(x => x.name === 'Older Due');
    assert.equal(promotedOlder.std, 9);
    assert.equal(promotedOlder.openingBalance, 7000, 'pending carries as opening balance');
    const again = await s.call('POST', '/api/promote', { fromYear: '2026-27', toYear: '2027-28' }, token);
    assert.equal(again.json.createdCount, 0, 'second promote must not duplicate');
  } finally { s.close(); }
});

test('single admin: stored role is self-healed from email on login', async () => {
  const initial = {
    users: [
      { id: 'u-fake-admin', name: 'Fake', email: 'fake@test.local', phone: '9000000011',
        passwordHash: hashPassword('secret1'), role: 'admin', createdAt: '2026-01-01T00:00:00Z' },
      { id: 'u-real-admin', name: 'Real', email: ADMIN_EMAIL, phone: '9000000012',
        passwordHash: hashPassword('secret1'), role: 'teacher', createdAt: '2026-01-01T00:00:00Z' },
    ],
  };
  const s = await start(initial);
  try {
    const fake = await s.call('POST', '/api/auth/login', { identifier: 'fake@test.local', password: 'secret1' });
    assert.equal(fake.status, 200);
    assert.equal(fake.json.user.role, 'teacher', 'stored admin role must not survive for a non-admin email');
    const denied = await s.call('GET', '/api/admin/users', undefined, fake.json.token);
    assert.equal(denied.status, 403);
    const real = await s.call('POST', '/api/auth/login', { identifier: ADMIN_EMAIL, password: 'secret1' });
    assert.equal(real.json.user.role, 'admin', 'admin email stored as teacher must self-heal to admin');
    const users = await s.call('GET', '/api/admin/users', undefined, real.json.token);
    assert.equal(users.status, 200);
    assert.ok(!JSON.stringify(users.json).includes('passwordHash'), 'admin must never see password hashes');
    assert.ok(!JSON.stringify(users.json).includes('scrypt:'), 'admin must never see password hashes');
  } finally { s.close(); }
});

test('support: message + ticket create, admin-only read, resolve, validation', async () => {
  const s = await start();
  try {
    const admin = await s.signupAdmin();
    const teacher = await s.signupTeacher();

    const noAuth = await s.call('POST', '/api/support/messages', { message: 'Hi' });
    assert.equal(noAuth.status, 401);
    const empty = await s.call('POST', '/api/support/messages', { message: '  ' }, teacher.token);
    assert.equal(empty.status, 400);

    const msg = await s.call('POST', '/api/support/messages',
      { message: 'Fees page is slow', deviceModel: 'Redmi 13 5G', osVersion: 'Android 14', appVersion: '1.1.7' }, teacher.token);
    assert.equal(msg.status, 201, JSON.stringify(msg.json));
    assert.equal(msg.json.message.type, 'contact');
    assert.equal(msg.json.message.status, 'open');
    assert.equal(msg.json.message.email, 'teacher@test.local');
    assert.equal(msg.json.message.deviceModel, 'Redmi 13 5G');

    const badCat = await s.call('POST', '/api/support/tickets', { category: 'whatever', description: 'x' }, teacher.token);
    assert.equal(badCat.status, 400);
    const noDesc = await s.call('POST', '/api/support/tickets', { category: 'bug', description: '' }, teacher.token);
    assert.equal(noDesc.status, 400);
    const bigShot = await s.call('POST', '/api/support/tickets',
      { category: 'crash', description: 'Crash on open', screenshotBase64: 'A'.repeat(2800001) }, teacher.token);
    assert.equal(bigShot.status, 413);

    const ticket = await s.call('POST', '/api/support/tickets',
      { category: 'crash', description: 'App crashes on Collect', deviceModel: 'Redmi 13 5G',
        osVersion: 'Android 14', appVersion: '1.1.7', screenshotBase64: Buffer.from('fake-png').toString('base64') }, teacher.token);
    assert.equal(ticket.status, 201, JSON.stringify(ticket.json));
    assert.equal(ticket.json.ticket.status, 'open');
    assert.equal(ticket.json.ticket.hasScreenshot, true);
    assert.equal(ticket.json.ticket.screenshotBase64, undefined, 'create response must not echo the screenshot blob');

    // Teacher cannot read the admin support inbox.
    for (const path of ['/api/admin/support', `/api/admin/support/tickets/${ticket.json.ticket.id}`]) {
      const r = await s.call('GET', path, undefined, teacher.token);
      assert.equal(r.status, 403, path);
    }
    const list = await s.call('GET', '/api/admin/support?status=open', undefined, admin.token);
    assert.equal(list.status, 200);
    assert.equal(list.json.messages.length, 1);
    assert.equal(list.json.tickets.length, 1);
    assert.equal(list.json.items.length, 2);
    assert.ok(!JSON.stringify(list.json).includes(Buffer.from('fake-png').toString('base64')),
      'list must not carry screenshot blobs');

    const detail = await s.call('GET', `/api/admin/support/tickets/${ticket.json.ticket.id}`, undefined, admin.token);
    assert.equal(detail.status, 200);
    assert.equal(detail.json.item.screenshotBase64, Buffer.from('fake-png').toString('base64'));

    const teacherResolve = await s.call('POST', `/api/admin/support/tickets/${ticket.json.ticket.id}/resolve`, {}, teacher.token);
    assert.equal(teacherResolve.status, 403);
    const resolved = await s.call('POST', `/api/admin/support/tickets/${ticket.json.ticket.id}/resolve`, {}, admin.token);
    assert.equal(resolved.status, 200);
    assert.equal(resolved.json.item.status, 'resolved');
    const openOnly = await s.call('GET', '/api/admin/support?status=open', undefined, admin.token);
    assert.equal(openOnly.json.tickets.length, 0);
    assert.equal(openOnly.json.messages.length, 1);
    const badFilter = await s.call('GET', '/api/admin/support?status=pending', undefined, admin.token);
    assert.equal(badFilter.status, 400);
    const missing = await s.call('GET', '/api/admin/support/messages/nope', undefined, admin.token);
    assert.equal(missing.status, 404);
  } finally { s.close(); }
});

test('activity: log events, credential keys stripped from meta, admin views', async () => {
  const s = await start();
  try {
    const admin = await s.signupAdmin();
    const teacher = await s.signupTeacher();
    const dev = { deviceModel: 'Redmi 13 5G', osVersion: 'Android 14', appVersion: '1.1.7' };

    const badType = await s.call('POST', '/api/activity/events', { type: 'hack_the_planet' }, teacher.token);
    assert.equal(badType.status, 400);

    const login = await s.call('POST', '/api/activity/events',
      { type: 'login', ...dev, meta: { password: 'secret2', pin: '1234', token: 'abc', nested: { user_pin: '9999', ok: 'keep' }, screen: 'home' } },
      teacher.token);
    assert.equal(login.status, 201, JSON.stringify(login.json));
    const raw = JSON.stringify(login.json);
    for (const leaked of ['secret2', '1234', '9999', '"password"', '"pin"', '"token"']) {
      assert.ok(!raw.includes(leaked), `activity record leaked ${leaked}`);
    }
    assert.equal(login.json.event.meta.screen, 'home');
    assert.equal(login.json.event.meta.nested.ok, 'keep');
    assert.ok(login.json.event.timestamp);

    await s.call('POST', '/api/activity/events', { type: 'app_open', ...dev }, teacher.token);
    await s.call('POST', '/api/activity/events', { type: 'fee_collected', description: 'Collected Rs 500', ...dev }, teacher.token);

    const teacherView = await s.call('GET', '/api/admin/activity/users', undefined, teacher.token);
    assert.equal(teacherView.status, 403);

    const users = await s.call('GET', '/api/admin/activity/users', undefined, admin.token);
    assert.equal(users.status, 200);
    const t = users.json.users.find(u => u.email === 'teacher@test.local');
    assert.equal(t.totalLogins, 1);
    assert.equal(t.lastDevice, 'Redmi 13 5G');
    assert.ok(t.lastSeen);
    const a = users.json.users.find(u => u.email === ADMIN_EMAIL);
    assert.equal(a.totalLogins, 0);
    assert.equal(a.lastSeen, null);

    const timeline = await s.call('GET', `/api/admin/activity/users/${teacher.user.id}`, undefined, admin.token);
    assert.equal(timeline.status, 200);
    assert.deepEqual(timeline.json.events.map(e => e.type), ['fee_collected', 'app_open', 'login'],
      'timeline must be newest first');
    assert.ok(!JSON.stringify(timeline.json).includes('secret2'));
    const missing = await s.call('GET', '/api/admin/activity/users/nope', undefined, admin.token);
    assert.equal(missing.status, 404);
  } finally { s.close(); }
});

test('notifications: queued honestly without FCM config, fcm-token stored not echoed, history admin-only', async () => {
  const s = await start(); // env {} -> no FCM config
  try {
    const admin = await s.signupAdmin();
    const teacher = await s.signupTeacher();

    const saved = await s.call('POST', '/api/users/me/fcm-token', { token: 'fcm-token-teacher-1' }, teacher.token);
    assert.equal(saved.status, 200);
    assert.ok(saved.json.tokenUpdatedAt);
    assert.ok(!JSON.stringify(saved.json).includes('fcm-token-teacher-1'), 'fcm token must not be echoed');
    const emptyToken = await s.call('POST', '/api/users/me/fcm-token', { token: '' }, teacher.token);
    assert.equal(emptyToken.status, 400);

    const teacherSend = await s.call('POST', '/api/admin/notifications',
      { title: 'Hi', body: 'Hello', target: 'all' }, teacher.token);
    assert.equal(teacherSend.status, 403);
    const noTitle = await s.call('POST', '/api/admin/notifications', { title: '', body: 'x', target: 'all' }, admin.token);
    assert.equal(noTitle.status, 400);
    const badTarget = await s.call('POST', '/api/admin/notifications',
      { title: 'Hi', body: 'Hello', target: 'no-such-user' }, admin.token);
    assert.equal(badTarget.status, 404);

    const sent = await s.call('POST', '/api/admin/notifications',
      { title: 'Jay Swaminarayan', body: 'New version is ready', target: 'all' }, admin.token);
    assert.equal(sent.status, 201, JSON.stringify(sent.json));
    assert.equal(sent.json.notification.status, 'queued_no_fcm_config', 'must never fake a send');
    assert.equal(sent.json.notification.recipientCount, 1);
    assert.equal(sent.json.notification.sentBy, admin.user.id);
    assert.ok(!JSON.stringify(sent.json).includes('fcm-token-teacher-1'));

    const one = await s.call('POST', '/api/admin/notifications',
      { title: 'For you', body: 'Only teacher', target: teacher.user.id }, admin.token);
    assert.equal(one.status, 201);
    assert.equal(one.json.notification.target, teacher.user.id);

    const history = await s.call('GET', '/api/admin/notifications', undefined, admin.token);
    assert.equal(history.json.notifications.length, 2);
    assert.equal(history.json.notifications[0].title, 'For you', 'history newest first');
    const teacherHistory = await s.call('GET', '/api/admin/notifications', undefined, teacher.token);
    assert.equal(teacherHistory.status, 403);
  } finally { s.close(); }
});

test('FCM v1: OAuth JWT + send, register, triggers (admin/support/reply/config), dead-token prune', async () => {
  const crypto = require('crypto');
  const { publicKey, privateKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  const sa = {
    type: 'service_account', project_id: 'tuitionpay-test',
    client_email: 'fcm-test@tuitionpay-test.iam.gserviceaccount.com',
    private_key: privateKey.export({ type: 'pkcs8', format: 'pem' }),
  };
  const calls = [];
  const fetchImpl = async (url, opts) => {
    calls.push({ url, opts });
    if (url === 'https://oauth2.googleapis.com/token') {
      return { ok: true, status: 200, text: async () => JSON.stringify({ access_token: 'test-access-token', expires_in: 3600 }) };
    }
    const msg = JSON.parse(opts.body).message;
    if (msg.token === 'dead-token') {
      return { ok: false, status: 404, text: async () => JSON.stringify({ error: { status: 'NOT_FOUND', details: [{ errorCode: 'UNREGISTERED' }] } }) };
    }
    return { ok: true, status: 200, text: async () => JSON.stringify({ name: 'projects/tuitionpay-test/messages/1' }) };
  };
  const s = await start(null, { env: { FIREBASE_SERVICE_ACCOUNT: JSON.stringify(sa) }, fetchImpl });
  const fcmCalls = () => calls.filter(c => c.url.includes('fcm.googleapis.com'));
  try {
    const admin = await s.signupAdmin();
    const teacher = await s.signupTeacher();
    // Register: auth required, token never echoed, health reports configured.
    assert.equal((await s.call('POST', '/api/fcm/register', { token: 'x' })).status, 401);
    const reg = await s.call('POST', '/api/fcm/register',
      { token: 'teacher-token-1', platform: 'android', appVersion: '1.4.1' }, teacher.token);
    assert.equal(reg.status, 200, JSON.stringify(reg.json));
    assert.equal(reg.json.pushConfigured, true);
    assert.ok(!JSON.stringify(reg.json).includes('teacher-token-1'));
    await s.call('POST', '/api/fcm/register', { token: 'admin-token-1' }, admin.token);
    const health = await s.call('GET', '/api/health');
    assert.equal(health.json.pushConfigured, true);

    // Admin send, app-style specific target.
    const sent = await s.call('POST', '/api/admin/notifications',
      { title: 'Hello', body: 'World', target: 'specific', targetEmail: 'teacher@test.local' }, admin.token);
    assert.equal(sent.status, 201, JSON.stringify(sent.json));
    assert.equal(sent.json.notification.status, 'sent');
    assert.equal(sent.json.notification.fcmResult.success, 1);
    assert.equal(sent.json.notification.recipientCount, 1);
    // OAuth: exactly one token exchange (cached afterwards), JWT verifies.
    const oauth = calls.filter(c => c.url === 'https://oauth2.googleapis.com/token');
    assert.equal(oauth.length, 1);
    const assertion = new URLSearchParams(oauth[0].opts.body).get('assertion');
    const [h, c, sig] = assertion.split('.');
    assert.ok(crypto.verify('RSA-SHA256', Buffer.from(`${h}.${c}`), publicKey,
      Buffer.from(sig.replace(/-/g, '+').replace(/_/g, '/'), 'base64')), 'JWT signature must verify');
    const claims = JSON.parse(Buffer.from(c, 'base64url').toString());
    assert.equal(claims.scope, 'https://www.googleapis.com/auth/firebase.messaging');
    assert.equal(claims.iss, sa.client_email);
    // FCM v1 message shape.
    assert.equal(fcmCalls()[0].url, 'https://fcm.googleapis.com/v1/projects/tuitionpay-test/messages:send');
    assert.equal(fcmCalls()[0].opts.headers.Authorization, 'Bearer test-access-token');
    const msg0 = JSON.parse(fcmCalls()[0].opts.body).message;
    assert.equal(msg0.token, 'teacher-token-1');
    assert.equal(msg0.notification.title, 'Hello');
    assert.equal(msg0.data.route, 'home');
    assert.equal(msg0.android.notification.channel_id, 'tuitionpay_general');
    assert.ok(!JSON.stringify(sent.json).includes('PRIVATE KEY'), 'service account must never leak');

    // Support ticket from teacher -> push to admin only.
    let before = fcmCalls().length;
    const ticket = await s.call('POST', '/api/support/tickets',
      { category: 'bug', description: 'Collect screen hangs' }, teacher.token);
    assert.equal(ticket.status, 201);
    assert.equal(fcmCalls().length, before + 1, 'support submit pushes admin');
    const supportMsg = JSON.parse(fcmCalls().at(-1).opts.body).message;
    assert.equal(supportMsg.token, 'admin-token-1');
    assert.equal(supportMsg.data.route, 'adminTickets');

    // Admin reply -> push to the teacher; reply stored on the record.
    before = fcmCalls().length;
    const reply = await s.call('POST', `/api/admin/support/tickets/${ticket.json.ticket.id}/reply`,
      { message: 'Fixed in the next update' }, admin.token);
    assert.equal(reply.status, 200, JSON.stringify(reply.json));
    assert.equal(reply.json.item.reply, 'Fixed in the next update');
    assert.equal(reply.json.push.success, 1);
    assert.equal(fcmCalls().length, before + 1);
    const replyMsg = JSON.parse(fcmCalls().at(-1).opts.body).message;
    assert.equal(replyMsg.token, 'teacher-token-1');
    assert.equal(replyMsg.data.route, 'contactDeveloper');
    const teacherReply = await s.call('POST', `/api/admin/support/tickets/${ticket.json.ticket.id}/reply`,
      { message: 'me too' }, teacher.token);
    assert.equal(teacherReply.status, 403);

    // Maintenance ON -> push to all; re-saving same config -> no push.
    before = fcmCalls().length;
    const maint = await s.call('POST', '/api/admin/app-config',
      { maintenanceMode: true, maintenanceMessageEn: 'Back in 1 hour' }, admin.token);
    assert.equal(maint.status, 200);
    assert.equal(fcmCalls().length, before + 2, 'maintenance pushes every user');
    const again = await s.call('POST', '/api/admin/app-config', { maintenanceMode: true }, admin.token);
    assert.equal(again.status, 200);
    assert.equal(fcmCalls().length, before + 2, 'unchanged config must not re-push');
    // Version bump while maintenance still on -> update push to all.
    const upd = await s.call('POST', '/api/admin/app-config',
      { maintenanceMode: false, latestVersion: '1.4.1' }, admin.token);
    assert.equal(upd.status, 200);
    assert.ok(fcmCalls().length > before + 2, 'maintenance end / update pushes');

    // Dead token is pruned: register it, send to all, then it is gone.
    await s.call('POST', '/api/fcm/register', { token: 'dead-token' }, teacher.token);
    const all = await s.call('POST', '/api/admin/notifications',
      { title: 'Hi all', body: 'Fees reminder', target: 'all' }, admin.token);
    assert.equal(all.json.notification.status, 'sent');
    assert.equal(all.json.notification.fcmResult.failure, 1);
    before = fcmCalls().length;
    await s.call('POST', '/api/admin/notifications',
      { title: 'Again', body: 'Second', target: 'all' }, admin.token);
    const secondTokens = fcmCalls().slice(before).map(c => JSON.parse(c.opts.body).message.token);
    assert.ok(!secondTokens.includes('dead-token'), 'dead token must be pruned');

    // Unregister removes the device.
    await s.call('POST', '/api/fcm/unregister', { token: 'teacher-token-1' }, teacher.token);
    before = fcmCalls().length;
    await s.call('POST', '/api/admin/notifications',
      { title: 'Only admin left', body: 'x', target: 'specific', targetEmail: 'teacher@test.local' }, admin.token);
    assert.equal(fcmCalls().length, before, 'unregistered device gets nothing');
  } finally { s.close(); }

  // Broken service-account JSON -> graceful no-op, never a crash/fake send.
  const s2 = await start(null, { env: { FIREBASE_SERVICE_ACCOUNT: 'not-json' } });
  try {
    const admin = await s2.signupAdmin();
    const sent = await s2.call('POST', '/api/admin/notifications',
      { title: 'Hello', body: 'World', target: 'all' }, admin.token);
    assert.equal(sent.json.notification.status, 'queued_no_fcm_config');
    assert.equal((await s2.call('GET', '/api/health')).json.pushConfigured, false);
  } finally { s2.close(); }
});

test('app-config: public read has update/maintenance fields, admin update validated', async () => {
  const s = await start();
  try {
    const admin = await s.signupAdmin();
    const teacher = await s.signupTeacher();

    const before = await s.call('GET', '/api/app-config');
    assert.equal(before.status, 200);
    for (const k of ['latestVersion', 'minSupportedVersion', 'updateMessageGu', 'updateMessageEn',
      'updateUrl', 'maintenanceMode', 'maintenanceMessageGu', 'maintenanceMessageEn', 'maintenanceEtaText']) {
      assert.ok(k in before.json, `app-config missing ${k}`);
    }
    assert.equal(before.json.maintenanceMode, false);

    const teacherUpdate = await s.call('POST', '/api/admin/app-config', { latestVersion: '9.9.9' }, teacher.token);
    assert.equal(teacherUpdate.status, 403);
    const badVersion = await s.call('POST', '/api/admin/app-config', { latestVersion: 'version-two' }, admin.token);
    assert.equal(badVersion.status, 400);
    const badUrl = await s.call('POST', '/api/admin/app-config', { updateUrl: 'not a url' }, admin.token);
    assert.equal(badUrl.status, 400);
    const badBool = await s.call('POST', '/api/admin/app-config', { maintenanceMode: 'yes' }, admin.token);
    assert.equal(badBool.status, 400);

    const updated = await s.call('POST', '/api/admin/app-config', {
      latestVersion: '1.2.0', minSupportedVersion: '1.1.0',
      updateMessageEn: 'Please update the app', updateMessageGu: 'કૃપા કરીને એપ અપડેટ કરો',
      updateUrl: 'https://example.com/app.apk',
      maintenanceMode: true, maintenanceMessageEn: 'Back soon',
      maintenanceMessageGu: 'ટૂંક સમયમાં પાછા આવીશું', maintenanceEtaText: 'Today 6 PM',
    }, admin.token);
    assert.equal(updated.status, 200, JSON.stringify(updated.json));

    const after = await s.call('GET', '/api/app-config');
    assert.equal(after.json.latestVersion, '1.2.0');
    assert.equal(after.json.minSupportedVersion, '1.1.0');
    assert.equal(after.json.minVersion, '1.1.0', 'legacy minVersion stays in sync');
    assert.equal(after.json.updateMessageGu, 'કૃપા કરીને એપ અપડેટ કરો');
    assert.equal(after.json.maintenanceMode, true);
    assert.equal(after.json.maintenance, true, 'legacy maintenance stays in sync');
    assert.equal(after.json.maintenanceEtaText, 'Today 6 PM');
  } finally { s.close(); }
});

test('force resets: admin-only, sessions invalidated, no credential returned, PIN flag flow', async () => {
  const s = await start(); // no SMTP configured
  try {
    const admin = await s.signupAdmin();
    const teacher = await s.signupTeacher();

    const teacherForce = await s.call('POST', `/api/admin/users/${teacher.user.id}/force-password-reset`, {}, teacher.token);
    assert.equal(teacherForce.status, 403);
    const teacherPin = await s.call('POST', `/api/admin/users/${teacher.user.id}/force-pin-reset`, {}, teacher.token);
    assert.equal(teacherPin.status, 403);
    const missing = await s.call('POST', '/api/admin/users/nope/force-password-reset', {}, admin.token);
    assert.equal(missing.status, 404);

    const forced = await s.call('POST', `/api/admin/users/${teacher.user.id}/force-password-reset`, {}, admin.token);
    assert.equal(forced.status, 200, JSON.stringify(forced.json));
    assert.equal(forced.json.ok, true);
    assert.equal(forced.json.emailHook, 'not_configured', 'honest status when SMTP is not configured');
    assert.ok(!('token' in forced.json) && !('password' in forced.json), 'reset token/password must never be returned');
    assert.ok(!JSON.stringify(forced.json).includes('scrypt:'));

    // Teacher's existing session is dead now.
    const meAfter = await s.call('GET', '/api/users/me', undefined, teacher.token);
    assert.equal(meAfter.status, 401);

    // Fresh login works and shows pinResetRequired=false initially.
    const relogin = await s.call('POST', '/api/auth/login', { identifier: 'teacher@test.local', password: 'secret2' });
    assert.equal(relogin.status, 200);
    assert.equal(relogin.json.user.pinResetRequired, false);

    const pinForced = await s.call('POST', `/api/admin/users/${teacher.user.id}/force-pin-reset`, {}, admin.token);
    assert.equal(pinForced.status, 200);
    assert.equal(pinForced.json.user.pinResetRequired, true);
    const me = await s.call('GET', '/api/users/me', undefined, relogin.json.token);
    assert.equal(me.json.user.pinResetRequired, true);
    const done = await s.call('POST', '/api/users/me/pin-reset-done', {}, relogin.json.token);
    assert.equal(done.status, 200);
    assert.equal(done.json.user.pinResetRequired, false);
    const me2 = await s.call('GET', '/api/users/me', undefined, relogin.json.token);
    assert.equal(me2.json.user.pinResetRequired, false);
  } finally { s.close(); }
});

test('error responses: consistent {error:{code,message}} shape, no stack traces', async () => {
  const s = await start();
  try {
    const admin = await s.signupAdmin();
    const cases = [
      await s.call('GET', '/api/does-not-exist', undefined, admin.token),
      await s.call('GET', '/api/me'),
      await s.call('POST', '/api/students', { year: '2026-27', name: '', std: 99 }, admin.token),
      await s.call('GET', '/api/admin/users', undefined, (await s.signupTeacher()).token),
    ];
    assert.deepEqual(cases.map(c => c.status), [404, 401, 400, 403]);
    for (const c of cases) {
      assert.equal(typeof c.json.error.code, 'string');
      assert.equal(typeof c.json.error.message, 'string');
      assert.ok(!JSON.stringify(c.json).includes('at Object'), 'no stack trace in response');
      assert.ok(!('stack' in c.json.error));
    }
  } finally { s.close(); }
});

test('sync idempotency: clientId retries never duplicate student/collect/support/activity', async () => {
  const s = await start();
  try {
    const { token } = await s.signupAdmin();
    const body = { year: '2026-27', name: 'Sync Student', std: 6, parentPhone: '9876500099',
      joiningDate: '2026-06-01', feeAmount: 800, feeType: 'monthly', dueDay: 10, clientId: 'local-stu-1' };
    const a = await s.call('POST', '/api/students', body, token);
    assert.equal(a.status, 201, JSON.stringify(a.json));
    const b = await s.call('POST', '/api/students', body, token);
    assert.equal(b.status, 200);
    assert.equal(b.json.deduplicated, true);
    assert.equal(b.json.student.id, a.json.student.id);
    const list = await s.call('GET', '/api/students?year=2026-27&status=all', undefined, token);
    assert.equal(list.json.students.length, 1);

    const collect = { studentId: a.json.student.id, amount: 800, method: 'cash', clientId: 'local-pay-1' };
    const c1 = await s.call('POST', '/api/collect', collect, token);
    assert.equal(c1.status, 201, JSON.stringify(c1.json));
    const c2 = await s.call('POST', '/api/collect', collect, token);
    assert.equal(c2.status, 200);
    assert.equal(c2.json.deduplicated, true);
    assert.equal(c2.json.receiptNo, c1.json.receiptNo);
    const pays = await s.call('GET', '/api/payments?year=2026-27', undefined, token);
    assert.equal(pays.json.payments.length, 1);
    assert.equal(pays.json.total, 800);

    const msg = { message: 'hello', clientId: 'local-msg-1', deviceModel: 'Test', osVersion: 'Android 14', appVersion: '1.3.0' };
    const m1 = await s.call('POST', '/api/support/messages', msg, token);
    const m2 = await s.call('POST', '/api/support/messages', msg, token);
    assert.equal(m1.status, 201); assert.equal(m2.json.deduplicated, true);
    assert.equal(m2.json.message.id, m1.json.message.id);

    const tkt = { category: 'bug', description: 'sync bug', clientId: 'local-tkt-1' };
    const t1 = await s.call('POST', '/api/support/tickets', tkt, token);
    const t2 = await s.call('POST', '/api/support/tickets', tkt, token);
    assert.equal(t1.status, 201); assert.equal(t2.json.deduplicated, true);
    assert.equal(t2.json.ticket.id, t1.json.ticket.id);

    const act = { type: 'fee_collected', description: 'Sync Student', clientId: 'local-act-1',
      meta: { amount: 800 }, deviceModel: 'Test', osVersion: 'Android 14', appVersion: '1.3.0' };
    const e1 = await s.call('POST', '/api/activity/events', act, token);
    const e2 = await s.call('POST', '/api/activity/events', act, token);
    assert.equal(e1.status, 201); assert.equal(e2.json.deduplicated, true);
    assert.equal(e2.json.event.id, e1.json.event.id);
  } finally { s.close(); }
});

test('gateway auto-confirm: unique-paise order, observer match, UTR dedupe', async () => {
  const s = await start(undefined, { env: { GATEWAY_OBSERVER_SECRET: 'test-observer-secret' } });
  try {
    const admin = await s.signupAdmin();
    const stu = await s.call('POST', '/api/students', {
      name: 'Gateway Student', std: 5, feeAmount: 500, feeType: 'monthly',
      joiningDate: '2026-06-01', dueDay: 5, year: '2026-27' }, admin.token);
    assert.equal(stu.status, 201, JSON.stringify(stu.json));
    const sid = stu.json.student.id;
    const o1 = await s.call('POST', '/api/gateway/orders', { studentId: sid, amount: 1 }, admin.token);
    assert.equal(o1.status, 201, JSON.stringify(o1.json));
    assert.equal(o1.json.order.amountPaise, 101);
    assert.equal(o1.json.order.amountText, '1.01');
    const o2 = await s.call('POST', '/api/gateway/orders', { studentId: sid, amount: 1 }, admin.token);
    assert.equal(o2.json.order.amountPaise, 102);
    // Wrong secret rejected.
    const bad = await fetch(s.server.address().port ? `http://127.0.0.1:${s.server.address().port}/api/gateway/observer` : '', {
      method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Observer-Secret': 'wrong' },
      body: JSON.stringify({ rawText: 'Received Rs 1.01 UTR 123456789012' }) });
    assert.equal(bad.status, 401);
    // Observer parses amount+UTR from notification text and matches order 1.
    const base = `http://127.0.0.1:${s.server.address().port}`;
    const obs = await fetch(base + '/api/gateway/observer', {
      method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Observer-Secret': 'test-observer-secret' },
      body: JSON.stringify({ rawText: 'You received ₹1.01 from Parent. UPI Ref 123456789012', source: 'gpay' }) });
    const obsJson = await obs.json();
    assert.equal(obs.status, 200, JSON.stringify(obsJson));
    assert.equal(obsJson.matched, true);
    assert.ok(obsJson.receiptNo);
    const poll = await s.call('GET', '/api/gateway/orders/' + o1.json.order.id, undefined, admin.token);
    assert.equal(poll.json.order.status, 'paid');
    // Same UTR again = duplicate, no double collect.
    const dup = await fetch(base + '/api/gateway/observer', {
      method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Observer-Secret': 'test-observer-secret' },
      body: JSON.stringify({ rawText: 'You received ₹1.01 UPI Ref 123456789012' }) });
    assert.equal((await dup.json()).duplicate, true);
    const pays = await s.call('GET', '/api/payments?year=2026-27', undefined, admin.token);
    assert.equal(pays.json.payments.length, 1);
    assert.equal(pays.json.payments[0].amount, 1);
  } finally { s.close(); }
});
