# Chiroot TV — Phase 1: Discovery & Technical Audit

Tanggal audit: 2026-12-04 · Branch: `arena/c647bbaa-chiroottv` · Base: `d306953`

## 0. Blockers & lingkungan (jujur, diverifikasi)

| Item | Status | Detail |
|---|---|---|
| Live site `chiroot.my.id` / `Main.html` / `welcome.html` | **BLOCKED** | Sandbox hanya boleh akses host GitHub/npm/PyPI. Tidak bisa membuka live site. |
| Sumber pengganti | **OK** | Repo `justmearlandolol/Chiroot-Website` (di-clone) = source of live site (terverifikasi `docs/AUDIT.md`: repo `main` sinkron dengan deploy Vercel `chiroots.vercel.app` → domain `chiroot.my.id`). |
| Source APK HP | **OK (sebagian)** | User menyatakan APK HP dibangun dari repo Chiroot-Website (WebView wrapper). Tidak ada repo native terpisah. Semua logika QR-login/remote ada di JS repo ini. |
| Build lokal (JDK/Gradle/Android SDK) | **BLOCKED** | Tidak ada Java, Gradle, SDK di sandbox; `repo.maven.apache.org` & `dl.google.com` tidak diizinkan. **Jalur build: GitHub Actions** (workflow akan diset di repo ini). |
| Supabase connector | **OK** | Connector Supabase aktif — migrasi additive dapat dieksekusi via connector setelah rencana disetujui. |

## 1. Konfigurasi Supabase (diambil dari source, BUKA tebakan)

Semua nilai publik berikut diambil langsung dari `js/welcome.js`, `Main.html`, dan migrasi SQL:

- **Project URL**: `https://astuagdezahmuuwjoghf.supabase.co`
- **Publishable client key**: `sb_publishable_NXhR-MquEMwYDrCBPAOgAQ_MZ4BXQlT`
  - Prefix `sb_publishable_` → key publik client-side (bukan service-role). Diverifikasi pemakaian: dikirim sebagai header `apikey` pada REST/Auth publik.
- **Auth**: Google OAuth via `/auth/v1/authorize` (PKCE S256), refresh via `/auth/v1/token?grant_type=refresh_token`, verifikasi one-time token via `/auth/v1/verify` (`type=magiclink`) untuk alur QR.
- **Session storage web**: `localStorage["chiroot_auth_v1"]` = `{access_token, refresh_token, expires_at, user:{id,email}}`.
- **Storage buckets**:
  | Bucket | Akses | Fungsi |
  |---|---|---|
  | `chiroot-shared` | public | lagu publish (Discover), path `{owner}/{id}.mp3` |
  | `chiroot-crate` | legacy | crate lama, audio/cover `{uid}/{id}.mp3` |
  | `chiroot-library` | private | library pribadi (folder per owner) |
- **Tabel publik yang dipakai klien**: `songs`, `user_settings`, `crate_tracks`, `profiles`, `playlists`, `playlist_items`, `playlist_members`, `playlist_invitations`, `song_likes`, `play_events`, `qr_login_sessions` (Realtime), `chiroot_admins`. Server-only: `qr_login_secrets` (RLS ketat, tidak bisa dibaca klien).
- **RPC klien penting**: `qr_login_client_create|inspect|approve|claim|cancel`, `playlist_my_playlists|add_song|update_item|set_cover|generate_invitation|revoke_invitation|detail_info|contributors`, `recap_*`.

## 2. Alur QR Login + Realtime yang SUDAH ADA (inti "sync real-time device")

Ini satu-satunya realtime sync yang ada saat ini. Dirancang eksplisit untuk **"Chiroot TV & Web"** (`supabase/functions/qr-login`, migrasi `20261201*`).

### State machine (TTL 180 detik)
```
pending ──scan──> scanned ──approve──> approved ──claim──> claimed (selesai)
   │                 │                    │
   └──── cancel ─────┴──> cancelled       └──> expired (TTL habis)
```

### Peran dua sisi
**Sisi TV (device tujuan, MENUNGGU)** — direplikasi persis di app TV:
1. `POST /rest/v1/rpc/qr_login_client_create` `{p_claim_secret_hash: SHA256(claimSecret), p_device_label}` → `{ok, session_id, scan_code, pair_code, expires_at, ttl_seconds}`. `claim_secret` (raw 256-bit) hanya disimpan di sisi TV, tidak pernah dikirim/di-DB.
2. Tampilkan QR berformat URL kanonik: `https://chiroot.my.id/Main.html?qr=<session_id>.<scan_code>#/settings` (fungsi `ChirootQR.buildQrUrl`), plus **pair code** 4 karakter & countdown.
3. Dua mekanisme deteksi status (redundan):
   - **Realtime**: WebSocket mentah Phoenix protocol ke `wss://<proj>/realtime/v1/websocket?apikey=...&vsn=1.0.0`, join topic `realtime:qr-login-<session_id>` dengan `postgres_changes` `UPDATE` pada `qr_login_sessions` filter `id=eq.<session_id>` (publik, RLS SELECT row non-expired). Heartbeat 25s, reconnect backoff 900ms·2^n (n≤5).
   - **Polling fallback** 3,2 detik: `qr_login_client_claim {p_session_id, p_claim_secret}` → `{status}`; saat `claimed` mengembalikan `{token_hash, email}` (sekali pakai).
4. Tukar token: `POST /auth/v1/verify {type:"magiclink", token_hash}` → `{access_token, refresh_token, expires_in, user}` → simpan sesi.

