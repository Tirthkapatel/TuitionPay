'use strict';
// Firebase Cloud Messaging HTTP v1 sender (no extra dependency).
//
// Config: env FIREBASE_SERVICE_ACCOUNT = the full service-account JSON as a
// single-line string (Firebase console -> Project settings -> Service
// accounts -> Generate new private key). Legacy alias
// FCM_SERVICE_ACCOUNT_JSON is also accepted. The value is a SECRET: it is
// never logged, never returned by any endpoint, and never hardcoded here.
// Without it every send is a graceful no-op ({ configured: false }).
//
// Auth: OAuth2 service-account flow implemented with node:crypto only —
// build a JWT (RS256), exchange it at https://oauth2.googleapis.com/token
// for an access token (scope firebase.messaging), cache it until expiry,
// then POST one message per device token to
// https://fcm.googleapis.com/v1/projects/<project_id>/messages:send
const crypto = require('crypto');

const FCM_SCOPE = 'https://www.googleapis.com/auth/firebase.messaging';
const TOKEN_URL = 'https://oauth2.googleapis.com/token';

function parseServiceAccount(env) {
  const raw = String((env && (env.FIREBASE_SERVICE_ACCOUNT || env.FCM_SERVICE_ACCOUNT_JSON)) || '').trim();
  if (!raw) return null;
  let parsed;
  try { parsed = JSON.parse(raw); } catch { return null; }
  if (!parsed || typeof parsed !== 'object') return null;
  const projectId = String(parsed.project_id || '').trim();
  const clientEmail = String(parsed.client_email || '').trim();
  // Vercel env values sometimes carry the PEM with literal \n sequences.
  const privateKey = String(parsed.private_key || '').replace(/\\n/g, '\n').trim();
  if (!projectId || !clientEmail || !privateKey.includes('PRIVATE KEY')) return null;
  return { projectId, clientEmail, privateKey };
}

function fcmConfigured(env) { return Boolean(parseServiceAccount(env)); }

function base64url(input) {
  return Buffer.from(input).toString('base64')
    .replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

// RS256 JWT for the OAuth2 token exchange. Exported for tests.
function buildServiceAccountJwt(sa, nowSec) {
  const iat = Math.floor(nowSec || Date.now() / 1000);
  const header = base64url(JSON.stringify({ alg: 'RS256', typ: 'JWT' }));
  const claims = base64url(JSON.stringify({
    iss: sa.clientEmail, sub: sa.clientEmail, aud: TOKEN_URL,
    scope: FCM_SCOPE, iat, exp: iat + 3600,
  }));
  const signingInput = `${header}.${claims}`;
  const signature = crypto.sign('RSA-SHA256', Buffer.from(signingInput), sa.privateKey);
  return `${signingInput}.${base64url(signature)}`;
}

// Access-token cache, keyed by service-account email (never by secret).
let tokenCache = { key: '', accessToken: '', expiresAt: 0 };

async function getAccessToken(sa, fetchImpl) {
  const now = Date.now();
  if (tokenCache.key === sa.clientEmail && tokenCache.accessToken &&
      tokenCache.expiresAt > now + 60_000) {
    return tokenCache.accessToken;
  }
  const assertion = buildServiceAccountJwt(sa);
  const res = await fetchImpl(TOKEN_URL, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({
      grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer', assertion,
    }).toString(),
    signal: AbortSignal.timeout(10000),
  });
  const text = await res.text();
  let json = {}; try { json = JSON.parse(text); } catch { /* non-JSON */ }
  if (!res.ok || !json.access_token) {
    // Status only — the response body can echo request details, so no log.
    throw new Error(`FCM OAuth token exchange failed (${res.status}).`);
  }
  tokenCache = {
    key: sa.clientEmail, accessToken: json.access_token,
    expiresAt: now + Math.max(60, Number(json.expires_in || 3600)) * 1000,
  };
  return tokenCache.accessToken;
}

// FCM error codes that mean "this device token is dead, delete it".
function isDeadTokenError(status, json) {
  const err = (json && json.error) || {};
  const details = Array.isArray(err.details) ? err.details : [];
  const code = details.map(d => d && d.errorCode).find(Boolean) || err.status || '';
  return status === 404 || code === 'UNREGISTERED' || code === 'INVALID_ARGUMENT' &&
    /registration token|not a valid FCM/i.test(String(err.message || ''));
}

/**
 * Send one notification to many device tokens via HTTP v1.
 * Returns { configured, success, failure, invalidTokens } and never throws
 * for missing config; per-token failures are counted, not thrown.
 */
async function sendFcmV1(env, fetchImpl, tokens, { title, body, data = {} }) {
  const sa = parseServiceAccount(env);
  const unique = [...new Set((tokens || []).filter(Boolean).map(String))];
  if (!sa) return { configured: false, success: 0, failure: 0, invalidTokens: [] };
  if (!unique.length) return { configured: true, success: 0, failure: 0, invalidTokens: [] };
  const accessToken = await getAccessToken(sa, fetchImpl);
  const url = `https://fcm.googleapis.com/v1/projects/${encodeURIComponent(sa.projectId)}/messages:send`;
  // FCM data values must all be strings.
  const dataStrings = {};
  for (const [k, v] of Object.entries(data || {})) {
    if (v !== undefined && v !== null && String(v) !== '') dataStrings[k] = String(v).slice(0, 500);
  }
  const channelId = dataStrings.channel || 'tuitionpay_general';
  let success = 0, failure = 0;
  const invalidTokens = [];
  // Sequential with a small cap: this app has a handful of users, and the
  // whole DB is one JSON document — no need for multicast fan-out games.
  for (const token of unique.slice(0, 500)) {
    try {
      const res = await fetchImpl(url, {
        method: 'POST',
        headers: { Authorization: `Bearer ${accessToken}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({
          message: {
            token,
            notification: { title: String(title || '').slice(0, 200), body: String(body || '').slice(0, 2000) },
            data: dataStrings,
            android: {
              priority: 'high',
              notification: { channel_id: channelId, click_action: 'TUITIONPAY_OPEN' },
            },
          },
        }),
        signal: AbortSignal.timeout(10000),
      });
      const text = await res.text();
      let json = {}; try { json = JSON.parse(text); } catch { /* non-JSON */ }
      if (res.ok) success++;
      else {
        failure++;
        if (isDeadTokenError(res.status, json)) invalidTokens.push(token);
      }
    } catch {
      failure++; // network/timeout for this token; others still attempted
    }
  }
  return { configured: true, success, failure, invalidTokens };
}

module.exports = { parseServiceAccount, fcmConfigured, buildServiceAccountJwt, sendFcmV1 };
