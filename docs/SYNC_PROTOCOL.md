# Chiroot TV ↔ HP — Realtime Sync Protocol (Phone-as-Remote)

Status: **v1 historical proposal — never executed.** It uses an account-JWT trust model and must **not** be deployed. The reviewed v2 device-bound authorization design is [`SYNC_PROTOCOL_DEVICE_BOUND.md`](SYNC_PROTOCOL_DEVICE_BOUND.md); its SQL/Edge Function review artifacts are under [`docs/review/`](review/). Both remain pending explicit production approval.

> **Historical material below:** references to a “ready” migration, account-only policies, or `v1` QR payloads document the rejected proposal only. They are not current implementation instructions. Use the v2 package above for review.

Prinsip prompt yang dipenuhi:
- **TV authoritative**: playback nyata hanya di TV (Media3). HP mengirim perintah, tidak memutar lagu sendiri saat mengontrol TV.
- TV hanya meng-ack perintah **setelah diterapkan** (atau mengembalikan error jelas).
- Kedua sisi menampilkan **status yang sama** (track, posisi, status main) lewat satu baris state.
- Tanpa service-role key di aplikasi mana pun. Semua lewat JWT user + RLS.

---

## 1. Kenapa desain ini

Backend sudah punya pola yang terbukti di Chiroot: **tabel state + RLS ketat + `postgres_changes` Realtime** (dipakai QR login). Protokol remote memakai pola yang sama supaya:
- kompatibel dengan Java client realtime mentah (tanpa SDK Kotlin),
- kompatibel dengan website/APK HP (JS),
- authorization per-baris lewat RLS (bukan channel publik lepas),
- reconnect & rekonsiliasi otomatis (state ada di DB, bukan hanya di memori channel).

Broadcast/private-channel custom topic **tidak dipakai** — topik custom privat punya aturan otorisasi yang mudah salah, sedangkan postgres_changes + RLS sudah terbukti di proyek ini.

---

## 2. Skema backend (migrasi ADITIF baru)

File SQL siap eksekusi: [`migrations/20261204000000_chiroot_tv_remote_sync.sql`](../migrations/20261204000000_chiroot_tv_remote_sync.sql)

### 2.1 `public.tv_devices` — device yang terhubung (TV & HP)
| Kolom | Tipe | Catatan |
|---|---|---|
| id | uuid PK | device id (random di device, persists lokal) |
| user_id | uuid FK auth.users | pemilik sesi login device |
| device_kind | text | `'tv'` \| `'phone'` |
| device_label | text | "Living Room TV", "HP Arlando" |
| pair_nonce_hash | text null | hash nonce QR pairing (hanya device kind tv saat menunggu pairing HP) |
| pair_expires_at | timestamptz null | masa berlaku nonce (5 menit) |
| last_seen_at | timestamptz | heartbeat (lihat §5) |
| revoked_at | timestamptz null | dicabut = tidak boleh kirim/perintah diabaikan |
| created_at / updated_at | timestamptz | |

RLS: select/insert/update `user_id = auth.uid()`. Device secret tidak disimpan di sini (lihat `tv_remote_grants` & klaim QR login yang sudah ada).

### 2.2 `public.tv_sessions` — state playback per TV (satu baris aktif per TV)
| Kolom | Tipe | Catatan |
|---|---|---|
| id | uuid PK | session id (TV buat saat mulai playback/pairing) |
| tv_device_id | uuid FK tv_devices | TV pemilik |
| user_id | uuid | sama dengan user TV |
| track_id | uuid null FK songs | lagu saat ini (null = idle) |
| track_title / track_artist / track_art_url / track_duration_s | text/int | snapshot metadata (HP tidak perlu join) |
| status | text | `'idle' \| 'playing' \| 'paused' \| 'buffering' \| 'error'` |
| position_s | double precision | posisi saat state di-update (checkpoint) |
| shuffle / repeat | boolean / text | `'off'\|'all'\|'one'` |
| volume | int 0–100 | volume TV |
| queue | jsonb | `[{track_id,title,artist,art_url,duration_s}]` — antrean TV |
| queue_index | int | indeks aktif |
| version | bigint | **monotonik naik tiap state berubah** — penolak command basi |
| last_cmd_id | uuid null | id perintah terakhir yang diterapkan (idempotensi) |
| last_cmd_sender | uuid null | device pengirim terakhir |
| updated_at | timestamptz | + trigger touch |

