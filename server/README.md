# Your Tuition Classes — Fees Server

Jay Swaminarayan. Node.js API for the Your Tuition Classes fees app.
No framework, no required dependencies. `@libsql/client` is an optional
dependency, used only when Turso storage is configured (loaded dynamically,
so local mode and tests run without it).

## Run locally

```bash
cd server
npm start            # http://localhost:4000  (PORT env to change)
npm test             # node --test suite
npm run seed         # optional DEMO data (see below)
```

- Storage without env vars: local JSON file `data/db.json` (created on first write).
- First run starts with an **empty database**. **Single admin:** only
  `admin@example.com (set ADMIN_EMAIL)` is admin (hardcoded server-side); every other
  signup is a teacher, in any order. Nobody can be promoted to admin and the
  admin cannot be demoted; the role is re-derived from the email on signup,
  login and every request (a stored role never grants admin).
- `npm run seed` creates clearly-labelled **demo** data only:
  `teacher@demo.shreehari.local / demo1234` (teacher; the seed creates no
  admin — sign up with the admin email above, your own password, after
  seeding), plus sample students in
  2026-27 and the read-only 2025-26 archive. It refuses to run if users
  already exist (`-- --force` wipes and reseeds). Never use demo logins live.
  Delete `data/db.json` to return to a clean empty database.

## Deploy (Vercel + Turso) — checklist

Nothing is deployed yet. To go live, you provide:

1. **Turso database** — create a DB (e.g. `shree-hari-tuition`) at turso.tech,
   note its URL (`libsql://...`) and create an auth token.
2. **Vercel project** — import this `server/` folder as the project root
   (framework preset: Other). `api/index.js` is the serverless function and
   `vercel.json` rewrites `/api/(.*)` to it. Note: the rewrite must stay in
   `/api/(.*)` form — an exact `/api` rewrite makes every subpath
   (`/api/students/...`) return Vercel's static 404 in production even though
   local routing works. After deploying, probe a subpath such as
   `GET /api/app-config` and `GET /api/health` on the production URL.
3. **Environment variables** in Vercel (see `.env.example`):
   - `SESSION_SECRET` — long random string (required in production).
   - `TURSO_DATABASE_URL`, `TURSO_AUTH_TOKEN` — from step 1.
   - `GATEWAY_URL` — Online Payments sandbox gateway URL (optional; live
     payments stay blocked until provider KYC + HTTPS hosting + risk ack).
   - `OCR_API_KEY` — optional; without it, notebook-scan returns
     clearly-labelled demo extraction only.
   - `FIREBASE_SERVICE_ACCOUNT` — optional; the full Firebase
     service-account JSON as one line. Enables FCM HTTP v1 push
     (`src/fcm.js`, OAuth via node:crypto, no extra dependency): admin
     notifications, support submitted -> admin, support reply -> user,
     maintenance/update config change -> all. SECRET: Vercel env only,
     never commit/chat/log it. Without it, pushes are a graceful no-op
     and admin notifications are stored as `queued_no_fcm_config`
     (never faked as sent). `GET /api/health` reports `pushConfigured`.
   - `SMTP_HOST`, `SMTP_PORT` (587 STARTTLS / 465 implicit TLS),
     `SMTP_USER`, `SMTP_PASS`, `SMTP_FROM`, optional `APP_RESET_URL` —
     password-reset email. Without `SMTP_HOST` + `SMTP_FROM`, force reset
     returns `emailHook: "not_configured"` and sends nothing.
4. Deploy, open `/api/health`, then sign up in the app with
   `admin@example.com (set ADMIN_EMAIL)` to get the (only) admin account. Put the
   Vercel URL in the app's Settings > Server URL.

Storage note: with Turso, the whole database document is kept in a single-row
`kv` table (created automatically). That is deliberate for a single-tuition
v1 and keeps local/Turso behaviour identical; move to normalised tables only
if it ever outgrows that.

