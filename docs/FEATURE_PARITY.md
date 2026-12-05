# Chiroot TV — Feature Parity Checklist (website → TV)

Sumber: repo `Chiroot-Website` (`Main.html`, `welcome.html`, `js/app.js`, `js/welcome.js`).
Status: `TODO` = belum dikerjakan · `WIP` · `DONE` · `N/A` (alasan dicatat).
Kolom "TV" merujuk layar/kontrol native (bukan WebView).

## Autentikasi & akun

| # | Fitur website | Implementasi TV | Status |
|---|---|---|---|
| A1 | Google sign-in (PKCE, `welcome.html`) | Layar Login: tombol Google via Custom Tab/loopback hanya bila konfigurasi OAuth TV tersedia — **tidak mengarang client ID**; QR jadi jalur utama | TODO |
| A2 | QR login device baru (create → scan → approve → claim → verify) | Splash → Login TV: QR + pair code + countdown, realtime WS + polling fallback, klaim sesi | TODO |
| A3 | Session restore (`chiroot_auth_v1`) + refresh token | Penyimpanan secure (EncryptedSharedPreferences), auto-refresh `/auth/v1/token` | TODO |
| A4 | Logout (`/auth/v1/logout`) | Settings → Akun → Keluar | TODO |
| A5 | Multi-account switch (`chiroot_accounts`) | Settings → Akun → daftar akun tersimpan + pindah akun | TODO |
| A6 | Expired/cancelled QR handling, retry | State expired/cancelled + tombol Muat Ulang QR | TODO |
| A7 | Gate tanpa sesi → welcome | Gate: tanpa sesi selalu di layar Login | TODO |

## Musik & browsing

| # | Fitur website | Implementasi TV | Status |
|---|---|---|---|
| B1 | Songs (lagu publik, search title/owner, sort, paginasi 24) | Layar **Songs**: grid artwork + search + sort + load-more (DPAD) | TODO |
| B2 | Discover tab Lagu (rekomendasi publik) | Layar **Discover**: featured card + rail | TODO |
| B3 | Discover tab Playlist (search/sort playlist publik) | Discover: rail/kartu playlist publik | TODO |
| B4 | My Songs (lagu milik sendiri, `owner_id`) | **My Songs**: bagian Uploads | TODO |
| B5 | Liked Songs (`song_likes`) | My Songs: kartu Liked + daftar | TODO |
| B6 | Playlist milikku (RPC `playlist_my_playlists`) | My Songs: rail Playlist Kamu + layar Playlist (grid) | TODO |
| B7 | Detail playlist (detail_info, contributors, items) | Layar **Playlist Detail**: cover, judul, daftar lagu | TODO |
| B8 | Buat/edit playlist (nama, visibilitas) | Dialog TV-friendly (form sederhana via DPAD) | TODO |
| B9 | Playlist kolaboratif (members, undangan 7 hari, `join.html`) | Playlist Detail → Bagikan: tampilkan tautan undangan (QR/tombol salin ke HP via sync) | TODO |
| B10 | Ganti cover playlist (`playlist_set_cover`, JPG/PNG ≤20MB) | via paired-phone handoff (upload gambar dari HP) — tombol di TV memicu status "buka HP" | TODO |
| B11 | Empty states & error state setiap layar | Wajib per layar | TODO |

## Player & queue

| # | Fitur website | Implementasi TV | Status |
|---|---|---|---|
| C1 | Play/pause/next/prev, progress, durasi | Media3/ExoPlayer + Now Playing + mini-player bar | TODO |
| C2 | Seek (progress bar) | DPAD left/right pada progress + seek bar fokus | TODO |
| C3 | Shuffle & repeat (off/all/one) | Tombol toggle di player, state ikut tersinkron remote | TODO |
| C4 | Volume slider | Volume stream TV (AudioManager) + kontrol dari HP | TODO |
| C5 | Queue lokal (tambah, clear, urutan) | Layar **Queue**: current/next/upcoming, add/remove/reorder | TODO |
| C6 | Add to Queue dari Songs/Discover/Playlist/liked | Aksi long-press/ tombol menu pada kartu lagu | TODO |
| C7 | Restore state player saat app dibuka (`gramophone_state_v2`) | Restore queue+index terakhir **tanpa autoplay** tanpa consent | TODO |
| C8 | Error playback (buffer, URL expired, codec) | Retry + pesan + skip otomatis setelah N gagal | TODO |
| C9 | Lagu URL-only (`audio_path` http langsung) vs storage path | Resolver seperti `songAudioUrl()` | TODO |

