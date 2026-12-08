-- REVIEW PROPOSAL ONLY — NOT A DEPLOYMENT MIGRATION.
--
-- v2 deliberately fails if a v1/v2 tv_* relation already exists. It must be
-- applied only after a fresh schema audit and an explicit production change
-- approval. Do NOT copy this file into migrations/ or run it in any project.
--
-- Preconditions outside this SQL:
--   * A project JWT signing key privately controlled by the issuer has been
--     imported into Supabase and is trusted by REST and Realtime.
--   * The issuer mints a five-minute ES256 JWT with the project's canonical
--     `iss`, `aud=authenticated`, `role=authenticated`, `sub`, `exp`, and
--     chiroot_device_id/kind/version claims. It never uses service_role in a
--     client token.
--   * Android TV enrollment attestation and durable fail-closed rate limiting
--     are live and independently reviewed. See tv-device-token-issuer.ts.
--
-- No raw device credential, enrollment challenge, pairing nonce, access JWT,
-- or refresh token belongs in this database. Only one-way HMAC-SHA-256 values
-- (64 lower-case hex characters) are stored here.

begin;

create extension if not exists pgcrypto;

-- Do not silently layer v2 onto v1 or a partial prior run. The Phase F audit
-- found these relations absent; re-audit before any future approved execution.
do $$
begin
  if to_regclass('public.tv_devices') is not null
     or to_regclass('public.tv_sessions') is not null
     or to_regclass('public.tv_remote_grants') is not null
     or to_regclass('public.tv_commands') is not null
     or to_regclass('public.tv_enrollment_challenges') is not null then
    raise exception 'remote-sync v2 requires an empty tv_* namespace; audit and migration reconciliation required';
  end if;
end;
$$;

-- Credential rows are issuer-owned. Device clients receive no direct INSERT,
-- UPDATE, or DELETE privilege. `device_public_key_jwk` is used only for a TV
-- hardware-backed enrollment key; a phone credential is still a random secret
-- retained in platform secure storage.
create table public.tv_devices (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  device_kind text not null check (device_kind in ('tv', 'phone')),
  device_label text not null check (char_length(device_label) between 1 and 80),
  credential_hash text not null check (credential_hash ~ '^[0-9a-f]{64}$'),
  credential_version integer not null default 1 check (credential_version between 1 and 999999999),
  credential_expires_at timestamptz not null,
  device_public_key_jwk jsonb,
  attestation_key_id text,
  pair_nonce_hash text check (pair_nonce_hash is null or pair_nonce_hash ~ '^[0-9a-f]{64}$'),
  pair_expires_at timestamptz,
  last_seen_at timestamptz not null default now(),
  revoked_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  unique (id, user_id),
  check ((device_kind = 'phone' and device_public_key_jwk is null)
         or (device_kind = 'tv' and device_public_key_jwk is not null)),
  check ((pair_nonce_hash is null) = (pair_expires_at is null))
);
create index tv_devices_owner_kind_active_idx
  on public.tv_devices (user_id, device_kind, revoked_at, credential_expires_at);

-- Enrollment challenges are server-only one-time records. The raw challenge
-- is returned only to the requesting TV over TLS, then verified in its Android
-- Key Attestation statement by the Edge issuer before this row is consumed.
create table public.tv_enrollment_challenges (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  challenge_hash text not null check (challenge_hash ~ '^[0-9a-f]{64}$'),
  expires_at timestamptz not null,
  consumed_at timestamptz,
  created_at timestamptz not null default now()
);
create index tv_enrollment_challenges_active_idx
  on public.tv_enrollment_challenges (user_id, expires_at)
  where consumed_at is null;

create table public.tv_sessions (
  id uuid primary key default gen_random_uuid(),
  tv_device_id uuid not null,
  user_id uuid not null references auth.users(id) on delete cascade,
  track_id uuid,
  track_title text not null default '',
  track_artist text not null default '',
  track_art_url text not null default '',
  track_duration_s double precision not null default 0 check (track_duration_s >= 0),
  status text not null default 'idle' check (status in ('idle', 'playing', 'paused', 'buffering', 'error')),
  position_s double precision not null default 0 check (position_s >= 0),
  shuffle boolean not null default false,
  repeat_mode text not null default 'off' check (repeat_mode in ('off', 'all', 'one')),
  volume integer not null default 80 check (volume between 0 and 100),
  queue jsonb not null default '[]'::jsonb check (jsonb_typeof(queue) = 'array'),
  queue_index integer not null default -1,
  version bigint not null default 1 check (version > 0),
  last_cmd_id uuid,
  last_cmd_sender uuid,
  lease_expires_at timestamptz not null,
  revoked_at timestamptz,
  updated_at timestamptz not null default now(),
  created_at timestamptz not null default now(),
  constraint tv_sessions_tv_owner_fk foreign key (tv_device_id, user_id)
    references public.tv_devices (id, user_id) on delete cascade,
  unique (tv_device_id),
  unique (id, user_id)
);
create index tv_sessions_owner_live_idx
  on public.tv_sessions (user_id, revoked_at, lease_expires_at desc);