Password reset: `POST /api/auth/forgot` creates a 1-hour token (only its
hash is stored). Outside production it is returned as `devToken` for
testing; when SMTP env is configured the token/link is emailed to the
account's own address. Admin force reset
(`POST /api/admin/users/:id/force-password-reset`) does the same plus
invalidates the user's sessions, and returns only
`{ok, emailHook: "not_configured" | "sent" | "failed"}` — the token and
password are never returned to the admin. **The admin never sees passwords
or PINs**: hashes/FCM tokens appear in no API response or backup, the PIN
lives only on the user's phone (force PIN reset just sets
`pinResetRequired`, which the client acts on), and activity `meta` has
password/pin/token-like keys stripped before storage.

All error responses are `{ "error": { "code": "...", "message": "..." } }`
with no stack traces.

## Domain rules implemented

- Academic years `2024-25` … `2027-28`, isolated per year; a year runs
  **June to May**. Current year default `2026-27` (admin can change it in
  Admin > Controls / Settings).
- **Old years are read-only for everyone, including admin** (create/update/
  delete student, collect, fee-structure edit, import confirm and promote
  into an old year are rejected with a clear error). Promoting *from* an old
  year *into* the current year is allowed.
- Student fee is always teacher-set, never hardcoded. Fee structure is a
  per-standard **suggestion only** and starts empty.
- Ledger: monthly = one row per month from joining month to May (future
  months are `upcoming`, not pending); yearly = one row per year. Opening
  balance (notebook pending) is its own row due on the joining date.
  Discount reduces each period's fee. Row status:
  `paid | partial | pending | overdue | upcoming`.
- **Pending = Due till today − Paid** (future months excluded). Dates use
  the Asia/Kolkata calendar day.
- Collect allocates oldest pending row first (opening balance first);
  partial and advance payments are allowed (advance goes into future rows);
  an amount above pending + upcoming fees is rejected. Receipt numbers are
  `SH-YYYY-NNNN`, sequential per academic year.
- Import: preview first (duplicate warnings + error rows), then confirm
  (valid rows only). Accepts `rows[]` JSON or `csv` text. `paidSoFar`
  allocates to fee rows oldest-first; `openingPending` becomes the opening
  balance row.
- Promote copies active students to the next year (std + 1, std 12 skipped),
  carries pending as opening balance, skips duplicates, and is safe to re-run.
- Roles: `admin` (everything, incl. users, app controls, backup, gateway,
  support inbox, activity, notifications, force resets) — only
  `admin@example.com (set ADMIN_EMAIL)`, hardcoded — and `teacher` (students, fees,
  reports, import, support, activity). Passwords are scrypt hashes; login
  tokens are HMAC-signed bearer tokens (30 days) carrying a token version,
  so a password change / force reset invalidates old sessions.
