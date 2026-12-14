# TuitionPay

Open-source tuition fees management app: Android app (Kotlin + Jetpack
Compose, English + Gujarati) with a small Node.js server. Made for small
tuition classes that still keep fees in a paper notebook.

Features: students class-wise, month-wise pending ledger, collect fee by
UPI QR (amount pre-filled, manual UTR confirm) or cash, receipts
(WhatsApp/PDF/image), pending reminders, reports, academic years,
notebook/CSV import, admin panel (user activity, support tickets,
notifications, maintenance, app update), optional Firebase push
notifications that arrive even when the app is closed.

## Self-host setup

You run your own copy: your database, your server, your admin account.
Nothing points at anyone else's server.

### 1. Server (Turso + Vercel)

1. Create a free database at [turso.tech](https://turso.tech). Note its
   URL (`libsql://...`) and create an auth token.
2. Deploy the `server/` folder to [Vercel](https://vercel.com) (import
   this repo, set root directory to `server`).
3. In Vercel project settings, add environment variables (see
   `server/.env.example`):
   - `ADMIN_EMAIL` — the one admin account email (only this email is admin)
   - `SESSION_SECRET` — a long random line you make up
   - `TURSO_DATABASE_URL`, `TURSO_AUTH_TOKEN` — from step 1
   - Optional: `FIREBASE_SERVICE_ACCOUNT` (push), SMTP vars (reset email)
4. Redeploy. Check `https://<your-project>.vercel.app/api/health`.

Local dev: `cd server && npm install && npm start` (uses a local JSON
file if Turso vars are unset), `npm test` runs the test suite.

### 2. Android app

1. Copy `android/local.properties.example` to `android/local.properties`
   and set:
   - `ADMIN_EMAIL` — same email as the server
   - `SERVER_URL` — your Vercel URL, e.g. `https://your-project.vercel.app`
   - `CLASS_NAME_EN` / `CLASS_NAME_GU` — your class name
2. Build: `cd android && ./gradlew assembleRelease`
   (Android Studio works too.) The APK is in
   `android/app/build/outputs/apk/release/`.
3. Release signing (optional but recommended): create your own keystore
   and `keystore/keystore.properties` — see
   `keystore/keystore.properties.example`. Without it the release build
   uses the debug key. Keep your keystore private and backed up; losing
   it means users must uninstall to update.

### 3. Push notifications (optional, Firebase)

1. Create a project at [console.firebase.google.com](https://console.firebase.google.com),
   add an Android app with package `com.tuitionpay.app`, download
   `google-services.json` into `android/app/` and rebuild.
2. Project settings → Service accounts → Generate new private key. Put
   that JSON (one line) in the Vercel env var `FIREBASE_SERVICE_ACCOUNT`.
   Never commit it to git.
3. Without Firebase everything still works; admin notifications show
   in-app when the app is opened.

### First run

Sign up in the app with your `ADMIN_EMAIL` to get the admin account.
Every other signup is a teacher. Set your UPI ID in
Settings → Payment Settings so parents can pay by QR.

## Notes

- Fees are never hardcoded; the teacher sets them per class/student.
- Online payment confirmation is manual (teacher checks payment, enters
  UTR). There is no payment gateway and no money is held by the app.
- Secrets live only in env vars / `local.properties` / keystore files,
  all git-ignored. Never commit them.

## License

MIT — see [LICENSE](LICENSE). Made by Tirth Kapatel.