create table public.tv_remote_grants (
  id uuid primary key default gen_random_uuid(),
  tv_device_id uuid not null,
  phone_device_id uuid not null,
  user_id uuid not null references auth.users(id) on delete cascade,
  granted_at timestamptz not null default now(),
  expires_at timestamptz not null,
  revoked_at timestamptz,
  constraint tv_remote_grants_tv_owner_fk foreign key (tv_device_id, user_id)
    references public.tv_devices (id, user_id) on delete cascade,
  constraint tv_remote_grants_phone_owner_fk foreign key (phone_device_id, user_id)
    references public.tv_devices (id, user_id) on delete cascade,
  unique (tv_device_id, phone_device_id),
  check (tv_device_id <> phone_device_id)
);
create index tv_remote_grants_phone_active_idx
  on public.tv_remote_grants (phone_device_id, revoked_at, expires_at);

-- Command rows are written only through tv_enqueue_command. The stored sender
-- credential version means a command queued before credential rotation cannot
-- be processed afterward. claimed_at makes non-idempotent commands at-most-once:
-- a TV persists the command id in its local journal before Media3 application;
-- on a crash it reconciles, never blindly replays Next/Previous/queue changes.
create table public.tv_commands (
  id uuid primary key,
  session_id uuid not null,
  sender_device_id uuid not null,
  user_id uuid not null references auth.users(id) on delete cascade,
  sender_credential_version integer not null check (sender_credential_version > 0),
  cmd text not null check (cmd in ('play', 'pause', 'next', 'previous', 'seek', 'set_volume', 'select_track', 'queue_add', 'queue_remove', 'queue_move', 'set_shuffle', 'set_repeat')),
  args jsonb not null default '{}'::jsonb check (jsonb_typeof(args) = 'object'),
  version_expect bigint not null default 0 check (version_expect >= 0),
  created_at timestamptz not null default now(),
  claimed_at timestamptz,
  claimed_by_tv_device_id uuid,
  processed_at timestamptz,
  rejected_at timestamptz,
  reject_code text check (reject_code is null or char_length(reject_code) between 1 and 80),
  constraint tv_commands_session_owner_fk foreign key (session_id, user_id)
    references public.tv_sessions (id, user_id) on delete cascade,
  constraint tv_commands_sender_owner_fk foreign key (sender_device_id, user_id)
    references public.tv_devices (id, user_id) on delete cascade,
  check ((claimed_at is null) = (claimed_by_tv_device_id is null)),
  check (not (processed_at is not null and rejected_at is not null))
);
create index tv_commands_pending_idx on public.tv_commands (session_id, created_at)
  where claimed_at is null and processed_at is null and rejected_at is null;

-- Cross-table kind assertions protect the invariant even for accidental
-- server-side writes. RLS separately protects every client request.
create or replace function public.tv_assert_remote_link_kinds()
returns trigger language plpgsql security definer
set search_path = pg_catalog, public as $$
declare
  v_tv_kind text;
  v_phone_kind text;
begin
  if tg_table_name = 'tv_sessions' then
    select d.device_kind into v_tv_kind from public.tv_devices d where d.id = new.tv_device_id;
    if v_tv_kind is distinct from 'tv' then
      raise exception 'tv_sessions requires a TV device' using errcode = '23514';
    end if;
  elsif tg_table_name = 'tv_remote_grants' then
    select d.device_kind into v_tv_kind from public.tv_devices d where d.id = new.tv_device_id;
    select d.device_kind into v_phone_kind from public.tv_devices d where d.id = new.phone_device_id;
    if v_tv_kind is distinct from 'tv' or v_phone_kind is distinct from 'phone' then
      raise exception 'remote grants require TV and phone devices' using errcode = '23514';
    end if;
  elsif tg_table_name = 'tv_commands' then
    select d.device_kind into v_phone_kind from public.tv_devices d where d.id = new.sender_device_id;
    if v_phone_kind is distinct from 'phone' then
      raise exception 'commands require a phone sender' using errcode = '23514';
    end if;
  end if;
  return new;
