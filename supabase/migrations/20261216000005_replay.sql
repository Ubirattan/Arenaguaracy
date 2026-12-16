-- =====================================================================
-- ARENA REPLAY — lances gravados pelas câmeras da quadra
-- =====================================================================

-- Campos/quadras com câmeras
create table public.replay_courts (
  id          uuid primary key default gen_random_uuid(),
  name        text not null unique,                 -- ex.: "Quadra 1"
  code        text not null unique check (code ~ '^[A-Za-z0-9-]{1,12}$'), -- código digitado no app
  active      boolean not null default true,
  created_at  timestamptz not null default now()
);

-- Aparelhos da quadra (TV Box). Autenticam com um token; guardamos só o hash.
create table public.replay_devices (
  id              uuid primary key default gen_random_uuid(),
  court_id        uuid not null references public.replay_courts(id) on delete cascade,
  name            text not null,
  token_hash      text not null unique,             -- sha256 hex do token do aparelho
  active          boolean not null default true,
  last_seen_at    timestamptz,
  last_status     jsonb,
  created_at      timestamptz not null default now()
);

-- Horários reservados à escolinha: lances gravados nesses períodos
-- NÃO aparecem na busca pública (proteção de menores / LGPD).
create table public.replay_private_windows (
  id          uuid primary key default gen_random_uuid(),
  court_id    uuid references public.replay_courts(id) on delete cascade, -- nulo = todas as quadras
  weekday     smallint not null check (weekday between 0 and 6),
  start_time  time not null,
  end_time    time not null,
  description text,
  check (end_time > start_time)
);

-- Lances
create table public.replay_clips (
  id             uuid primary key default gen_random_uuid(),
  court_id       uuid not null references public.replay_courts(id) on delete cascade,
  device_id      uuid references public.replay_devices(id) on delete set null,
  camera_label   text not null default 'A',         -- lado da quadra
  recorded_at    timestamptz not null,               -- momento em que o botão foi apertado
  duration_s     smallint not null default 20 check (duration_s between 1 and 300),
  bucket         text not null check (bucket in ('replays-public', 'replays-private')),
  storage_path   text not null,
  thumb_path     text,
  size_bytes     bigint,
  status         text not null default 'enviando' check (status in ('enviando', 'pronto', 'erro')),
  is_private     boolean not null default false,
  expires_at     timestamptz not null default now() + interval '15 days',
  created_at     timestamptz not null default now(),
  unique (bucket, storage_path)
);
create index replay_clips_court_time_idx on public.replay_clips(court_id, recorded_at desc);
create index replay_clips_expires_idx on public.replay_clips(expires_at);

-- Patrocinadores exibidos na faixa do vídeo
create table public.replay_sponsors (
  id          uuid primary key default gen_random_uuid(),
  name        text not null,
  image_path  text not null,                        -- caminho no bucket 'replay-sponsors'
  position    smallint not null default 0,
  active      boolean not null default true,
  created_at  timestamptz not null default now()
);

-- Configurações do replay
alter table public.settings
  add column replay_retention_days smallint not null default 15 check (replay_retention_days between 1 and 90),
  add column replay_clip_seconds   smallint not null default 20 check (replay_clip_seconds between 5 and 60);

-- ---------------------------------------------------------------------
-- O momento cai num horário da escolinha?
-- ---------------------------------------------------------------------
create or replace function public.replay_is_private_time(p_court uuid, p_at timestamptz)
returns boolean language sql stable security definer set search_path = public as $$
  select exists (
    select 1 from public.replay_private_windows w
    where (w.court_id is null or w.court_id = p_court)
      and w.weekday = extract(dow from (p_at at time zone 'America/Sao_Paulo'))::int
      and (p_at at time zone 'America/Sao_Paulo')::time between w.start_time and w.end_time
  )
$$;

-- ---------------------------------------------------------------------
-- Busca pública de lances (como no app da quadra: campo + dia + horário)
-- Retorna só lances públicos e prontos. Acessível sem login.
-- ---------------------------------------------------------------------
create or replace function public.replay_search(
  p_court_code text, p_day date, p_start time default '00:00', p_minutes int default 1440
) returns table (
  id uuid, camera_label text, recorded_at timestamptz, duration_s smallint,
  storage_path text, thumb_path text
) language sql stable security definer set search_path = public as $$
  select c.id, c.camera_label, c.recorded_at, c.duration_s, c.storage_path, c.thumb_path
    from public.replay_clips c
    join public.replay_courts ct on ct.id = c.court_id and ct.active
   where lower(ct.code) = lower(trim(p_court_code))
     and c.status = 'pronto' and not c.is_private and c.bucket = 'replays-public'
     and c.expires_at > now()
     and c.recorded_at >= ((p_day + p_start) at time zone 'America/Sao_Paulo')
     and c.recorded_at <  ((p_day + p_start) at time zone 'America/Sao_Paulo') + make_interval(mins => least(greatest(p_minutes, 1), 1440))
   order by c.recorded_at desc
   limit 200