**Sisi HP (scanner, sudah login)** — sudah ada di website & berjalan di APK:
1. Pindai QR (kamera `BarcodeDetector`/jsQR atau unggah gambar) atau deep-link `?qr=<sid>.<code>` dari kamera native.
2. `qr_login_client_inspect {p_session_id, p_scan_code}` → `{pair_code, device_label, account_email}` (wajib JWT valid).
3. User mencocokkan pair code di layar → `qr_login_client_approve` (atau `qr_login_client_cancel`).

### Bentuk payload QR yang diterima HP (wajib kompatibel)
`ChirootQR.parseQrPayload` menerima: `chiroot-qr:v1:<sid>:<code>` · JSON `{session_id, scan_code}` · URL dengan param `?qr=<sid>.<code>` · polos `<sid>.<code>`. TV akan memakai bentuk URL kanonik (paling kaya konteks) — semua bentuk lain tetap diterima.

### Keamanan yang dipertahankan (jangan dilemahkan)
- Hanya hash SHA-256 `claim_secret`/`scan_code` yang tersimpan; secrets table ≠ akses klien.
- `inspect/approve` wajib `auth.uid()`; `claim` wajib mentah `claim_secret`; token one-time di-wipe atomik.
- Rate-limit per-IP hash, TTL 60–300s (default 180s), purge otomatis baris kedaluwarsa.

## 3. Remote control playback HP → TV: BELUM ADA

Hasil inspeksi seluruh repo (`js/*`, `Main.html`, `supabase/*`): **tidak ada** tabel/channel/RPC untuk pairing remote, sesi playback TV, atau command play/pause/seek antar device. Yang ada hanya realtime QR login. Artinya:

- TV wajib mengimplementasikan **protokol sisi TV** secara lengkap (state authoritative di TV).
- Sisi HP **wajib** ditambahkan modul remote — perintah persisnya didokumentasikan di `docs/SYNC_PROTOCOL.md` (termasuk patch JS siap-pakai untuk website/APK HP). Website/APK lama **tidak boleh rusak**: perubahan bersifat aditif.
- Backend butuh migrasi **aditif** baru (`tv_devices`, `tv_sessions`, `tv_commands`, `tv_remote_grants`) — rencana lengkap + SQL siap di `docs/SYNC_PROTOCOL.md`; **belum dieksekusi**, menunggu persetujuan sebelum apply (aturan prompt: migration plan first).

## 4. Inventaris fitur website (dasar parity checklist)

Route web (`app.js`): `home`, `discover`, `songs`, `liked`, `playlists`, `playlist`, `settings` — plus:
- **Home**: The Crate (crate_tracks), player gramophone, queue lokal (`gramophone_state_v2`), share poster, Bluetooth picker, search.
- **Songs**: daftar lagu publik (`songs WHERE visibility=public`), search (title/owner_name ilike), sort newest/oldest/title, pagination 24.
- **Discover**: 2 tab — Lagu (rekomendasi publik) + Playlist (publik, search/sort).
- **Liked Songs**: `song_likes` join songs.
- **Playlist**: CRUD (`playlists` + `playlist_items`), cover, visibilitas private/public, **kolaboratif** (`playlist_members`, undangan 7 hari via `playlist_generate_invitation` → halaman `join.html`).
- **My Songs / Upload**: tambah lagu (MP3 maks 25 MB, cover JPG/PNG, meta) → storage `chiroot-shared`, edit/hapus; `songs.owner_id`.
- **Share**: salin link `Main.html?song=<id>`, share poster SVG, share undangan playlist.
- **Settings**: akun (ganti akun multi-login `chiroot_accounts`, logout), tema (dark/light/system → `user_settings`), display mode (gramophone/cover), **scanner QR** (approve login device lain), patch notes.
- **Recap**: `play_events` + RPC `recap_*` (statistik tahunan) — prioritas rendah untuk TV.
- **Discord RPC / Bluetooth picker / Backup ZIP 300MB**: tidak relevan TV (didokumentasikan di parity).

Detail pemetaan layar → TV: `docs/FEATURE_PARITY.md`.

## 5. Temuan teknis untuk implementasi TV

1. **REST Supabase dari Java**: pola header standar `apikey` + `Authorization: Bearer <token|publishable>`; refresh token grant; tanpa SDK resmi wajib (OkHttp + org.json sudah cukup dan bebas konflik versi).
2. **Realtime dari Java**: replikasi protokol Phoenix mentah yang sudah terbukti di `qr.js` (join `phx_join`, heartbeat 25s, `postgres_changes` payload `payload.data.record` / `payload.record`) — hindari dependensi client resmi yang butuh Kotlin.
3. **Audio**: `audio_path` bisa URL langsung (`https://…`) atau path storage publik → resolve seperti `songAudioUrl()` di `app.js` (bucket `chiroot-shared` / `chiroot-crate` / URL eksternal).
4. **Referensi visual**: papan UI `image-2.png` (palet `#D8FF7A` aksen, `#0B0B0F` bg, `#141421` surface, `#1F1F2E` card, `#EAEAEA` text, `#9CA3AF` text-secondary; layar Splash/Songs/My Songs/Discover/Settings; logo bintang-mata Chiroot; banner launcher referensi `image-1.png`).
5. **Login TV utama = QR** (sesuai flow asli website). Google OAuth native TV dicatat sebagai pendukung; jangan mengarang client ID.

## 6. Rencana fase berikutnya

- **Phase 2 (arsitektur)**: struktur proyek Java, peta layar, layer repositories/player/auth/sync, protokol pairing — ada di `docs/SYNC_PROTOCOL.md` §Arsitektur.
- **Phase 3**: milestone A (Gradle + manifest + aset logo + tema) → B (splash + QR login) → C (Songs/My Songs/Discover/Playlists/Settings) → D (Media3 + Now Playing) → E (queue/share) → F (pairing + sync) → G (DPAD/focus) → H (polish).
- **Phase 4/5**: checklist uji, GitHub Actions build APK, README install-TV.