RLS: select/insert/update `user_id = auth.uid()`. **Hanya TV yang menulis** (aturan aplikasi: TV menulis, HP baca; ditegakkan juga karena HP tidak pernah memanggil update — lihat §4 catatan keamanan).

### 2.3 `public.tv_commands` — log perintah HP → TV (append-only)
| Kolom | Tipe | Catatan |
|---|---|---|
| id | uuid PK | `cmd_id` — idempotensi di sisi TV |
| session_id | uuid FK tv_sessions | tujuan |
| sender_device_id | uuid FK tv_devices | pengirim (HP) |
| cmd | text | lihat katalog §3 |
| args | jsonb | argumen per cmd |
| version_expect | bigint | versi state yang dilihat HP saat mengirim; TV tolak bila `session.version > version_expect` untuk cmd non-idempotent (lihat §3) |
| created_at | timestamptz | + index (session_id, created_at) |

RLS:
- **INSERT**: `user_id = auth.uid()` pada session terkait DAN device pengirim punya `revoked_at IS NULL` dan grant valid (§2.4).
- **SELECT**: `user_id = auth.uid()` (TV membaca command untuk session miliknya; HP boleh membaca log miliknya sendiri untuk status pending/failed).
- **UPDATE/DELETE**: tidak ada (log hanya append; TV tidak menulis tabel ini).

### 2.4 `public.tv_remote_grants` — pairing HP sebagai remote
| Kolom | Tipe | Catatan |
|---|---|---|
| id | uuid PK | |
| tv_device_id | uuid | TV yang memberi izin |
| phone_device_id | uuid | HP penerima |
| user_id | uuid | pemilik (satu akun) |
| granted_at / revoked_at | timestamptz | |
| UNIQUE (tv_device_id, phone_device_id) | | |

**Kebijakan kepemilikan** (ditegakkan di RLS + RPC): hanya HP yang **di-grant** boleh insert `tv_commands` ke sesi TV itu. Banyak HP boleh terpasang; semua punya kuasa sama atas sesi TV tersebut (satu akun). Cabut = `revoked_at` terisi → insert command gagal (42501). TV menampilkan daftar grant + tombol cabut (Settings → Perangkat & Sinkronisasi).

### 2.5 Pairing HP (QR dari TV)
TV membuat QR berisi payload (format diterima `ChirootQR.parseQrPayload` di HP — polos / JSON / URL):
```
chiroot-remote:v1:<tv_device_id>:<pair_nonce>
```
- `pair_nonce` = 32-byte random (raw, hanya hash-nya yang disimpan di `tv_devices.pair_nonce_hash`), berlaku **5 menit**.
- HP memanggil RPC `tv_pair_remote(p_tv_device_id, p_pair_nonce)` (JWT wajib): memverifikasi hash + TTL + mencatat `tv_remote_grants` + `tv_devices` HP (upsert by device id). Nonce **di-wipe** setelah dipakai (sekali pakai).
- TV memperbarui `pair_expires_at`/`pair_nonce_hash` tiap QR diregenerasi.

---

## 3. Katalog perintah (HP → TV)

