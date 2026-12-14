'use strict';
const crypto = require('crypto');

let warnedAboutSecret = false;
function secret() {
  if (process.env.SESSION_SECRET) return process.env.SESSION_SECRET;
  if (!warnedAboutSecret) {
    warnedAboutSecret = true;
    if (process.env.NODE_ENV === 'production') {
      console.warn('[shree-hari] WARNING: SESSION_SECRET is not set in production. Set it in Vercel env vars.');
    } else {
      console.warn('[shree-hari] SESSION_SECRET not set; using a development default. Do not use this in production.');
    }
  }
  return 'dev-only-secret-change-me';
}

function hashPassword(password) {
  const salt = crypto.randomBytes(16).toString('hex');
  const hash = crypto.scryptSync(String(password), salt, 64).toString('hex');
  return `scrypt:${salt}:${hash}`;
}
function verifyPassword(password, stored) {
  const parts = String(stored || '').split(':');
  if (parts.length !== 3 || parts[0] !== 'scrypt') return false;
  const hash = crypto.scryptSync(String(password), parts[1], 64);
  const expected = Buffer.from(parts[2], 'hex');
  return hash.length === expected.length && crypto.timingSafeEqual(hash, expected);
}

function b64url(buf) { return Buffer.from(buf).toString('base64url'); }
function signToken(user) {
  const payload = { sub: user.id, role: user.role, tv: Number(user.tokenVersion || 0), exp: Math.floor(Date.now() / 1000) + 30 * 24 * 3600 };
  const body = b64url(JSON.stringify(payload));
  const sig = crypto.createHmac('sha256', secret()).update(body).digest('base64url');
  return `${body}.${sig}`;
}
function verifyToken(token) {
  const [body, sig] = String(token || '').split('.');
  if (!body || !sig) return null;
  const expected = crypto.createHmac('sha256', secret()).update(body).digest('base64url');
  const a = Buffer.from(sig), b = Buffer.from(expected);
  if (a.length !== b.length || !crypto.timingSafeEqual(a, b)) return null;
  try {
    const payload = JSON.parse(Buffer.from(body, 'base64url').toString('utf8'));
    if (!payload.sub || payload.exp < Math.floor(Date.now() / 1000)) return null;
    return payload;
  } catch { return null; }
}

function hashResetToken(token) {
  return crypto.createHash('sha256').update(String(token)).digest('hex');
}

module.exports = { hashPassword, verifyPassword, signToken, verifyToken, hashResetToken };