end;
$$;

create trigger tv_sessions_assert_kinds
  before insert or update of tv_device_id, user_id on public.tv_sessions
  for each row execute function public.tv_assert_remote_link_kinds();
create trigger tv_remote_grants_assert_kinds
  before insert or update of tv_device_id, phone_device_id, user_id on public.tv_remote_grants
  for each row execute function public.tv_assert_remote_link_kinds();
create trigger tv_commands_assert_kinds
  before insert or update of sender_device_id, user_id on public.tv_commands
  for each row execute function public.tv_assert_remote_link_kinds();

create or replace function public.tv_touch_updated_at()
returns trigger language plpgsql
set search_path = pg_catalog, public as $$
begin
  new.updated_at = now();
  return new;
end;
$$;
create trigger tv_devices_touch before update on public.tv_devices
  for each row execute function public.tv_touch_updated_at();
create trigger tv_sessions_touch before update on public.tv_sessions
  for each row execute function public.tv_touch_updated_at();

-- Claim parsing is defensive: malformed or missing device claims evaluate to
-- NULL/false rather than raising or falling back to account-only access.
create or replace function public.tv_claimed_device_id()
returns uuid language plpgsql stable security definer
set search_path = pg_catalog, public as $$
declare v text := auth.jwt() ->> 'chiroot_device_id';
begin
  if v is null or v !~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' then
    return null;
  end if;
  return v::uuid;
end;
$$;

create or replace function public.tv_claimed_device_version()
returns integer language plpgsql stable security definer
set search_path = pg_catalog, public as $$
declare v text := auth.jwt() ->> 'chiroot_device_version';
begin
  if v is null or v !~ '^[1-9][0-9]{0,8}$' then return null; end if;
  return v::integer;
end;
$$;

create or replace function public.tv_device_is_current(p_kind text)
returns boolean language sql stable security definer
set search_path = pg_catalog, public as $$
  select auth.role() = 'authenticated'
     and auth.uid() is not null
     and auth.jwt() ->> 'chiroot_device_kind' = p_kind
     and exists (
       select 1 from public.tv_devices d
       where d.id = public.tv_claimed_device_id()
         and d.user_id = auth.uid()
         and d.device_kind = p_kind
         and d.credential_version = public.tv_claimed_device_version()
         and d.revoked_at is null
         and d.credential_expires_at > now()
     );
$$;

create or replace function public.tv_phone_has_active_grant(p_tv_device_id uuid)
returns boolean language sql stable security definer
set search_path = pg_catalog, public as $$
  select public.tv_device_is_current('phone') and exists (
    select 1 from public.tv_remote_grants g
    where g.user_id = auth.uid()
      and g.tv_device_id = p_tv_device_id
      and g.phone_device_id = public.tv_claimed_device_id()
      and g.revoked_at is null and g.expires_at > now()
  );
$$;

create or replace function public.tv_can_read_session(p_tv_device_id uuid)
returns boolean language sql stable security definer
set search_path = pg_catalog, public as $$
  select (public.tv_device_is_current('tv') and public.tv_claimed_device_id() = p_tv_device_id)
      or public.tv_phone_has_active_grant(p_tv_device_id);
$$;

-- Unlike tv_phone_has_active_grant, this helper validates the stored sender
-- version. It is used at processing time by the TV, whose own claim is not the
-- phone sender claim.
create or replace function public.tv_phone_grant_is_current(
  p_phone_device_id uuid,
  p_tv_device_id uuid,
  p_sender_credential_version integer
) returns boolean language sql stable security definer
set search_path = pg_catalog, public as $$
  select exists (
    select 1
    from public.tv_devices p
    join public.tv_remote_grants g on g.phone_device_id = p.id
    where p.id = p_phone_device_id
      and p.user_id = auth.uid()
      and p.device_kind = 'phone'
      and p.credential_version = p_sender_credential_version
      and p.revoked_at is null and p.credential_expires_at > now()
      and g.user_id = auth.uid() and g.tv_device_id = p_tv_device_id
      and g.revoked_at is null and g.expires_at > now()
  );
