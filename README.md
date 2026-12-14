<div align="center">

# TuitionPay

### Tuition fees, without the notebook.

**A free, open-source fees-management app for small tuition classes** —
students, month-wise pending ledger, UPI QR collection, receipts,
reminders and an admin panel, in **English + Gujarati**.

[![License: MIT](https://img.shields.io/badge/License-MIT-green.svg)](LICENSE)
[![Kotlin](https://img.shields.io/badge/Kotlin-Android-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-UI-4285F4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/compose)
[![Node.js](https://img.shields.io/badge/Node.js-Server-339933?logo=nodedotjs&logoColor=white)](https://nodejs.org)
[![PRs Welcome](https://img.shields.io/badge/PRs-welcome-brightgreen.svg)](#contributing)

[Why](#why-tuitionpay) · [Features](#features) · [Quick Start](#quick-start) ·
[Self-Hosting](#self-hosting-guide) · [Architecture](#architecture) ·
[Contributing](#contributing)

</div>

---

## Why TuitionPay?

Small tuition classes still run on a paper notebook: fees written by
hand, pending amounts worked out from memory, and one lost notebook
away from losing the whole record. TuitionPay replaces that notebook
with a proper app — while staying simple enough for a teacher who has
never used accounting software.

- **No hardcoded fees.** Every class and every student can have a
  different fee, set by the teacher. Nothing is fixed in code.
- **Pending you can trust.** A month-wise ledger shows exactly what is
  due, paid and pending — future months never count as pending.
- **Parents pay by QR.** The amount is pre-filled in the QR, so there
  is nothing to type and nothing to mistype.
- **Your data, your server.** Self-host everything: your database,
  your deployment, your admin account. No third party holds your
  students' data — or your money.

## Features

| Area | What you get |
| --- | --- |
| **Students** | Class-wise (Std 1–12) student list, add/edit, search, per-student custom fee and discount, academic years kept separate, promote to next year |
| **Fees ledger** | Month-wise due / paid / pending with due dates, Paid · Partial · Pending · Overdue status, advance payments and opening balance |
| **Collect fee** | UPI QR with the amount pre-filled, or cash; oldest pending month settled first; overpayment blocked |
| **Receipts** | Numbered receipts showing month allocation and balance after payment; share on WhatsApp, as PDF or as an image |
| **Reminders** | Total-pending view with one-tap WhatsApp reminder and call per student |
| **Import** | Bulk-add a whole class from a notebook list, Excel/CSV with preview, duplicate warnings and row-level error highlighting |
| **Reports** | Month-wise and class-wise collection reports with charts |
| **Admin panel** | User activity, support tickets with replies, send notifications, maintenance mode, app-update control, force password/PIN reset |
| **Notifications** | Optional Firebase push — admin messages, support alerts and maintenance notices arrive even when the app is closed |
| **App** | English + Gujarati (Gujarati by default), dark mode, optional app-lock PIN, backup export/restore, offline-friendly local data with server sync |
| **Payment safety** | A pending-payment reminder: if a QR was shown but never confirmed, the app asks on next open — *paid, not paid, or cancel* — so no fee is lost or double-counted |

### Screens at a glance

| Tab | Purpose |
| --- | --- |
| **Home** | Today's collection, this month's summary, pending highlights, quick actions |
| **Students** | Class-wise groups with fee and due amount per student |
| **Collect Fee** | Pick student → amount → UPI QR / cash → confirm → receipt |
| **History** | Every payment, grouped by date, searchable, with receipt detail |
| **More** | Pending list, reports, batches, fee structure, import, settings, admin panel |

## Architecture

```mermaid
flowchart LR
    subgraph Phone["Teacher / Admin phone"]
        APP["TuitionPay Android app<br/>Kotlin + Jetpack Compose"]
    end
    subgraph SelfHosted["Your self-hosted backend"]
        API["Node.js API<br/>(Vercel)"]
        DB[("Turso / libSQL<br/>database")]
    end
    PARENT["Parent<br/>any UPI app"]
    FCM["Firebase Cloud Messaging<br/>(optional)"]

    APP -- "HTTPS · login, sync,<br/>activity, support" --> API
    API --> DB
    PARENT -- "scans amount-filled QR,<br/>pays teacher's UPI ID directly" --> APP
    API -- "push notifications" --> FCM
    FCM -- "delivers even when<br/>app is closed" --> APP
```

Money never passes through the app or the server: parents pay the
teacher's own UPI ID directly, and the teacher confirms receipt with
the UTR. There is no payment gateway and no funds are held anywhere.

## Tech Stack

| Layer | Technology |
| --- | --- |
| Android app | Kotlin, Jetpack Compose, Material 3 |
| Server | Node.js (built-in `http`, no framework), deployed on Vercel |
| Database | Turso / libSQL (local JSON file fallback for development) |
| Push notifications | Firebase Cloud Messaging, HTTP v1 (optional) |
| Languages | English + Gujarati, switchable in-app |
| License | MIT |

## Quick Start

Run the server locally in under a minute:

```bash
git clone https://github.com/Tirthkapatel/TuitionPay.git
cd TuitionPay/server
npm install
npm start          # http://localhost:4000  (local JSON storage)
npm test           # run the test suite
```

Then build the Android app:

```bash
cd ../android
cp local.properties.example local.properties   # fill in your values
./gradlew assembleRelease
```

The APK is produced at
`android/app/build/outputs/apk/release/`.

## Self-Hosting Guide

You run your own copy end to end: your database, your server, your
admin account. Nothing in this repo points at anyone else's server.

### 1. Database (Turso)

1. Create a free database at [turso.tech](https://turso.tech).
2. Note its URL (`libsql://…`) and create an auth token.

### 2. Server (Vercel)

1. Import this repo into [Vercel](https://vercel.com) and set the
   root directory to `server`.
2. Add the environment variables from the table below
   (see also [`server/.env.example`](server/.env.example)).
3. Deploy, then check `https://<your-project>.vercel.app/api/health`.

### 3. Android app

1. Copy `android/local.properties.example` to
   `android/local.properties` and fill in your values (table below).
2. Build with `./gradlew assembleRelease` or Android Studio.
3. Release signing (recommended): create your own keystore and
   `keystore/keystore.properties` — see
   `keystore/keystore.properties.example`. Without it, the release
   build uses the debug key. **Keep your keystore private and backed
   up** — losing it means users must uninstall before updating.

### 4. Push notifications (optional, Firebase)

1. Create a project at
   [console.firebase.google.com](https://console.firebase.google.com),
   add an Android app with package `com.tuitionpay.app`, download
   `google-services.json` into `android/app/` and rebuild.
2. Project settings → Service accounts → *Generate new private key*.
   Put that JSON (as one line) in the Vercel env var
   `FIREBASE_SERVICE_ACCOUNT`. Never commit it to git.
3. Without Firebase everything still works — admin notifications
   simply show in-app when the app is opened.

### 5. First run

Sign up in the app with your `ADMIN_EMAIL` to get the admin account;
every other signup becomes a teacher. Set your UPI ID under
**Settings → Payment Settings** so parents can pay by QR.

## Configuration

### Server environment variables

| Variable | Required | Purpose |
| --- | --- | --- |
| `ADMIN_EMAIL` | Yes | The single admin account email (must match the app) |
| `SESSION_SECRET` | Yes | Long random string used to sign login tokens |
| `TURSO_DATABASE_URL` | Production | Turso database URL (`libsql://…`) |
| `TURSO_AUTH_TOKEN` | Production | Turso auth token |
| `FIREBASE_SERVICE_ACCOUNT` | Optional | Firebase service-account JSON, one line — enables push |
| `SMTP_HOST`, `SMTP_PORT`, `SMTP_USER`, `SMTP_PASS`, `SMTP_FROM` | Optional | Password-reset email |
| `APP_RESET_URL` | Optional | Base link appended to reset tokens |
| `OCR_API_KEY` | Optional | Notebook-scan OCR provider key |
| `PORT` | Local dev | Server port (default `4000`) |

Without the Turso variables the server falls back to a local JSON
file — convenient for development, not for production.

### App configuration (`android/local.properties`)

| Key | Purpose |
| --- | --- |
| `sdk.dir` | Path to your Android SDK |
| `ADMIN_EMAIL` | Same admin email as the server |
| `SERVER_URL` | Your deployed server URL, e.g. `https://your-project.vercel.app` |
| `CLASS_NAME_EN` / `CLASS_NAME_GU` | Your class name, shown in the app |

## Project Structure

```text
TuitionPay/
├── android/                 # Kotlin + Jetpack Compose app
│   ├── app/src/main/        #   UI, screens, local data, sync, push
│   └── local.properties.example
├── server/                  # Node.js API (Vercel-ready)
│   ├── api/                 #   serverless entry point
│   ├── src/                 #   routes, store, FCM sender
│   ├── test/                #   test suite (npm test)
│   └── .env.example
├── keystore/                # signing config template (your key stays private)
├── LICENSE
└── README.md
```

## Security Notes

- **No secrets in this repo.** API keys, tokens, keystores,
  `google-services.json` and `.env` files are git-ignored and must
  stay that way. Secrets belong in Vercel environment variables,
  `local.properties`, or your keystore folder — never in git, chat or
  logs.
- **One admin, by design.** Only the configured `ADMIN_EMAIL` can ever
  be admin; there is no role picker and no way to promote another
  account from the app.
- **Passwords and PINs are never readable** — not by teachers, not by
  the admin. They are stored hashed; the admin can only force a reset.
- **Payments are manual-confirm.** The app never marks a fee paid on
  its own: the teacher checks the money arrived and enters the UTR.
  No gateway, no pooled funds, nothing to reconcile with a provider.
- Found a security issue? Please open an issue describing the problem
  **without** posting any real credentials or student data.

## Roadmap

- [ ] Play Store release build and listing
- [ ] Real notebook-photo OCR (currently a clearly labelled demo
      extraction until an OCR key is configured)
- [ ] More languages beyond English + Gujarati
- [ ] Automated fee reminders on a schedule
- [ ] Screenshots and a demo video in this README

Ideas and pull requests for any of these are welcome.

## Contributing

Contributions are welcome — bug reports, fixes, translations and
features alike.

1. Fork the repo and create a branch for your change.
2. Keep the app's ground rules: English + Gujarati copy, fees never
   hardcoded, no false success states, text labels on important
   buttons.
3. Run `npm test` in `server/` and make sure the Android app builds.
4. Open a pull request describing what changed and why.

Please never include real student data, UPI IDs, API keys or other
secrets in issues, commits or screenshots.

## License

Released under the [MIT License](LICENSE) — free to use, modify and
self-host, including commercially.

## Author

Made by **Tirth Kapatel**.

If TuitionPay helps your classes, a star on this repo is appreciated.
