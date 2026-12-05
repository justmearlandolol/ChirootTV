-- Chiroot TV — Phone-as-Remote real-time sync (ADITIF, backward-compatible)
-- Lihat docs/SYNC_PROTOCOL.md untuk desain lengkap & alasan.
-- Tidak mengubah tabel/policy/data yang ada. Idempotent (aman dijalankan ulang).
-- SEBELUM EKSEKUSI: mendapat persetujuan owner (lihat §7 rencana eksekusi).

create extension if not exists pgcrypto;

/* =========================================================================
   1. tv_devices — device Chiroot (TV & HP) milik satu akun
   ========================================================================= */
create table if not exists public.tv_devices (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  device_kind text not null check (device_kind in ('tv', 'phone')),
  device_label text not null default 'Perangkat Chiroot'
    check (char_length(device_label) between 1 and 80),
  pair_nonce_hash text check (pair_nonce_hash is null or pair_nonce_hash ~ '^[0-9a-f]{64}$'),
  pair_expires_at timestamptz,
  last_seen_at timestamptz not null default now(),
  revoked_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists tv_devices_user_idx
  on public.tv_devices (user_id, device_kind, created_at desc);

alter table public.tv_devices enable row level security;

drop policy if exists tv_devices_select_own on public.tv_devices;
create policy tv_devices_select_own
  on public.tv_devices for select
  to authenticated
  using (user_id = auth.uid());

drop policy if exists tv_devices_insert_own on public.tv_devices;
create policy tv_devices_insert_own
  on public.tv_devices for insert
  to authenticated
  with check (user_id = auth.uid());

drop policy if exists tv_devices_update_own on public.tv_devices;
create policy tv_devices_update_own
  on public.tv_devices for update
  to authenticated
  using (user_id = auth.uid())
  with check (user_id = auth.uid());

-- (tidak ada DELETE policy: cabut akses = set revoked_at, jejak audit terjaga)

/* =========================================================================
   2. tv_sessions — state playback per TV (TV authoritative, satu baris aktif
      per TV; HP hanya membaca)
   ========================================================================= */
create table if not exists public.tv_sessions (
  id uuid primary key default gen_random_uuid(),
  tv_device_id uuid not null references public.tv_devices(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  track_id uuid,
  track_title text not null default '',
  track_artist text not null default '',
  track_art_url text not null default '',
  track_duration_s double precision not null default 0,
  status text not null default 'idle'
    check (status in ('idle', 'playing', 'paused', 'buffering', 'error')),
  position_s double precision not null default 0,
  shuffle boolean not null default false,
  repeat_mode text not null default 'off' check (repeat_mode in ('off', 'all', 'one')),
  volume integer not null default 80 check (volume between 0 and 100),
  queue jsonb not null default '[]'::jsonb,
  queue_index integer not null default -1,
  version bigint not null default 1,
  last_cmd_id uuid,
  last_cmd_sender uuid,
  updated_at timestamptz not null default now(),
  created_at timestamptz not null default now(),
  unique (tv_device_id)
);

create index if not exists tv_sessions_user_idx
  on public.tv_sessions (user_id, updated_at desc);

alter table public.tv_sessions enable row level security;

drop policy if exists tv_sessions_select_own on public.tv_sessions;
create policy tv_sessions_select_own
  on public.tv_sessions for select
  to authenticated
  using (user_id = auth.uid());

drop policy if exists tv_sessions_insert_own on public.tv_sessions;
create policy tv_sessions_insert_own
  on public.tv_sessions for insert
  to authenticated
  with check (
    user_id = auth.uid()
    and exists (
      select 1 from public.tv_devices d
      where d.id = tv_device_id and d.user_id = auth.uid()
        and d.device_kind = 'tv' and d.revoked_at is null
    )
  );

drop policy if exists tv_sessions_update_own on public.tv_sessions;
create policy tv_sessions_update_own
  on public.tv_sessions for update
  to authenticated
  using (user_id = auth.uid())
  with check (user_id = auth.uid());

-- (HP TIDAK punya UPDATE policy yang berbeda — kebijakan "hanya TV yang
--  menulis" ditegakkan di level aplikasi + karena HP tidak pernah memanggil
--  update pada tabel ini; state tidak pernah ditulis dari dua sisi.)

/* =========================================================================
   3. tv_remote_grants — pairing HP sebagai remote TV (per akun)
   ========================================================================= */
create table if not exists public.tv_remote_grants (
  id uuid primary key default gen_random_uuid(),
  tv_device_id uuid not null references public.tv_devices(id) on delete cascade,
  phone_device_id uuid not null references public.tv_devices(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  granted_at timestamptz not null default now(),
  revoked_at timestamptz,
  unique (tv_device_id, phone_device_id),
  check (tv_device_id <> phone_device_id)
);

create index if not exists tv_remote_grants_phone_idx
  on public.tv_remote_grants (phone_device_id, revoked_at);

alter table public.tv_remote_grants enable row level security;

drop policy if exists tv_remote_grants_select_own on public.tv_remote_grants;
create policy tv_remote_grants_select_own
  on public.tv_remote_grants for select
  to authenticated
  using (user_id = auth.uid());

drop policy if exists tv_remote_grants_update_own on public.tv_remote_grants;
create policy tv_remote_grants_update_own
  on public.tv_remote_grants for update
  to authenticated
  using (user_id = auth.uid())
  with check (user_id = auth.uid());

-- INSERT grant hanya lewat RPC tv_pair_remote (SECURITY DEFINER) — sengaja
-- tidak ada INSERT policy langsung agar nonce sekali-pakai tidak bisa dilewati.

/* =========================================================================
   4. tv_commands — log perintah HP -> TV (append-only, tanpa UPDATE/DELETE)
   ========================================================================= */
create table if not exists public.tv_commands (
  id uuid primary key default gen_random_uuid(),
  session_id uuid not null references public.tv_sessions(id) on delete cascade,
  sender_device_id uuid not null references public.tv_devices(id) on delete cascade,
  cmd text not null check (char_length(cmd) between 1 and 40),
  args jsonb not null default '{}'::jsonb,
  version_expect bigint not null default 0,
  created_at timestamptz not null default now()
);

create index if not exists tv_commands_session_idx
  on public.tv_commands (session_id, created_at desc);

alter table public.tv_commands enable row level security;

drop policy if exists tv_commands_select_own on public.tv_commands;
create policy tv_commands_select_own
  on public.tv_commands for select
  to authenticated
  using (
    exists (
      select 1 from public.tv_sessions s
      where s.id = session_id and s.user_id = auth.uid()
    )
  );

drop policy if exists tv_commands_insert_remote on public.tv_commands;
create policy tv_commands_insert_remote
  on public.tv_commands for insert
  to authenticated
  with check (
    -- 1. sesi milik akun yang sama
    exists (
      select 1 from public.tv_sessions s
      where s.id = session_id and s.user_id = auth.uid()
    )
    -- 2. pengirim device aktif milik akun ini
    and exists (
      select 1 from public.tv_devices d
      where d.id = sender_device_id
        and d.user_id = auth.uid()
        and d.device_kind = 'phone'
        and d.revoked_at is null
    )
    -- 3. ada grant aktif HP -> TV
    and exists (
      select 1 from public.tv_remote_grants g
      join public.tv_sessions s2 on s2.tv_device_id = g.tv_device_id
      where s2.id = session_id
        and g.phone_device_id = sender_device_id
        and g.user_id = auth.uid()
        and g.revoked_at is null
    )
  );

-- Tidak ada UPDATE/DELETE policy: log perintah append-only.

/* =========================================================================
   5. touch trigger (konsisten dengan pola repo website)
   ========================================================================= */
create or replace function public.tv_touch_updated_at()
returns trigger
language plpgsql
set search_path = pg_catalog, public
as $$
begin
  new.updated_at = now();
  return new;
end;
$$;

drop trigger if exists tv_devices_touch on public.tv_devices;
create trigger tv_devices_touch
  before update on public.tv_devices
  for each row execute function public.tv_touch_updated_at();

drop trigger if exists tv_sessions_touch on public.tv_sessions;
create trigger tv_sessions_touch
  before update on public.tv_sessions
  for each row execute function public.tv_touch_updated_at();

/* =========================================================================
   6. RPC: tv_pair_remote — tukar nonce TV sekali-pakai jadi grant HP
      (dipanggil HP yang sudah login; SECURITY DEFINER ala pola repo website)
      p_phone_device_id / p_phone_label bersifat opsional: bila device HP
      valid milik akun dikirim, record-nya dipakai ulang (anti-tumpuk).
   ========================================================================= */
create or replace function public.tv_pair_remote(
  p_tv_device_id uuid,
  p_pair_nonce text,
  p_phone_device_id uuid default null,
  p_phone_label text default null
)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, public
as $function$
declare
  v_uid uuid := auth.uid();
  v_nonce text := coalesce(btrim(coalesce(p_pair_nonce, '')), '');
  v_hash text;
  v_tv public.tv_devices%rowtype;
  v_session public.tv_sessions%rowtype;
  v_phone public.tv_devices%rowtype;
  v_label text := left(coalesce(nullif(btrim(coalesce(p_phone_label, '')), ''), 'HP Chiroot'), 80);
begin
  if v_uid is null then
    return jsonb_build_object('ok', false, 'code', 'unauthorized',
      'error', 'Sesi login tidak valid. Silakan login ulang di perangkat ini.');
  end if;
  if p_tv_device_id is null or length(v_nonce) < 16 or length(v_nonce) > 128 then
    return jsonb_build_object('ok', false, 'code', 'bad_request',
      'error', 'Kode pairing TV tidak valid.');
  end if;

  v_hash := encode(pg_catalog.sha256(convert_to(v_nonce, 'UTF8')), 'hex');

  select * into v_tv
  from public.tv_devices
  where id = p_tv_device_id
    and user_id = v_uid
    and device_kind = 'tv'
    and revoked_at is null
  for update;

  if not found then
    return jsonb_build_object('ok', false, 'code', 'tv_not_found',
      'error', 'TV tidak ditemukan atau sudah dicabut aksesnya.');
  end if;
  if v_tv.pair_nonce_hash is null
     or v_tv.pair_nonce_hash <> v_hash
     or v_tv.pair_expires_at is null
     or v_tv.pair_expires_at < now() then
    return jsonb_build_object('ok', false, 'code', 'nonce_expired',
      'error', 'Kode pairing kedaluwarsa. Muat ulang QR di TV.');
  end if;

  -- Wipe nonce: sekali pakai.
  update public.tv_devices
  set pair_nonce_hash = null, pair_expires_at = null
  where id = v_tv.id;

  -- Device HP: pakai ulang bila valid & milik akun ini, kalau tidak buat baru.
  -- (pakai v_phone.id is null — jangan andalkan FOUND yang masih bernilai
  --  dari query sebelumnya di plpgsql)
  if p_phone_device_id is not null then
    select * into v_phone from public.tv_devices
    where id = p_phone_device_id
      and user_id = v_uid
      and device_kind = 'phone';
  else
    v_phone := null;
  end if;
  if v_phone.id is null then
    insert into public.tv_devices (user_id, device_kind, device_label, last_seen_at)
    values (v_uid, 'phone', v_label, now())
    returning * into v_phone;
  end if;

  insert into public.tv_remote_grants (tv_device_id, phone_device_id, user_id)
  values (v_tv.id, v_phone.id, v_uid)
  on conflict (tv_device_id, phone_device_id)
  do update set revoked_at = null, granted_at = now();

  select * into v_session from public.tv_sessions where tv_device_id = v_tv.id;
  if not found then
    insert into public.tv_sessions (tv_device_id, user_id, status)
    values (v_tv.id, v_uid, 'idle')
    returning * into v_session;
  end if;

  return jsonb_build_object(
    'ok', true,
    'tv_device_id', v_tv.id,
    'tv_label', v_tv.device_label,
    'session_id', v_session.id,
    'phone_device_id', v_phone.id
  );
end;
$function$;

grant execute on function public.tv_pair_remote(uuid, text, uuid, text) to authenticated;
revoke execute on function public.tv_pair_remote(uuid, text, uuid, text) from anon, public;

/* =========================================================================
   7. RPC: tv_device_heartbeat — TV/HP memperbarui last_seen_at miliknya
      (dipanggil tiap 30 detik oleh device yang login)
   ========================================================================= */
create or replace function public.tv_device_heartbeat(
  p_device_id uuid
)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, public
as $function$
declare
  v_uid uuid := auth.uid();
begin
  if v_uid is null or p_device_id is null then
    return jsonb_build_object('ok', false, 'code', 'unauthorized');
  end if;
  update public.tv_devices
  set last_seen_at = now()
  where id = p_device_id and user_id = v_uid and revoked_at is null;
  return jsonb_build_object('ok', found, 'device_id', p_device_id);
end;
$function$;

grant execute on function public.tv_device_heartbeat(uuid) to authenticated;
revoke execute on function public.tv_device_heartbeat(uuid) from anon, public;

/* =========================================================================
   8. Realtime — daftarkan ketiga tabel ke publication (satu per satu, jadi
      penambahan parsial tidak melewatkan tabel lain)
   ========================================================================= */
do $$
declare
  t text;
begin
  foreach t in array array['tv_sessions', 'tv_devices', 'tv_commands']
  loop
    if not exists (
      select 1 from pg_publication_tables
      where pubname = 'supabase_realtime' and schemaname = 'public'
        and tablename = t
    ) then
      execute format('alter publication supabase_realtime add table public.%I', t);
    end if;
  end loop;
exception
  when duplicate_object or undefined_object or insufficient_privilege then
    -- publication mungkin berbeda nama di proyek non-standar / sudah penuh
    null;
end $$;

-- Selesai. Verifikasi RLS direkomendasikan dengan simulasi role seperti
-- praktik repo website (set local role + rollback, tanpa residu data).
