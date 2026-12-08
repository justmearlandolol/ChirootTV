# Chiroot TV

Native Android TV application (pure Java) untuk ekosistem Chiroot — musik di layar besar, dengan **HP sebagai remote real-time**. Bukan WebView/wrapper: UI native, playback Media3, integrasi Supabase (Auth/REST/Realtime) yang sama dengan website & APK HP.

> Status: **Phase 1 (Discovery & Audit) selesai** · **Phase 3 Milestone A + B selesai & terverifikasi build** — lihat `docs/`.
> Build GitHub Actions: **GREEN** (`assembleDebug` + unit tests + emulator screenshots).
> Screenshot UI: branch **`ci-screenshots`** (di-update otomatis tiap run CI).

## Dokumen

| File | Isi |
|---|---|
| [`docs/PHASE1_AUDIT.md`](docs/PHASE1_AUDIT.md) | Audit teknis: config Supabase, alur QR login + realtime yang sudah ada, blocker lingkungan, inventaris fitur. |
| [`docs/FEATURE_PARITY.md`](docs/FEATURE_PARITY.md) | Checklist pemetaan fitur website → layar/interaksi TV. |
| [`docs/SYNC_PROTOCOL.md`](docs/SYNC_PROTOCOL.md) | Protokol pairing & sync HP↔TV (state authoritative di TV), katalog command, dan **perubahan wajib di sisi HP**. |
| [`migrations/20261204000000_chiroot_tv_remote_sync.sql`](migrations/20261204000000_chiroot_tv_remote_sync.sql) | Migrasi backend **aditif** (belum dieksekusi — menunggu persetujuan owner). |

## Konfigurasi Supabase (publik, dari source website)

- URL: `https://astuagdezahmuuwjoghf.supabase.co`
- Publishable key: `sb_publishable_NXhR-MquEMwYDrCBPAOgAQ_MZ4BXQlT` (client-side publishable — **bukan** service-role; publik ≠ pengganti RLS)
- Login TV utama: **QR login** (flow yang sama dengan `welcome.html` — realtime `qr_login_sessions` + `qr_login_client_*` RPC + `/auth/v1/verify`)

## Build

Proyek Android Studio (Java, Gradle) akan dibangun lewat **GitHub Actions** (workflow menyusul di fase build): artifact APK diunggah sebagai workflow artifact — tanpa signing secret di repo.

```bash
# lokal (butuh Android Studio + JDK 17):
./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

## Konfigurasi yang dibutuhkan owner (untuk fitur Google login)

QR login **langsung jalan tanpa konfigurasi apa pun** (memakai RPC + Realtime yang sudah ada). Google login butuh satu langkah di dashboard Supabase:

1. Buka **Supabase Dashboard → Project `astuagdezahmuuwjoghf` → Authentication → URL Configuration → Redirect URLs**.
2. Tambahkan: `chiroottv://auth-callback` (skema callback native TV, sudah terdaftar di AndroidManifest via intent-filter).
3. Tanpa langkah ini, tombol Google akan gagal dengan pesan redirect tidak diizinkan (QR login tetap berfungsi).

## Instal ke Android TV (ringkas — panduan lengkap menyusul di fase delivery)

1. Build debug APK (lokal atau unduh artifact GitHub Actions).
2. Transfer ke TV (sideload via ADB: `adb connect <ip-tv>` lalu `adb install app-debug.apk`, atau file manager TV).
3. Aktifkan install dari sumber tidak dikenal bila diminta.
4. Buka **Chiroot** di baris Apps launcher → scan QR dari HP yang sudah login.

## Aturan proyek (dari master prompt)

- Java native saja, tanpa WebView/Kotlin untuk kode aplikasi.
- Jangan merusak website & APK HP yang ada; perubahan backend hanya aditif & idempotent.
- Tanpa service-role key di APK/log/repo.
- Setiap layar wajib bisa dinavigasi remote D-pad dengan focus state yang jelas.