$$;

alter table public.tv_devices enable row level security;
alter table public.tv_enrollment_challenges enable row level security;
alter table public.tv_sessions enable row level security;
alter table public.tv_remote_grants enable row level security;
alter table public.tv_commands enable row level security;

-- Device row visibility is deliberately self-only: another same-account
-- device must not enumerate credential metadata or impersonate a TV id.
create policy tv_devices_read_claimed_device on public.tv_devices for select to authenticated
  using (id = public.tv_claimed_device_id()
         and (public.tv_device_is_current('tv') or public.tv_device_is_current('phone')));

create policy tv_sessions_read_bound_device on public.tv_sessions for select to authenticated
  using (user_id = auth.uid() and revoked_at is null and lease_expires_at > now()
         and public.tv_can_read_session(tv_device_id));
create policy tv_sessions_insert_claimed_tv on public.tv_sessions for insert to authenticated
  with check (user_id = auth.uid() and public.tv_device_is_current('tv')
              and tv_device_id = public.tv_claimed_device_id()
              and revoked_at is null
              and lease_expires_at between now() and now() + interval '2 minutes');
create policy tv_sessions_update_claimed_tv on public.tv_sessions for update to authenticated
  using (user_id = auth.uid() and public.tv_device_is_current('tv')
         and tv_device_id = public.tv_claimed_device_id() and revoked_at is null)
  with check (user_id = auth.uid() and public.tv_device_is_current('tv')
              and tv_device_id = public.tv_claimed_device_id()
              and revoked_at is null
              and lease_expires_at between now() and now() + interval '2 minutes');

create policy tv_remote_grants_read_participant on public.tv_remote_grants for select to authenticated
  using (user_id = auth.uid()
         and (tv_device_id = public.tv_claimed_device_id() or phone_device_id = public.tv_claimed_device_id())
         and (public.tv_device_is_current('tv') or public.tv_device_is_current('phone')));

-- A phone can see only its own command; the intended TV can see commands for
-- its own session. Another paired phone cannot observe or alter it.
create policy tv_commands_read_sender_or_target_tv on public.tv_commands for select to authenticated
  using (user_id = auth.uid() and (
    (sender_device_id = public.tv_claimed_device_id() and public.tv_device_is_current('phone'))
    or exists (
      select 1 from public.tv_sessions s
      where s.id = session_id and s.user_id = auth.uid()
        and s.tv_device_id = public.tv_claimed_device_id()
        and public.tv_device_is_current('tv')
    )
  ));

-- There are intentionally no direct INSERT/UPDATE/DELETE policies for device
-- credentials, enrollment challenges, grants, or commands. Pairing, heartbeat,
-- command enqueue/claim/finalize, and issuer-admin changes are below.

create or replace function public.tv_begin_pairing(p_nonce_hash text)
returns jsonb language plpgsql security definer
set search_path = pg_catalog, public as $$
begin
  if not public.tv_device_is_current('tv') or p_nonce_hash is null or p_nonce_hash !~ '^[0-9a-f]{64}$' then
    return jsonb_build_object('ok', false, 'code', 'unauthorized');
  end if;
  update public.tv_devices set pair_nonce_hash = p_nonce_hash,
      pair_expires_at = now() + interval '5 minutes', updated_at = now()
    where id = public.tv_claimed_device_id();
  return jsonb_build_object('ok', true, 'expires_at', now() + interval '5 minutes');
end;
$$;

create or replace function public.tv_pair_remote(p_tv_device_id uuid, p_nonce_hash text)
returns jsonb language plpgsql security definer
set search_path = pg_catalog, public as $$
declare
  v_tv public.tv_devices%rowtype;
  v_session public.tv_sessions%rowtype;
