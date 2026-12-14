'use strict';
// DEMO seed: npm run seed [-- --force]
// Creates demo teachers and sample students across years so the app can
// be tested. This is demo data only — never use these logins in production.
// Refuses to run if users already exist, unless --force is given (which wipes).
const crypto = require('crypto');
const { defaultStore, emptyDb } = require('../src/store');
const { hashPassword } = require('../src/auth');
const { buildLedger, allocate, todayStr } = require('../src/domain');

async function main() {
  const store = defaultStore();
  const force = process.argv.includes('--force');
  let db = await store.load();
  if (db.users.length && !force) {
    console.log('Users already exist; seed skipped. Run "npm run seed -- --force" to wipe and reseed demo data.');
    return;
  }
  db = emptyDb();
  const today = todayStr();
  const nowIso = new Date().toISOString();

  // Single-admin rule: only admin@example.com (set ADMIN_EMAIL) can be admin, so the
  // seed deliberately creates NO admin. Sign up with that email (your own
  // password) after seeding to get the admin account.
  const teacher = { id: crypto.randomUUID(), name: 'Demo Teacher', email: 'teacher@demo.shreehari.local', phone: '9000000002', passwordHash: hashPassword('demo1234'), role: 'teacher', pinResetRequired: false, tokenVersion: 0, createdAt: nowIso };
  const teacher2 = { id: crypto.randomUUID(), name: 'Demo Teacher Two', email: 'teacher2@demo.shreehari.local', phone: '9000000003', passwordHash: hashPassword('demo1234'), role: 'teacher', pinResetRequired: false, tokenVersion: 0, createdAt: nowIso };
  db.users.push(teacher, teacher2);

  function addStudent(s, payAmount) {
    const student = { id: crypto.randomUUID(), discount: 0, openingBalance: 0, batchTime: '', parentPhone: '', active: true, createdAt: nowIso, ...s };
    db.students.push(student);
    if (payAmount > 0) {
      const rows = buildLedger(student, [], today);
      const allocations = allocate(rows, payAmount);
      const n = (db.receiptSeq[student.year] || 0) + 1;
      db.receiptSeq[student.year] = n;
      db.payments.push({
        id: crypto.randomUUID(), studentId: student.id, studentName: student.name, year: student.year,
        amount: payAmount, method: 'cash', utr: '', allocations, note: 'Demo seed payment',
        receiptNo: `SH-${student.year.slice(0, 4)}-${String(n).padStart(4, '0')}`, createdAt: nowIso,
      });
    }
    return student;
  }

  // Current year 2026-27 (demo names, demo fees set here only for seed data)
  addStudent({ year: '2026-27', name: 'Demo Aarav Patel', std: 8, parentPhone: '9876500001', joiningDate: '2026-06-01', feeAmount: 800, feeType: 'monthly', dueDay: 5, batchTime: '4:00 PM' }, 1600);
  addStudent({ year: '2026-27', name: 'Demo Meera Shah', std: 10, parentPhone: '9876500002', joiningDate: '2026-06-01', feeAmount: 1200, feeType: 'monthly', dueDay: 5, openingBalance: 500, batchTime: '5:00 PM' }, 500);
  addStudent({ year: '2026-27', name: 'Demo Kabir Desai', std: 5, parentPhone: '9876500003', joiningDate: '2026-07-01', feeAmount: 6000, feeType: 'yearly', dueDay: 10 }, 3000);
  // Old year 2025-26 (read-only archive demo)
  addStudent({ year: '2025-26', name: 'Demo Aarav Patel', std: 7, parentPhone: '9876500001', joiningDate: '2025-06-01', feeAmount: 700, feeType: 'monthly', dueDay: 5 }, 700);

  db.settings.upiId = 'demo.yourname@okbank';
  db.settings.holderName = 'Demo Holder';

  await store.save(db);
  console.log(`Demo seed complete (storage: ${store.kind}).`);
  console.log('  Demo teacher: teacher@demo.shreehari.local / demo1234');
  console.log('  Admin: sign up with admin@example.com (set ADMIN_EMAIL) (only that email is admin).');
  console.log('  Demo students in 2026-27 (3) and 2025-26 (1, read-only archive).');
}
main().catch(e => { console.error(e); process.exit(1); });
