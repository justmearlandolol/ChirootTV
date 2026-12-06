# Chiroot TV — Phase 3 Milestone A + B: Laporan Build & Verifikasi

Tanggal verifikasi: 2026-12-04 · Branch: `arena/c647bbaa-chiroottv` · CI: GitHub Actions

---

## 1. Status Gradle Build — ✅ GREEN (terverifikasi CI)

| Run | Job | Hasil |
|---|---|---|
| `47456414965` (terakhir) | Build & unit test | ✅ success — `./gradlew --no-daemon assembleDebug testDebugUnitTest` |
| `47456414965` | Emulator screenshots | ✅ success — API29 x86_64 (KVM), APK terinstall,3 screenshot |
| Riwayat hijau lain | `47418124527`, `47433680477`, `47447495977`, `47450531595`, `47453669732`, `47455116991` | ✅ |

- **Unit test**:3 test class lulus — `CryptoTest` (SHA-256/B64URL), `SessionTest` (bentuk JSON session = website), `QrUrlTest` (kontrak payload QR `<sid>.<code>#/settings`).
- **Artifact**: `chiroot-tv-debug-apk` (`app/build/outputs/apk/debug/app-debug.apk`), `unit-test-report`, `ui-screenshots`, `logcat`.
- Build config: AGP 8.5.2 · Gradle 8.7 · compileSdk/targetSdk 34 · minSdk 24 · Java 17 · namespace+applicationId `id.my.chiroot.tv`.

## 2. Struktur Proyek

```
ChirootTV/
├── .github/workflows/android-ci.yml   # Build+unit test + emulator screenshots + publish branch ci-screenshots
├── settings.gradle / build.gradle / gradle.properties / gradlew(+bat) / gradle/wrapper/
├── app/
│   ├── build.gradle                   # desugar_jdk_libs, media-free (Phase A), deps: appcompat, security-crypto, okhttp, zxing
│   ├── src/main/AndroidManifest.xml   # LEANBACK_LAUNCHER, no-touchscreen, intent-filter chiroottv://auth-callback, .ChirootApp
│   ├── src/main/java/id/my/chiroot/tv/
│   │   ├── ChirootApp.java            # pre-warm Keystore di background thread (anti ANR hitam)
│   │   ├── ui/SplashActivity.java     # restore sesi async + min-tampil3s + panel error/retry
│   │   ├── ui/LoginActivity.java      # QR session + pair code + timer + D-pad focus awal
│   │   ├── ui/AuthCallbackActivity.java  # exchange PKCE chiroottv:// (off main thread)
│   │   ├── ui/MainActivity.java       # placeholder signed-in (milestone berikutnya: playback+remote)
│   │   ├── auth/{Session,SessionStore,AuthManager,QrLoginManager,GoogleLogin}.java
│   │   ├── net/{Http,Supabase}.java   # REST + Auth Supabase (kontrak identik website)
│   │   ├── realtime/PhoenixRealtime.java # WS Phoenix: join/heartbeat/reconnect backoff (protokol qr.js)
│   │   └── util/{Crypto,QrEncoder}.java
│   ├── src/main/res/                  # theme gelap #0B0B0F, palet aksen #D8FF7A, layout3 aktivitas,
│   │                                  # drawables, mipmap ic_launcher (5 densitas) + tv_banner (mdpi/xhdpi)
│   └── src/test/java/...              #3 unit test
├── tools/generate_assets.py           # generator aset dari favicon.svg resmi (bendera Chiroot)
├── docs/                              # PHASE1_AUDIT, FEATURE_PARITY, SYNC_PROTOCOL, MIGRATION_REVIEW,
│   │                                  # assets/logo-{512,1024}.png, screenshots/ (3 shot)
├── migrations/20261204000000_chiroot_tv_remote_sync.sql   # REVIEWED + DIPERBAIKI, TIDAK dieksekusi
└── README.md
```

Total file:61 (termasuk wrapper jar + aset PNG).

## 3. Daftar File Kunci Aplikasi (Java — pure, tanpa Kotlin/WebView)