## Interaksi sosial

| # | Fitur website | Implementasi TV | Status |
|---|---|---|---|
| D1 | Share lagu (link `?song=<id>`) | Dialog share: tampilkan URL + QR besar agar di-scan HP | TODO |
| D2 | Share poster SVG (redraw/download) | N/A di TV — tombol "kirim ke HP" via remote channel (opsional fase polish) | N/A (handoff) |
| D3 | Tambah ke playlist (picker) | Dialog pilih playlist dari `playlist_my_playlists` | TODO |
| D4 | Like/Unlike (`song_likes`) | Aksi Like pada kartu & Now Playing; optimistic + rollback | TODO |

## Upload & pengelolaan lagu

| # | Fitur website | Implementasi TV | Status |
|---|---|---|---|
| E1 | Tambah lagu (MP3 ≤25MB, cover, meta, validasi) | **Paired-phone handoff**: tombol "Tambah Lagu" di TV membuka status instruksi; file dipilih/diupload dari HP (kamera/ storage HP tidak ada di TV). Fallback: TV file picker bila launcher sediakan (documented) | TODO |
| E2 | Edit / hapus lagu sendiri | Dialog edit meta (DPAD) + konfirmasi hapus | TODO |
| E3 | Publish visibility private/public | Toggle di dialog edit | TODO |

## Settings

| # | Fitur website | Implementasi TV | Status |
|---|---|---|---|
| F1 | Akun (info, ganti akun, logout) | Settings → Akun | TODO |
| F2 | Tema dark/light/system (`user_settings`) | Settings → Tampilan (TV tetap dark-first; theme ikut akun) | TODO |
| F3 | Display mode gramophone/cover | Settings → Tampilan | TODO |
| F4 | Scanner QR (approve device lain) | N/A di TV (TV tidak punya kamera) — peran scan di HP | N/A |
| F5 | **Perangkat & Sinkronisasi** (status remote HP, unpair) | Settings → Perangkat & Sinkronisasi: daftar HP terpasang, status koneksi, last-sync, cabut akses | TODO |
| F6 | Patch notes / versi app | Settings → Tentang Chiroot (versi, lisensi, diagnostics) | TODO |
| F7 | Recap statistik (`recap_*`, `play_events`) | N/A prioritas — bisa di About (fase polish, opsional) | N/A |

## Infra & launcher

| # | Item | Status |
|---|---|---|
| G1 | Leanback launcher category + banner 320×180 + icon adaptive (logo bintang asli) | TODO |
| G2 | Muncul di Apps row sebagai "Chiroot" (klaim placement = keputusan launcher TV, bukan app) | TODO (dokumentasi) |
| G3 | Navigasi DPAD penuh + focus state lime glow di semua layar/dialog | TODO |
| G4 | Adaptif 1280×720 & 1920×1080 | TODO |
| G5 | Network failure / token expiry / reconnect handling | TODO |

## Tidak dibawa ke TV (alasan)

| Fitur | Alasan |
|---|---|
| Discord Rich Presence + companion | Butuh PC companion; tidak relevan TV |
| Bluetooth headset picker | TV pakai audio output bawaan |
| Backup/Restore ZIP 300MB | Lebih praktis dari HP; handoff opsional |
| Share poster SVG download | Konsumsi visual di HP/social |
| Guest mode | Website sudah tidak punya mode guest |