begin
  if not public.tv_device_is_current('phone') or p_nonce_hash is null or p_nonce_hash !~ '^[0-9a-f]{64}$' then
    return jsonb_build_object('ok', false, 'code', 'unauthorized');
  end if;
  select * into v_tv from public.tv_devices
    where id = p_tv_device_id and user_id = auth.uid() and device_kind = 'tv'
      and revoked_at is null and credential_expires_at > now()
    for update;
  if not found or v_tv.pair_nonce_hash is distinct from p_nonce_hash
     or v_tv.pair_expires_at <= now() then
    return jsonb_build_object('ok', false, 'code', 'pairing_invalid');
  end if;
  select * into v_session from public.tv_sessions
    where tv_device_id = v_tv.id and user_id = auth.uid()
      and revoked_at is null and lease_expires_at > now();
  if not found then
    return jsonb_build_object('ok', false, 'code', 'session_offline');
  end if;
  update public.tv_devices set pair_nonce_hash = null, pair_expires_at = null, updated_at = now()
    where id = v_tv.id;
  insert into public.tv_remote_grants(tv_device_id, phone_device_id, user_id, expires_at)
    values (v_tv.id, public.tv_claimed_device_id(), auth.uid(), now() + interval '30 days')
    on conflict (tv_device_id, phone_device_id) do update
      set granted_at = now(), expires_at = excluded.expires_at, revoked_at = null;
  return jsonb_build_object('ok', true, 'session_id', v_session.id,
                            'grant_expires_at', now() + interval '30 days');
end;
$$;

create or replace function public.tv_revoke_remote(p_phone_device_id uuid)
returns jsonb language plpgsql security definer
set search_path = pg_catalog, public as $$
begin
  if not public.tv_device_is_current('tv') then
    return jsonb_build_object('ok', false, 'code', 'unauthorized');
  end if;
  update public.tv_remote_grants set revoked_at = now()
    where user_id = auth.uid() and tv_device_id = public.tv_claimed_device_id()
      and phone_device_id = p_phone_device_id and revoked_at is null;
  return jsonb_build_object('ok', true);
end;
$$;

create or replace function public.tv_device_heartbeat()
returns jsonb language plpgsql security definer
set search_path = pg_catalog, public as $$
begin
  if not (public.tv_device_is_current('tv') or public.tv_device_is_current('phone')) then
    return jsonb_build_object('ok', false, 'code', 'unauthorized');
  end if;
  update public.tv_devices set last_seen_at = now(), updated_at = now()
    where id = public.tv_claimed_device_id();
  if public.tv_device_is_current('tv') then
    update public.tv_sessions set lease_expires_at = now() + interval '90 seconds', updated_at = now()
      where user_id = auth.uid() and tv_device_id = public.tv_claimed_device_id() and revoked_at is null;
  end if;
  return jsonb_build_object('ok', true);
end;
$$;

-- The server clock sets created_at, sender id, user id, and credential version.
-- `p_command_id` is a phone-generated UUID idempotency key; re-sending it only
-- returns duplicate=true after the same caller/session authorization succeeds.
create or replace function public.tv_enqueue_command(
  p_command_id uuid,
  p_session_id uuid,
  p_cmd text,
  p_args jsonb default '{}'::jsonb,
  p_version_expect bigint default 0
) returns jsonb language plpgsql security definer
set search_path = pg_catalog, public as $$
declare
  v_session public.tv_sessions%rowtype;
  v_inserted uuid;
  v_same boolean;
begin
  if not public.tv_device_is_current('phone')
     or p_command_id is null or p_cmd is null or p_args is null or p_version_expect is null
     or p_cmd not in ('play', 'pause', 'next', 'previous', 'seek', 'set_volume', 'select_track', 'queue_add', 'queue_remove', 'queue_move', 'set_shuffle', 'set_repeat')
     or jsonb_typeof(p_args) <> 'object'
     or p_version_expect < 0 then
    return jsonb_build_object('ok', false, 'code', 'unauthorized_or_invalid');
  end if;
  select * into v_session from public.tv_sessions
    where id = p_session_id and user_id = auth.uid() and revoked_at is null and lease_expires_at > now();
  if not found or not public.tv_phone_has_active_grant(v_session.tv_device_id) then
    return jsonb_build_object('ok', false, 'code', 'session_or_grant_invalid');
  end if;
  insert into public.tv_commands(id, session_id, sender_device_id, user_id,
                                 sender_credential_version, cmd, args, version_expect)
    values (p_command_id, p_session_id, public.tv_claimed_device_id(), auth.uid(),
            public.tv_claimed_device_version(), p_cmd, p_args, p_version_expect)
    on conflict (id) do nothing returning id into v_inserted;
  if v_inserted is not null then
    return jsonb_build_object('ok', true, 'duplicate', false, 'command_id', p_command_id);
  end if;
  select exists (
    select 1 from public.tv_commands c
    where c.id = p_command_id and c.user_id = auth.uid()
      and c.session_id = p_session_id and c.sender_device_id = public.tv_claimed_device_id()
  ) into v_same;
  if v_same then
    return jsonb_build_object('ok', true, 'duplicate', true, 'command_id', p_command_id);
  end if;
  return jsonb_build_object('ok', false, 'code', 'command_id_collision');