- **Sync idempotency (v1.3.0):** `POST /students`, `POST /collect`,
  `POST /support/messages`, `POST /support/tickets` and
  `POST /activity/events` accept a `clientId` (the phone's local row id).
  A retry with the same `clientId` returns the existing record with
  `deduplicated: true` instead of creating a duplicate — this is what
  makes the app's offline queue safe to retry. Collect retries return the
  original server receipt number.
- Settings: UPI ID format validated (`name@bank`); changing it requires
  confirming the holder name in the same request. Language `en`/`gu` only.
- All API messages are in English; greeting is "Jay Swaminarayan".

## API summary (base `/api`, JSON, `Authorization: Bearer <token>`)

| Method | Route | Notes |
|---|---|---|
| POST | `/auth/signup` `{name,email,phone,password}` | only the fixed admin email gets admin; others teacher |
| POST | `/auth/login` `{identifier,password}` | email or phone |
| POST | `/auth/forgot` `{email}` | `devToken` only when `NODE_ENV != production` |
| POST | `/auth/reset` `{token,newPassword}` | |
| GET | `/me`, `/users/me` | includes `pinResetRequired` |
| POST | `/fcm/register` `{token,platform?,deviceModel?,appVersion?}` | device token per user, stored, never echoed back |
| POST | `/fcm/unregister` `{token}` | remove this device (logout) |
| POST | `/users/me/fcm-token` `{token}` | legacy alias of `/fcm/register` |
| POST | `/users/me/pin-reset-done` | clears `pinResetRequired` after client clears local PIN |
| POST | `/support/messages` `{message,deviceModel,osVersion,appVersion}` | contact message, status open |
| POST | `/support/tickets` `{category,description,screenshotBase64?,screenshotUrl?,device...}` | category bug/crash/payment/suggestion/other; screenshot capped ~2 MB |
| POST | `/activity/events` `{type,description?,meta?,device...}` | type app_open/app_close/login/student_added/student_deleted/fee_collected/batch_changed; credential keys stripped from meta |
| GET | `/dashboard?year=` | totals + top pending list |
| GET/POST | `/students?year=&q=&status=` | status: active/inactive/all/pending/paid |
| GET/PUT/DELETE | `/students/:id` | DELETE is a soft delete (history kept) |
| GET | `/students/:id/ledger?year=` | rows + totals + formula + payments |
| POST | `/collect` `{studentId,amount,method,utr?}` | method: cash/upi_qr/shree_hari_pay |
| GET | `/payments?year=&studentId=` | history, newest first |
| GET | `/pending?year=` | sorted by overdue days, descending |
| GET | `/reports?year=` | byMonth, byClass, totals, percentCollected (of due till today) |
| GET/PUT | `/fee-structure?year=` | suggestion only |
| POST | `/import/preview`, `/import/confirm` | `{year, rows[]}` or `{year, csv}` |
| POST | `/import/ocr` | demo-labelled extraction until `OCR_API_KEY` + provider are wired |
| POST | `/promote` `{fromYear,toYear}` | |
| GET/PUT | `/settings` | UPI ID, holder name, language, dark mode, server URL |
| GET/PUT | `/admin/controls` | admin: announcement, maintenance, force update, current year, gateway URL |
| GET | `/admin/users`, PUT `/admin/users/:id/role` | admin; promoting a non-admin email or demoting the admin = 403 `SINGLE_ADMIN_ONLY` |
| POST | `/admin/users/:id/force-password-reset` | admin: hashed 1-hour token + sessions invalidated; `{ok,emailHook}` only |
| POST | `/admin/users/:id/force-pin-reset` | admin: sets `pinResetRequired` (client clears local PIN) |
| GET | `/admin/support?status=open\|resolved` | admin: messages + tickets, newest first (no screenshot blobs) |
| GET | `/admin/support/:kind/:id` | admin: detail (kind messages/tickets; includes screenshot) |
| POST | `/admin/support/:kind/:id/resolve` | admin |
| POST | `/admin/support/:kind/:id/reply` `{message}` | admin; stored + push to the user |
| GET | `/admin/activity/users` | admin: name, email, lastSeen, lastDevice, totalLogins |
| GET | `/admin/activity/users/:id` | admin: timeline, newest first |
| POST | `/admin/notifications` `{title,body,target:"all"\|"specific"+targetEmail\|userId\|email}` | admin: FCM v1 push if configured, else honest queued status |
| GET | `/admin/notifications` | admin: history, newest first |
| POST | `/admin/app-config` | admin: update latest/min-supported version, update + maintenance messages (EN/GU), updateUrl, maintenanceMode |
| GET | `/admin/backup` | admin: JSON download (no password hashes/FCM tokens/screenshots) |
| GET | `/admin/gateway` | admin: Online Payments config + totals by method |
| GET | `/app-config` | public: announcement, maintenance(+Mode/messages/ETA), force update, latest/min-supported version, update messages (EN/GU), updateUrl, current year |
| GET | `/health` | public |

## Files

```
api/index.js        Vercel serverless entry
src/app.js          all routes + request handling
src/domain.js       ledger / pending / allocation / CSV (pure, tested)
src/auth.js         scrypt passwords + HMAC tokens
src/store.js        Turso/libSQL or local JSON file or in-memory (tests)
src/local.js        local dev server (npm start)
scripts/seed.js     demo seed (npm run seed)
test/server.test.js node --test suite (auth + single-admin, ledger, collect,
                    import, year isolation/read-only, role guard, fee
                    structure, dashboard/pending/reports/settings/promote,
                    support, activity, notifications/FCM, app-config,
                    force resets, error shape)
vercel.json         /api/(.*) rewrite (do not change to exact /api)
.env.example        SESSION_SECRET, TURSO_*, GATEWAY_URL, OCR_API_KEY,
                    FIREBASE_SERVICE_ACCOUNT, SMTP_*,
                    APP_RESET_URL, PORT
```
