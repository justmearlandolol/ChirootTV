# Migrasi `chiroot_tv_remote_sync.sql` — Security & Safety Review

Tanggal review: 2026-12-04 · Status: **BELUM dieksekusi** (sesuai instruksi owner).
File: [`migrations/20261204000000_chiroot_tv_remote_sync.sql`](../migrations/20261204000000_chiroot_tv_remote_sync.sql)

## 1. Dampak terhadap data & fitur existing

| Pemeriksaan | Hasil |
|---|---|
| Mengubah tabel/policy/function yang ada? | **Tidak.** Semua objek baru (`create table if not exists`, `drop policy if exists` + `create policy` hanya pada tabel baru, `create or replace function` untuk fungsi BARU `tv_*`). |
| Menghapus/memigrasi data? | **Tidak ada** `DELETE`/`DROP`/`TRUNCATE`/`ALTER … DROP` terhadap objek lama. |
| Menyentuh tabel website (songs, playlists, qr_login_*, crate_tracks, profiles, …)? | **Tidak.** Satu-satunya sentuhan "bersama" adalah `alter publication supabase_realtime add table …` yang hanya **menambah** 3 tabel baru ke publication — tidak mengubah perilaku tabel lama. |
| RPC baru bentrok dengan nama lama? | Tidak — prefix `tv_` (website memakai `qr_login_*`, `playlist_*`, `recap_*`). |
| Bucket/storage? | Tidak disentuh. |
| Idempotent (aman run ulang)? | **Ya** — semua DDL memakai `if not exists` / `drop … if exists`. |
| Backward compatible untuk website & APK HP lama? | **Ya** — tidak ada perubahan API, tabel, atau RLS yang dipakai klien lama. Klien lama tidak pernah memanggil objek `tv_*`. |
| RLS tabel lama melemah? | **Tidak.** Tabel baru `enable row level security` sejak awal; tidak ada `create policy` pada tabel lama. |

## 2. Struktur & Foreign Key

| Tabel | FK | On delete | Catatan |
|---|---|---|---|
| `tv_devices` | `user_id → auth.users` | cascade | hapus akun = hapus device & turunannya |
| `tv_sessions` | `tv_device_id → tv_devices`, `user_id → auth.users` | cascade | `unique(tv_device_id)` → 1 sesi aktif per TV |
| `tv_remote_grants` | `tv_device_id`, `phone_device_id → tv_devices`, `user_id` | cascade | `unique(tv,phone)` + `check(tv ≠ phone)` |
| `tv_commands` | `session_id → tv_sessions`, `sender_device_id → tv_devices` | cascade | append-only |

Integritas: `check` pada `device_kind`, `status`, `repeat_mode`, `volume 0–100`, format `pair_nonce_hash` (hex64). Index pada kolom yang dipakai filter/urut (`user_id`, `session_id+created_at`, `last_seen` via index user).

## 3. RLS & Permissions

| Tabel | SELECT | INSERT | UPDATE | DELETE |
|---|---|---|---|---|
| `tv_devices` | own (`user_id=auth.uid()`) | own | own | — (tidak ada: cabut = `revoked_at`, jejak audit) |
| `tv_sessions` | own | own + wajib device TV aktif milik akun | own | — |
| `tv_remote_grants` | own | **hanya via RPC `tv_pair_remote`** (SECURITY DEFINER, tanpa INSERT policy) | own (cabut) | — |
| `tv_commands` | sesi milik akun | **3 syarat**: sesi milik akun + device pengirim phone aktif + **grant aktif** | — | — (append-only, tanpa policy) |

- `anon`: **tidak** punya SELECT/INSERT apa pun; `execute` RPC `tv_pair_remote`/`tv_device_heartbeat` di-**revoke** dari `anon`/`public` → hanya `authenticated`.
- Semua fungsi baru `security definer` + `set search_path = pg_catalog, public` (pola repo website yang sudah terbukti).
- Tidak ada service-role key yang diperlukan klien; tidak ada secret yang diekspos ke payload.

## 4. Keamanan pairing (QR remote)

1. Nonce TV = raw acak (dipanggil TV) → hanya **hash SHA-256** yang disimpan (`pair_nonce_hash`), TTL 5 menit, **sekali pakai** (di-wipe di RPC sebelum grant dibuat).
2. `tv_pair_remote` mewajibkan `auth.uid()` — HP lain (akun berbeda) tidak bisa memasangkan diri ke TV user lain (RLS + check `user_id`).
3. Pair code visual (anti-phishing) tetap disediakan QR login yang sudah ada untuk fase login; pairing remote memakai nonce terpisah.
4. Cabut: `revoked_at` pada grant/device → INSERT `tv_commands` selanjutnya **ditolak RLS** (42501) tanpa perlu membersihkan state.
5. Command usang: TV mengabaikan command dengan `created_at > 10 detik` atau versi basi (aturan aplikasi, lihat SYNC_PROTOCOL §3) — mencegah replay setelah reconnect.

## 5. Temuan saat review & perbaikan yang DITERAPKAN di file SQL

| # | Temuan | Status |
|---|---|---|
| R1 | Blok publication `DO $$` mengecek "ada salah satu dari 3 tabel" → bila sudah ada1, dua tabel lain tidak ikut terdaftar | **DIPERBAIKI**: loop per tabel (`for t in … loop if not exists then alter publication add table t`) |
| R2 | `tv_pair_remote`: `INSERT … RETURNING INTO` selalu menghasilkan baris baru → fallback "reuse HP lama" mati, HP bisa menumpuk device record tiap pair | **DIPERBAIKI**: parameter `p_phone_device_id`/`p_phone_label` opsional — bila device HP valid milik akun dipakai ulang, selain itu baru membuat record |
| R3 | Heartbeat menulis `last_seen_at` tiap 30s → trigger `touch_updated_at` ikut memicu UPDATE event di Realtime `tv_devices` (noise ringan) | **DITERIMA**: koneksi TV memang hanya `UPDATE tv_sessions` untuk state; noise tiap 30d kecil. Alternatif (tanpa trigger) dicatat, tidak mengubah keamanan |
| R4 | RLS tidak bisa membedakan device TV vs HP dalam satu akun (JWT = user, bukan device) → "hanya TV menulis sesi" ditegakkan di level aplikasi + disiplin API | **DITERIMA + didokumentasikan** (SYNC_PROTOCOL §2.2): batas keamanan sebenarnya adalah isolasi antar-akun (RLS `user_id=auth.uid()`), device-level = defense-in-depth. HP tidak pernah memanggil UPDATE `tv_sessions` |
| R5 | Tidak ada `ON CONFLICT` untuk `unique(tv_device_id)` saat bootstrap sesi | **DITERIMA**: TV memakai pola select-then-insert (race jarang, diatasi retry); opsi `on conflict do nothing` tercatat untuk iterasi |
| R6 | (bug plpgsql) `if not found` setelah blok `if … then select` bergantung pada nilai FOUND query sebelumnya → device HP bisa tidak pernah dibuat saat `p_phone_device_id` null | **DIPERBAIKI**: pengecekan `v_phone.id is null` eksplisit |
| R7 | (typo) `grant execute` memakai urutan tipe parameter yang salah setelah signature berubah | **DIPERBAIKI**: `(uuid, text, uuid, text)` sesuai signature |

## 6. Persetujuan

- [x] Review struktur, FK, RLS, permissions, keamanan pairing — selesai (dokumen ini).
- [x] File SQL tersimpan di repo, **belum dieksekusi**.
- [ ] **Approval owner** untuk eksekusi via Supabase connector (migrasi aditif, idempotent, tanpa perubahan destruktif).