end;
$$;

-- Run on TV immediately before journaled Media3 work. A claimed command is
-- never automatically retried: this intentionally favors at-most-once remote
-- effects over a duplicate Next/Previous/queue mutation after process death.
create or replace function public.tv_claim_command(p_command_id uuid)
returns jsonb language plpgsql security definer
set search_path = pg_catalog, public as $$
declare
  v_command public.tv_commands%rowtype;
  v_session public.tv_sessions%rowtype;
begin
  if not public.tv_device_is_current('tv') then
    return jsonb_build_object('ok', false, 'code', 'unauthorized');
  end if;
  select * into v_command from public.tv_commands
    where id = p_command_id and user_id = auth.uid() for update;
  if not found then return jsonb_build_object('ok', false, 'code', 'not_found'); end if;
  select * into v_session from public.tv_sessions
    where id = v_command.session_id and user_id = auth.uid() for update;
  if not found then return jsonb_build_object('ok', false, 'code', 'not_found'); end if;
  -- A different same-account TV must not be able to consume or reject this
  -- command. Only the intended TV may write the command's terminal state.
  if v_session.tv_device_id <> public.tv_claimed_device_id() then
    return jsonb_build_object('ok', false, 'code', 'unauthorized');
  end if;
  if v_session.revoked_at is not null or v_session.lease_expires_at <= now()
     or v_command.created_at < now() - interval '10 seconds'
     or v_command.claimed_at is not null or v_command.processed_at is not null or v_command.rejected_at is not null
     or not public.tv_phone_grant_is_current(v_command.sender_device_id, v_session.tv_device_id,
                                             v_command.sender_credential_version) then
    update public.tv_commands set rejected_at = now(), reject_code = 'stale_or_unauthorized'
      where id = p_command_id and rejected_at is null and processed_at is null;
    return jsonb_build_object('ok', false, 'code', 'stale_or_unauthorized');
  end if;
  update public.tv_commands set claimed_at = now(), claimed_by_tv_device_id = public.tv_claimed_device_id()
    where id = p_command_id;
  return jsonb_build_object('ok', true, 'cmd', v_command.cmd, 'args', v_command.args,
                            'version_expect', v_command.version_expect,
                            'sender_device_id', v_command.sender_device_id);
end;
$$;

-- The TV calls this after its durable local command journal decides the result.
-- A successful player application is followed by the normal TV-only session
-- snapshot update with last_cmd_id/version; the phone treats that snapshot as
-- the acknowledgement, never local optimistic state.
create or replace function public.tv_finalize_command(
  p_command_id uuid,
  p_applied boolean,
  p_reject_code text default null
) returns jsonb language plpgsql security definer
set search_path = pg_catalog, public as $$
declare v_count integer;
begin
  if not public.tv_device_is_current('tv') or p_applied is null
     or (not p_applied and (p_reject_code is null or char_length(p_reject_code) > 80)) then
    return jsonb_build_object('ok', false, 'code', 'unauthorized_or_invalid');
  end if;
  update public.tv_commands
    set processed_at = case when p_applied then now() else null end,
        rejected_at = case when p_applied then null else now() end,
        reject_code = case when p_applied then null else p_reject_code end
    where id = p_command_id and user_id = auth.uid()
      and claimed_by_tv_device_id = public.tv_claimed_device_id()
      and claimed_at is not null and processed_at is null and rejected_at is null;
  get diagnostics v_count = row_count;
  return jsonb_build_object('ok', v_count = 1);
end;
$$;

-- Server-only issuer administration. These functions are not callable by
-- authenticated/anon clients, and every one refuses anything except the
-- service_role used inside the reviewed Edge Function.
create or replace function public.tv_admin_create_tv_enrollment_challenge(
  p_user_id uuid, p_challenge_hash text, p_expires_at timestamptz
) returns uuid language plpgsql security definer
set search_path = pg_catalog, public as $$
declare v_id uuid;
begin
  if auth.role() <> 'service_role' then raise insufficient_privilege; end if;
  if p_challenge_hash !~ '^[0-9a-f]{64}$' or p_expires_at not between now() and now() + interval '10 minutes' then
    raise exception 'invalid enrollment challenge' using errcode = '22023';
  end if;
  insert into public.tv_enrollment_challenges(user_id, challenge_hash, expires_at)
    values (p_user_id, p_challenge_hash, p_expires_at) returning id into v_id;
  return v_id;