| cmd | args | version_expect | Efek TV |
|---|---|---|---|
| `play` | `{track_id?}` | boleh basi (idempotent) | Mainkan track (baru dari queue/remote, atau resume bila `track_id` == current) |
| `pause` | `{}` | idempotent | Jeda |
| `toggle` | `{}` | idempotent | Balik status |
| `next` / `prev` | `{}` | idempotent | Pindah antrean |
| `seek` | `{position_s}` | idempotent (nilai absolut) | Lompat ke posisi |
| `set_volume` | `{volume}` | idempotent (nilai absolut) | Volume 0–100 |
| `set_shuffle` / `set_repeat` | `{on}` / `{mode}` | idempotent | Set mode |
| `play_queue_index` | `{index}` | idempotent | Mainkan item antrean ke-i |
| `add_queue` | `{track_id, index?}` | idempotent (dedup by `cmd_id`) | Tambah ke antrean TV |
| `remove_queue` | `{index}` | idempotent | Hapus item antrean |
| `clear_queue` | `{}` | idempotent | Kosongkan antrean (pertahankan track berjalan) |
| `stop` | `{}` | idempotent | Berhenti → status `idle` |

Aturan versi:
- **Idempotent** (nilai absolut / toggle terkontrol): TV selalu menerapkan, lalu menaikkan `version` bila state benar-benar berubah; bila tidak berubah, `version` tetap (HP tidak flicker).
- Command yang bergantung urutan jelas (`next`/`prev`/`remove_queue`) tetap aman karena TV adalah satu-satunya pelaksana — server menolak **duplikat** via `cmd_id == last_cmd_id` dan command berumur >10 detik (`created_at < now()-10s` diabaikan, HP menandai `stale`).

### Alur konfirmasi (HP melihat pending → confirmed/failed)
1. HP INSERT `tv_commands` → status lokal **pending**.
2. TV (listener INSERT, session miliknya, grant valid) menerapkan → update `tv_sessions` (`version+1`, `last_cmd_id`, state baru) → state change menyebar ke semua subscriber.
3. HP menerima UPDATE `tv_sessions` → bila `last_cmd_id == cmd_id` → **confirmed**; bila command diabaikan (stale/revoke) → HP mendeteksi timeout 3 dtk → **failed** (dengan pesan).
4. TV **tidak pernah** meng-ack sebelum menerapkan (ack = perubahan baris state).

---

## 4. Kanal Realtime (sama untuk TV & HP)

Satu klien WebSocket per device, beberapa langganan `postgres_changes`:

| Langganan | Filter | Untuk apa |
|---|---|---|
| `UPDATE` `tv_sessions` | `id=eq.<session_id>` | state playback live (track, posisi, status, queue, version) |
| `INSERT` `tv_commands` | `session_id=eq.<session_id>` | **hanya TV**: baca command masuk |
| `UPDATE` `tv_devices` | `id=eq.<my_device_id>` | perubahan pairing/revoke untuk device sendiri |
| `UPDATE` `tv_devices` | `user_id=eq.<uid>` (opsional) | TV memantau grant/revoke HP |

Ketentuan teknis (identik pola `js/qr.js`):
- URL: `wss://astuagdezahmuuwjoghf.supabase.co/realtime/v1/websocket?apikey=<publishable>&vsn=1.0.0`
- Join per topic: `{event:"phx_join", topic, payload:{config:{broadcast:{self:false,ack:false},presence:{key:"",enabled:false},postgres_changes:[{event,schema:"public",table,filter}],private:false}}}`
- Heartbeat `phoenix heartbeat` tiap 25 dtk; reconnect backoff 900ms·2^n (n≤5); setelah reconnect: **re-fetch `tv_sessions` penuh** (rekonsiliasi) lalu lanjutkan langganan — mencegah state basi tertinggal.
- Payload record ada di `payload.data.record` ATAU `payload.record` (dua-duanya ditangani).

**Keamanan**: topik publik tidak cukup sendirian — otorisasi tetap di level baris RLS (HP hanya melihat sesi milik akunnya; command hanya bisa disisipkan bila grant valid). Jangan menaruh rahasia apa pun di payload broadcast.

---

## 5. Heartbeat, last-sync, reconnect

