'use strict';
// Pure domain logic for Your Tuition Classes.
// Academic year "2026-27" runs June 2026 .. May 2027.

const YEARS = ['2024-25', '2025-26', '2026-27', '2027-28'];
const DEFAULT_CURRENT_YEAR = '2026-27';
const MONTH_NAMES = ['January','February','March','April','May','June','July','August','September','October','November','December'];

function yearStart(year) { return Number(String(year).slice(0, 4)); }
function isValidYear(y) { return YEARS.includes(y); }
function isOldYear(year, currentYear) { return yearStart(year) < yearStart(currentYear); }

// Today's date (YYYY-MM-DD) in Asia/Kolkata, the tuition's timezone.
function todayStr(now = new Date()) {
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Kolkata', year: 'numeric', month: '2-digit', day: '2-digit' }).format(now);
}
function pad(n) { return String(n).padStart(2, '0'); }
function dateStr(y, m, d) { return `${y}-${pad(m)}-${pad(d)}`; }

// Months of an academic year: [{key:'2026-06', label:'June 2026', y:2026, m:6}, ... May 2027]
function academicMonths(year) {
  const start = yearStart(year);
  const out = [];
  for (let i = 0; i < 12; i++) {
    const m = ((5 + i) % 12) + 1; // June first
    const y = m >= 6 ? start : start + 1;
    out.push({ key: `${y}-${pad(m)}`, label: `${MONTH_NAMES[m - 1]} ${y}`, y, m });
  }
  return out;
}

function effectiveFee(student) {
  return Math.max(0, Number(student.feeAmount || 0) - Number(student.discount || 0));
}

// Build ledger rows for a student. `payments` = all payments for this student+year.
// Row: {key,label,dueDate,fee,paid,pending,status}
function buildLedger(student, payments, today) {
  const paidByKey = {};
  for (const p of payments) {
    for (const a of p.allocations || []) {
      paidByKey[a.key] = (paidByKey[a.key] || 0) + Number(a.amount || 0);
    }
  }
  const rows = [];
  const fee = effectiveFee(student);

  if (Number(student.openingBalance || 0) > 0) {
    rows.push(makeRow('opening', 'Opening balance', student.joiningDate, Number(student.openingBalance), paidByKey, today));
  }

  if (student.feeType === 'yearly') {
    const months = academicMonths(student.year);
    const first = months[0];
    const yearStartDue = dateStr(first.y, first.m, student.dueDay || 5);
    const dueDate = student.joiningDate > yearStartDue ? student.joiningDate : yearStartDue;
    rows.push(makeRow(`yearly-${student.year}`, `${student.year} (Yearly)`, dueDate, fee, paidByKey, today));
  } else {
    const joinKey = String(student.joiningDate).slice(0, 7);
    for (const mo of academicMonths(student.year)) {
      if (mo.key < joinKey) continue; // joined later: earlier months do not exist
      rows.push(makeRow(mo.key, mo.label, dateStr(mo.y, mo.m, student.dueDay || 5), fee, paidByKey, today));
    }
  }
  return rows;
}

function makeRow(key, label, dueDate, fee, paidByKey, today) {
  const paid = Math.min(fee, paidByKey[key] || 0);
  const pending = Math.max(0, fee - paid);
  let status;
  if (pending === 0) status = 'paid';
  else if (paid > 0 && dueDate <= today) status = 'partial';
  else if (paid > 0) status = 'partial'; // partly paid in advance
  else if (dueDate > today) status = 'upcoming';
  else if (dueDate < today) status = 'overdue';
  else status = 'pending'; // due today
  return { key, label, dueDate, fee, paid, pending, status };
}

function ledgerTotals(rows, today) {
  let totalFee = 0, dueTillToday = 0, paidTillToday = 0, pendingTotal = 0, advancePaid = 0, totalPaid = 0;
  for (const r of rows) {
    totalFee += r.fee;
    totalPaid += r.paid;
    if (r.dueDate <= today) {
      dueTillToday += r.fee;
      paidTillToday += r.paid;
      pendingTotal += r.pending; // Pending = Due till today - Paid
    } else {
      advancePaid += r.paid;
    }
  }
  return { totalFee, dueTillToday, paidTotal: paidTillToday, pendingTotal, advancePaid, totalPaid };
}

// Allocate `amount` oldest pending row first (opening balance first, then by dueDate).
// Returns allocations[] or throws {code:'OVERPAY'} if amount exceeds everything still payable
// (due + future rows). Advance into future rows is allowed.
function allocate(rows, amount) {
  const sorted = [...rows].sort((a, b) => {
    if (a.key === 'opening') return -1;
    if (b.key === 'opening') return 1;
    return a.dueDate < b.dueDate ? -1 : a.dueDate > b.dueDate ? 1 : 0;
  });
  const payable = sorted.reduce((s, r) => s + r.pending, 0);
  if (amount > payable) {
    const err = new Error(`Amount Rs ${amount} is more than the total payable Rs ${payable} (pending + upcoming fees). Please enter Rs ${payable} or less.`);
    err.code = 'OVERPAY'; err.payable = payable;
    throw err;
  }
  const allocations = [];
  let left = amount;
  for (const r of sorted) {
    if (left <= 0) break;
    if (r.pending <= 0) continue;
    const take = Math.min(r.pending, left);
    allocations.push({ key: r.key, label: r.label, amount: take });
    left -= take;
  }
  return allocations;
}

function daysBetween(fromStr, toStr) {
  const a = Date.parse(fromStr + 'T00:00:00Z');
  const b = Date.parse(toStr + 'T00:00:00Z');
  return Math.round((b - a) / 86400000);
}

// Minimal CSV parser (quoted fields supported) -> array of objects by header row.
function parseCsv(text) {
  const rows = [];
  let row = [], field = '', inQuotes = false;
  const src = String(text).replace(/\r\n/g, '\n').replace(/\r/g, '\n');
  for (let i = 0; i < src.length; i++) {
    const c = src[i];
    if (inQuotes) {
      if (c === '"' && src[i + 1] === '"') { field += '"'; i++; }
      else if (c === '"') inQuotes = false;
      else field += c;
    } else if (c === '"') inQuotes = true;
    else if (c === ',') { row.push(field); field = ''; }
    else if (c === '\n') { row.push(field); field = ''; rows.push(row); row = []; }
    else field += c;
  }
  if (field !== '' || row.length) { row.push(field); rows.push(row); }
  const clean = rows.filter(r => r.some(c => String(c).trim() !== ''));
  if (clean.length < 2) return [];
  const headers = clean[0].map(h => String(h).trim());
  return clean.slice(1).map(cells => {
    const obj = {};
    headers.forEach((h, i) => { obj[h] = cells[i] !== undefined ? String(cells[i]).trim() : ''; });
    return obj;
  });
}

module.exports = { YEARS, DEFAULT_CURRENT_YEAR, yearStart, isValidYear, isOldYear, todayStr, academicMonths, effectiveFee, buildLedger, ledgerTotals, allocate, daysBetween, parseCsv };