end;
$$;

create or replace function public.tv_admin_complete_tv_enrollment(
  p_challenge_id uuid, p_user_id uuid, p_challenge_hash text, p_device_label text,
  p_credential_hash text, p_credential_expires_at timestamptz,
  p_device_public_key_jwk jsonb, p_attestation_key_id text
) returns uuid language plpgsql security definer
set search_path = pg_catalog, public as $$
declare v_id uuid;
begin
  if auth.role() <> 'service_role' then raise insufficient_privilege; end if;
  if p_challenge_hash !~ '^[0-9a-f]{64}$' or p_credential_hash !~ '^[0-9a-f]{64}$'
     or p_device_label is null or char_length(p_device_label) not between 1 and 80
     or p_device_public_key_jwk is null
     or p_credential_expires_at <= now() then
    raise exception 'invalid TV enrollment data' using errcode = '22023';
  end if;
  update public.tv_enrollment_challenges set consumed_at = now()
    where id = p_challenge_id and user_id = p_user_id and challenge_hash = p_challenge_hash
      and consumed_at is null and expires_at > now();
  if not found then raise exception 'enrollment challenge rejected' using errcode = '28000'; end if;
  insert into public.tv_devices(user_id, device_kind, device_label, credential_hash,
                                credential_expires_at, device_public_key_jwk, attestation_key_id)
    values (p_user_id, 'tv', p_device_label, p_credential_hash, p_credential_expires_at,
            p_device_public_key_jwk, p_attestation_key_id)
    returning id into v_id;
  return v_id;
end;
$$;

create or replace function public.tv_admin_enroll_phone(
  p_user_id uuid, p_device_label text, p_credential_hash text, p_credential_expires_at timestamptz
) returns uuid language plpgsql security definer
set search_path = pg_catalog, public as $$
declare v_id uuid;
begin
  if auth.role() <> 'service_role' then raise insufficient_privilege; end if;
  if p_credential_hash !~ '^[0-9a-f]{64}$' or p_device_label is null
     or char_length(p_device_label) not between 1 and 80 or p_credential_expires_at <= now() then
    raise exception 'invalid phone enrollment data' using errcode = '22023';
  end if;
  insert into public.tv_devices(user_id, device_kind, device_label, credential_hash, credential_expires_at)
    values (p_user_id, 'phone', p_device_label, p_credential_hash, p_credential_expires_at)
    returning id into v_id;
  return v_id;
end;
$$;

create or replace function public.tv_admin_rotate_device_credential(
  p_device_id uuid, p_user_id uuid, p_old_credential_hash text,
  p_new_credential_hash text, p_new_expires_at timestamptz
) returns integer language plpgsql security definer
set search_path = pg_catalog, public as $$
declare v_version integer;
begin
  if auth.role() <> 'service_role' then raise insufficient_privilege; end if;
  if p_old_credential_hash !~ '^[0-9a-f]{64}$' or p_new_credential_hash !~ '^[0-9a-f]{64}$'
     or p_new_expires_at <= now() then raise exception 'invalid credential rotation' using errcode = '22023'; end if;
  update public.tv_devices set credential_hash = p_new_credential_hash,
      credential_version = credential_version + 1, credential_expires_at = p_new_expires_at,
      updated_at = now()
    where id = p_device_id and user_id = p_user_id and credential_hash = p_old_credential_hash
      and revoked_at is null and credential_expires_at > now()
    returning credential_version into v_version;
  if not found then raise exception 'credential rejected' using errcode = '28000'; end if;
  return v_version;
end;
$$;

create or replace function public.tv_admin_revoke_device(p_device_id uuid, p_user_id uuid)
returns boolean language plpgsql security definer
set search_path = pg_catalog, public as $$
begin
  if auth.role() <> 'service_role' then raise insufficient_privilege; end if;
  update public.tv_devices set revoked_at = coalesce(revoked_at, now()), updated_at = now()
    where id = p_device_id and user_id = p_user_id;
  if not found then return false; end if;
  update public.tv_remote_grants set revoked_at = coalesce(revoked_at, now())
    where user_id = p_user_id and (tv_device_id = p_device_id or phone_device_id = p_device_id);
  update public.tv_sessions set revoked_at = coalesce(revoked_at, now()), updated_at = now()
    where user_id = p_user_id and tv_device_id = p_device_id;
  return true;