| File | Peran |
|---|---|
| `ChirootApp.java` | Pre-warm Keystore di background (perbaikan crash startup) |
| `ui/SplashActivity.java` | Session restore async, min splash3s, retry panel |
| `ui/LoginActivity.java` | QR login UI, pair code, countdown180s, focus D-pad awal |
| `ui/AuthCallbackActivity.java` | Callback OAuth custom-scheme (PKCE exchange) |
| `ui/MainActivity.java` | Landing setelah login (stub untuk milestone C+) |
| `auth/SessionStore.java` | EncryptedSharedPreferences + fallback (MasterKeys API aman) |
| `auth/AuthManager.java` | restore/refresh60s margin/PKCE exchange/verify magiclink/logout — kontrak Main.html |
| `auth/QrLoginManager.java` | RPC `qr_login_client_create` → Phoenix realtime `realtime:qr-login-<sid>` + poll3.2s fallback |
| `auth/GoogleLogin.java` | Authorize URL provider=google + S256 PKCE (paritas welcome.js) |
| `realtime/PhoenixRealtime.java` | phx_join/heartbeat25s/backoff900ms×2^n, payload `data.record||record` |
| `net/Supabase.java` | URL+key dari BuildConfig (tanpa service-role), endpoint auth/v1 |
| `util/Crypto.java` | sha256-hex + Base64URL (claim_secret_hash, code_challenge) |

## 4. Screenshot (terverifikasi piksel — emulator API29,1920×1080, density320)

| File | Isi | Bukti verifikasi |
|---|---|---|
| `docs/screenshots/shot-1-splash.png` | **Splash**: logo Chiroot, progress bar lime, "Memulihkan sesi…" |0 px putih; lime terpusat (logo) |
| `docs/screenshots/shot-2-login-qr.png` | **Login + QR aktif**: judul, instruksi, kode keamanan **NJHE**, timer **02:55**, status "Menungi dipindai dari HP…", tombol Google + Muat Ulang, QR terender |288rb px putih = kartu QR di pane kanan; pair code dari RPC Supabase asli |
| `docs/screenshots/shot-3-login-focus.png` | Login dengan **D-pad focus berpindah** (keyevent DPAD_RIGHT) | bbox diff `(79,492)-(562,864)` = baris tombol |

Juga tersedia otomatis di branch **`ci-screenshots`** (`screenshots/*.png`, di-update tiap run CI).

## 5. Status Login

### QR Login — ✅ BERFUNGSI sampai tahap menunggu scan (tanpa konfigurasi apa pun)
Terverifikasi di CI emulator:
1. `qr_login_client_create` dipanggil ke Supabase asli → session_id + **pair code "NJHE"** + timer180s tampil.
2. QR berisi payload kontrak website `https://chiroot.my.id/Main.html?qr=<sid>.<scan_code>#/settings` (dicek unit test + terender).
3. Phoenix WS realtime join ke `realtime:qr-login-<sid>` + fallback poll3.2s berjalan.
4. Tahap **scan oleh HP + approve** memerlukan perangkat fisik — belum diuji end-to-end di CI (jujur: butuh uji manual dengan HP).

### Google Login — ⚠️ KODE SIAP, BELUM BISA DIUJI END-TO-END (butuh1 langkah owner)
- Alur sudah diimplement paritas website: authorize URL `provider=google` + `code_challenge` S256, callback `chiroottv://auth-callback`, exchange `grant_type=pkce`, session format identik Main.html.
- **Belum bisa diuji** karena redirect custom-scheme belum didaftarkan di Supabase Auth (lihat §6). Setelah didaftarkan, uji login Google bisa dilakukan manual di perangkat.

## 6. Konfigurasi yang Dibutuhkan Owner (sisa untuk A+B)

| # | Item | Untuk | Status |
|---|---|---|---|
|1| Tambah redirect URL **`chiroottv://auth-callback`** di Supabase Dashboard → Auth → URL Configuration → Redirect URLs | Google login | **Belum — satu-satunya blocker Google login** |
|2| (Opsional) Uji manual: scan QR dari HP Chiroot yang sudah login | QR login end-to-end | Menunggu perangkat fisik |

QR login **tidak butuh konfigurasi apa pun**.

## 7. Catatan Jujur / Batasan

- **Milestone C+ belum dimulai** (sesuai gating): playback Media3, remote-sync protocol, UI layar utama penuh = tahap berikutnya setelah A+B diterima.
- **Migration SQL tidak dieksekusi** (perintah eksplisit) — hanya direview & diperbaiki di file (`docs/MIGRATION_REVIEW.md`, R1–R7).
- Emulator CI = AOSP phone image (bukan TV image) karena hanya image google_apis x86_64 yang tersedia di runner; orientasi dipaksa landscape — perilaku D-pad/fokus terbukti via keyevent.
- Crash awal (InflateException baris103, hang Keystore di main thread) sudah diperbaiki dan terverifikasi lewat run CI hijau + screenshot baru.
- Website & APK HP tidak tersentuh (repo terpisah; tidak ada perubahan produksi).