- TV menulis `tv_devices.last_seen_at = now()` tiap **30 detik** (bukan tiap detik — menghindari write storm).
- HP menampilkan: status terhubung bila `last_seen_at < now()-60s`, plus **last-sync** = `tv_sessions.updated_at` (kapan state playback terakhir berubah) dan waktu ack command terakhir.
- Putus Wi-Fi: TV tetap bermain offline; saat kembali, listener menyusul (Replay) dan HP menerima state terkini. Command yang terlanjur masuk saat TV offline tetap di-`INSERT` → TV memprosesnya saat reconnect **selama** masih dalam aturan umur 10 detik & versi; selebihnya HP menandai failed.
- App restart TV: TV membaca `tv_sessions` miliknya → **tidak autoplay** kecuali state `playing` tersimpan dan user sudah pernah menyetujui resume (prompt: jangan autoplay tanpa consent) → tawarkan "Lanjutkan playback?".

---

## 6. Perubahan WAJIB di sisi HP (website / APK)

> Website & APK lama **tidak boleh rusak**: modul di bawah bersifat aditif (lazy-load). Bila modul tidak dimuat, perilaku lama 100% sama.

### 6.1 Tambahkan (baru) — modul remote
File usulan: `js/remote.js` pada repo Chiroot-Website (dipanggil dari Settings → "Perangkat & Sinkronisasi (Chiroot TV)"):
1. **Pairing**: tombol "Tambah Chiroot TV" → buka scanner QR yang sama (panel `qr-scanner-panel` sudah ada) → `ChirootRemote.parsePairPayload(raw)` (menerima `chiroot-remote:v1:<tv_id>:<nonce>`, JSON, atau URL `?tvremote=`) → `tv_pair_remote` RPC → daftar TV muncul.
2. **Kontrol**: panel remote (pilih TV → tampilkan state → tombol Play/Pause/Next/Prev/Seek/Volume/Queue) → INSERT `tv_commands` → indikator pending/confirmed/failed.
3. **Live state**: langganan `UPDATE tv_sessions` → mini-player HP selalu menampilkan lagu/posisi/status TV yang sama; saat TV ganti lagu lokal, HP ikut update (otomatis lewat UPDATE).
4. **Cabut**: `UPDATE tv_devices SET revoked_at=now()` untuk HP lain (dari TV) / cabut grant.

RPC baru yang dipanggil HP: `tv_pair_remote` (satu-satunya RPC baru). sisanya REST biasa (insert command, select session).

### 6.2 Kontrak API ringkas untuk developer HP

```http
POST /rest/v1/tv_pair_remote
Authorization: Bearer <user access_token>
{ "p_tv_device_id": "<uuid>", "p_pair_nonce": "<raw nonce>" }
→ { "ok": true, "tv_device_id": "...", "session_id": "..." }

POST /rest/v1/tv_commands          # insert command
{ "session_id":"...", "sender_device_id":"...", "cmd":"play",
  "args":{"track_id":"..."}, "version_expect": 12 }
# 201 Created · 42501 grant dicabut · 42P01 skema belum apply

GET /rest/v1/tv_sessions?select=*&tv_device_id=eq.<id>&order=updated_at.desc&limit=1
GET /rest/v1/tv_devices?select=*&user_id=eq.<uid>&revoked_at=is.null
```

### 6.3 Jangan dilakukan HP
- Menulis `tv_sessions` (state hanya ditulis TV) — agar tidak ada dua autoritas.
- Memutar lagu lokal saat mengontrol TV.
- Menyimpan token/secret apa pun selain sesi auth miliknya sendiri.

---

## 7. Rencana eksekusi (urut, aman)

1. ✅ Tulis SQL migrasi aditif (file di repo ini).
2. ⏳ **Approval owner** → eksekusi via Supabase connector (idempotent, tanpa menghapus apa pun).
3. Verifikasi RLS dengan simulasi role (anon/authenticated) seperti praktik repo website.
4. Implementasi sisi TV (repo ini) — mendukung penuh §2–§5.
5. Serahkan modul `js/remote.js` + instruksi ke maintainer website/APK HP (§6) — **tanpa merge paksa** agar tidak merusak rilis yang ada.
6. Uji ujung-ke-ujung sesuai Phase 4 prompt (kirim command → TV apply; TV ganti lagu → HP update; revoke; reconnect).