end;
$$;

-- Explicit privileges: RLS is an additional layer, not a substitute for table
-- grants. Authenticated clients have only the minimum read/write surface.
revoke all on table public.tv_devices, public.tv_enrollment_challenges, public.tv_sessions,
  public.tv_remote_grants, public.tv_commands from public, anon, authenticated;
grant usage on schema public to authenticated;
grant select on public.tv_devices, public.tv_sessions, public.tv_remote_grants, public.tv_commands to authenticated;
grant insert, update on public.tv_sessions to authenticated;
-- The issuer's service role is server-only and needs sanitized list/token reads
-- plus its reviewed admin RPC calls. No client ever receives this role/key.
grant select, insert, update, delete on public.tv_devices, public.tv_enrollment_challenges,
  public.tv_sessions, public.tv_remote_grants, public.tv_commands to service_role;

revoke all on function public.tv_claimed_device_id() from public;
revoke all on function public.tv_claimed_device_version() from public;
revoke all on function public.tv_device_is_current(text) from public;
revoke all on function public.tv_phone_has_active_grant(uuid) from public;
revoke all on function public.tv_can_read_session(uuid) from public;
revoke all on function public.tv_phone_grant_is_current(uuid, uuid, integer) from public;
grant execute on function public.tv_claimed_device_id(), public.tv_claimed_device_version(),
  public.tv_device_is_current(text), public.tv_phone_has_active_grant(uuid),
  public.tv_can_read_session(uuid), public.tv_phone_grant_is_current(uuid, uuid, integer) to authenticated;

revoke all on function public.tv_begin_pairing(text), public.tv_pair_remote(uuid, text),
  public.tv_revoke_remote(uuid), public.tv_device_heartbeat(),
  public.tv_enqueue_command(uuid, uuid, text, jsonb, bigint), public.tv_claim_command(uuid),
  public.tv_finalize_command(uuid, boolean, text) from public;
grant execute on function public.tv_begin_pairing(text), public.tv_pair_remote(uuid, text),
  public.tv_revoke_remote(uuid), public.tv_device_heartbeat(),
  public.tv_enqueue_command(uuid, uuid, text, jsonb, bigint), public.tv_claim_command(uuid),
  public.tv_finalize_command(uuid, boolean, text) to authenticated;

revoke all on function public.tv_admin_create_tv_enrollment_challenge(uuid, text, timestamptz),
  public.tv_admin_complete_tv_enrollment(uuid, uuid, text, text, text, timestamptz, jsonb, text),
  public.tv_admin_enroll_phone(uuid, text, text, timestamptz),
  public.tv_admin_rotate_device_credential(uuid, uuid, text, text, timestamptz),
  public.tv_admin_revoke_device(uuid, uuid) from public, anon, authenticated;
grant execute on function public.tv_admin_create_tv_enrollment_challenge(uuid, text, timestamptz),
  public.tv_admin_complete_tv_enrollment(uuid, uuid, text, text, text, timestamptz, jsonb, text),
  public.tv_admin_enroll_phone(uuid, text, text, timestamptz),
  public.tv_admin_rotate_device_credential(uuid, uuid, text, text, timestamptz),
  public.tv_admin_revoke_device(uuid, uuid) to service_role;

-- Only state and command rows need postgres_changes. Credential, enrollment,
-- and grant rows are intentionally excluded from the publication.
do $$
begin
  if not exists (select 1 from pg_publication where pubname = 'supabase_realtime') then
    raise exception 'supabase_realtime publication is required';
  end if;
  alter publication supabase_realtime add table public.tv_sessions;
  alter publication supabase_realtime add table public.tv_commands;
end;
$$;

commit;

-- Planned cleanup, not part of this proposal: expiry/revocation already denies
-- access; cleanup timing never restores access. A server-only job may delete
-- non-published challenges/grants/devices after the agreed audit window. It
-- MUST NOT DELETE tv_sessions or tv_commands while they are in the Realtime
-- publication and subscribers may exist: Postgres Changes has special DELETE
-- authorization limitations. Physical deletion of published rows requires a
-- separately reviewed maintenance flow that first removes the table from the
-- publication, drains/disconnects subscribers, deletes/archives, then restores
-- the publication and validates cross-account delivery isolation.