$$;

-- Lista pública de quadras ativas (nome e código) e patrocinadores ativos
create or replace function public.replay_public_courts()
returns table (name text, code text) language sql stable security definer set search_path = public as $$
  select name, code from public.replay_courts where active order by name
$$;

-- Aparelho: valida token (sha256 hex) e retorna dados. Usado pela Edge Function.
create or replace function public.replay_device_by_token(p_token_hash text)
returns table (device_id uuid, court_id uuid, court_code text)
language sql stable security definer set search_path = public as $$
  select d.id, d.court_id, c.code
    from public.replay_devices d join public.replay_courts c on c.id = d.court_id
   where d.token_hash = p_token_hash and d.active and c.active
$$;

-- Limpeza de lances vencidos (chamada pela Edge Function / agendamento)
create or replace function public.replay_expired(p_limit int default 500)
returns table (id uuid, bucket text, storage_path text, thumb_path text)
language sql stable security definer set search_path = public as $$
  select id, bucket, storage_path, thumb_path from public.replay_clips
   where expires_at <= now() order by expires_at limit p_limit
$$;

-- ---------------------------------------------------------------------
-- RLS
-- ---------------------------------------------------------------------
alter table public.replay_courts          enable row level security;
alter table public.replay_devices         enable row level security;
alter table public.replay_private_windows enable row level security;
alter table public.replay_clips           enable row level security;
alter table public.replay_sponsors        enable row level security;

create policy replay_courts_read  on public.replay_courts for select to authenticated using (true);
create policy replay_courts_admin on public.replay_courts for all to authenticated using (public.is_admin()) with check (public.is_admin());

create policy replay_devices_admin on public.replay_devices for all to authenticated using (public.is_admin()) with check (public.is_admin());

create policy replay_windows_read  on public.replay_private_windows for select to authenticated using (true);
create policy replay_windows_admin on public.replay_private_windows for all to authenticated using (public.is_admin()) with check (public.is_admin());

-- Lances: admin vê tudo; professor/responsável logados veem os lances
-- (inclusive os da escolinha). Público geral só pela função replay_search.
create policy replay_clips_admin on public.replay_clips for all to authenticated using (public.is_admin()) with check (public.is_admin());
create policy replay_clips_members_read on public.replay_clips for select to authenticated
  using (status = 'pronto' and public.current_user_role() in ('professor', 'responsavel'));

create policy replay_sponsors_read  on public.replay_sponsors for select to authenticated using (true);
create policy replay_sponsors_admin on public.replay_sponsors for all to authenticated using (public.is_admin()) with check (public.is_admin());

-- Funções públicas (sem login) — somente leitura e sem dados pessoais
grant execute on function public.replay_search(text, date, time, int) to anon, authenticated;
grant execute on function public.replay_public_courts() to anon, authenticated;
-- Funções de servidor: somente service_role (Edge Functions)
revoke execute on function public.replay_device_by_token(text) from public, anon, authenticated;
revoke execute on function public.replay_expired(int) from public, anon, authenticated;

-- ---------------------------------------------------------------------
-- Cadastro de aparelho (admin). Gera o token UMA vez; o banco guarda só o hash.
-- ---------------------------------------------------------------------
create or replace function public.replay_create_device(p_court uuid, p_name text)
returns text language plpgsql security definer set search_path = public as $$
declare v_token text;
begin
  if not public.is_admin() then
    raise exception 'Apenas administradores podem cadastrar aparelhos.' using errcode = '42501';
  end if;
  v_token := 'arp_' || replace(gen_random_uuid()::text, '-', '') || replace(gen_random_uuid()::text, '-', '');
  insert into public.replay_devices (court_id, name, token_hash)
  values (p_court, p_name, encode(sha256(convert_to(v_token, 'UTF8')), 'hex'));
  return v_token;
end $$;
grant execute on function public.replay_create_device(uuid, text) to authenticated;
