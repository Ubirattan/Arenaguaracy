-- =====================================================================
-- ARENA GUARACY — INSTALAÇÃO COMPLETA DO BANCO DE DADOS
-- Cole TODO este arquivo no SQL Editor do Supabase e clique em RUN.
-- Execute UMA ÚNICA VEZ, em um projeto novo.
-- (Gerado a partir de supabase/migrations/ — não edite este arquivo à mão.)
-- =====================================================================


-- >>>>> 20261110000001_schema.sql
-- =====================================================================
-- ARENA GUARACY — Esquema principal do banco de dados
-- Etapa 1: estrutura relacional
-- =====================================================================

create extension if not exists pgcrypto;

-- ---------------------------------------------------------------------
-- Tipos enumerados
-- ---------------------------------------------------------------------
create type public.user_role         as enum ('admin', 'professor', 'responsavel');
create type public.athlete_status    as enum ('ativo', 'inativo', 'suspenso');
create type public.invoice_status    as enum ('pendente', 'pago', 'cancelado');
create type public.payment_method    as enum ('dinheiro', 'pix', 'cartao_credito', 'cartao_debito', 'transferencia', 'boleto', 'outro');
create type public.attendance_status as enum ('presente', 'falta', 'falta_justificada');
create type public.announcement_type as enum ('aviso_geral', 'alteracao_horario', 'cancelamento', 'evento', 'campeonato', 'outro');
create type public.announcement_audience as enum ('todos', 'turma', 'individual');

-- ---------------------------------------------------------------------
-- Função utilitária: updated_at automático
-- ---------------------------------------------------------------------
create or replace function public.set_updated_at()
returns trigger language plpgsql as $$
begin
  new.updated_at := now();
  return new;
end $$;

-- ---------------------------------------------------------------------
-- Configurações gerais (linha única)
-- ---------------------------------------------------------------------
create table public.settings (
  id            boolean primary key default true check (id),
  school_name   text not null default 'Arena Guaracy',
  logo_url      text,
  invoice_due_day smallint not null default 10 check (invoice_due_day between 1 and 28),
  updated_at    timestamptz not null default now()
);
insert into public.settings (id) values (true);

-- ---------------------------------------------------------------------
-- Perfis de usuário (1:1 com auth.users)
-- ---------------------------------------------------------------------
create table public.profiles (
  id          uuid primary key references auth.users(id) on delete cascade,
  full_name   text not null default '',
  email       text not null,
  phone       text,
  role        public.user_role not null default 'responsavel',
  active      boolean not null default true,
  created_at  timestamptz not null default now(),
  updated_at  timestamptz not null default now()
);
create index profiles_role_idx on public.profiles(role);
create trigger profiles_updated_at before update on public.profiles
  for each row execute function public.set_updated_at();

-- ---------------------------------------------------------------------
-- Responsáveis (podem existir sem conta de acesso)
-- ---------------------------------------------------------------------
create table public.guardians (
  id              uuid primary key default gen_random_uuid(),
  profile_id      uuid unique references public.profiles(id) on delete set null,
  full_name       text not null check (length(trim(full_name)) >= 3),
  cpf             text unique,
  phone           text not null,
  phone_secondary text,
  email           text,
  address         text,
  lgpd_consent_at timestamptz,          -- data do aceite do termo LGPD
  notes           text,
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now()
);
create index guardians_name_idx on public.guardians using btree (lower(full_name));
create trigger guardians_updated_at before update on public.guardians
  for each row execute function public.set_updated_at();

-- ---------------------------------------------------------------------
-- Professores
-- ---------------------------------------------------------------------
create table public.teachers (
  id          uuid primary key default gen_random_uuid(),
  profile_id  uuid unique references public.profiles(id) on delete set null,
  full_name   text not null check (length(trim(full_name)) >= 3),
  phone       text,
  email       text,
  specialty   text,
  active      boolean not null default true,
  created_at  timestamptz not null default now(),
  updated_at  timestamptz not null default now()
);
create trigger teachers_updated_at before update on public.teachers
  for each row execute function public.set_updated_at();

-- ---------------------------------------------------------------------
-- Categorias por idade (ex.: Sub-9). Definidas pela escola.
-- ---------------------------------------------------------------------
create table public.categories (
  id          uuid primary key default gen_random_uuid(),
  name        text not null unique,
  min_age     smallint not null check (min_age >= 0),
  max_age     smallint not null,
  active      boolean not null default true,
  created_at  timestamptz not null default now(),
  check (max_age >= min_age)
);

-- ---------------------------------------------------------------------
-- Planos
-- ---------------------------------------------------------------------
create table public.plans (
  id                 uuid primary key default gen_random_uuid(),
  name               text not null unique,
  sessions_per_week  smallint not null check (sessions_per_week between 1 and 7),
  monthly_price      numeric(10,2) not null check (monthly_price >= 0),
  active             boolean not null default true,
  created_at         timestamptz not null default now(),
  updated_at         timestamptz not null default now()
);
create trigger plans_updated_at before update on public.plans
  for each row execute function public.set_updated_at();

-- Planos oficiais da Arena Guaracy
insert into public.plans (name, sessions_per_week, monthly_price) values
  ('Plano 1', 1, 50.00),
  ('Plano 2', 2, 75.00),
  ('Plano 3', 3, 90.00);

-- ---------------------------------------------------------------------
-- Atletas
-- ---------------------------------------------------------------------
create table public.athletes (
  id               uuid primary key default gen_random_uuid(),
  full_name        text not null check (length(trim(full_name)) >= 3),
  birth_date       date not null check (birth_date > date '1900-01-01'),
  category_id      uuid references public.categories(id) on delete set null,
  plan_id          uuid references public.plans(id) on delete restrict,
  email            text,
  address          text,
  enrollment_date  date not null default current_date,
  status           public.athlete_status not null default 'ativo',
  notes            text,
  image_consent    boolean not null default false,  -- autorização de uso de imagem
  archived_at      timestamptz,                     -- arquivamento (exclusão lógica)
  created_at       timestamptz not null default now(),
  updated_at       timestamptz not null default now()
);
create index athletes_name_idx on public.athletes (lower(full_name));
create index athletes_status_idx on public.athletes (status) where archived_at is null;
create index athletes_category_idx on public.athletes (category_id);
create trigger athletes_updated_at before update on public.athletes
  for each row execute function public.set_updated_at();

-- Vínculo atleta x responsável (N:N — um responsável pode ter vários filhos)
create table public.athlete_guardians (
  athlete_id    uuid not null references public.athletes(id) on delete cascade,
  guardian_id   uuid not null references public.guardians(id) on delete cascade,
  relationship  text,                -- pai, mãe, avó, tutor...
  is_primary    boolean not null default false,
  created_at    timestamptz not null default now(),
  primary key (athlete_id, guardian_id)
);
create index athlete_guardians_guardian_idx on public.athlete_guardians(guardian_id);
-- no máximo um responsável principal por atleta
create unique index athlete_guardians_one_primary on public.athlete_guardians(athlete_id) where is_primary;

-- ---------------------------------------------------------------------
-- Turmas e horários
-- ---------------------------------------------------------------------
create table public.classes (
  id            uuid primary key default gen_random_uuid(),
  name          text not null unique,
  category_id   uuid references public.categories(id) on delete set null,
  teacher_id    uuid references public.teachers(id) on delete set null,
  location      text not null,
  max_athletes  smallint not null default 20 check (max_athletes > 0),
  active        boolean not null default true,
  created_at    timestamptz not null default now(),
  updated_at    timestamptz not null default now()
);
create index classes_teacher_idx on public.classes(teacher_id);
create trigger classes_updated_at before update on public.classes
  for each row execute function public.set_updated_at();

create table public.class_schedules (
  id          uuid primary key default gen_random_uuid(),
  class_id    uuid not null references public.classes(id) on delete cascade,
  weekday     smallint not null check (weekday between 0 and 6), -- 0 = domingo
  start_time  time not null,
  end_time    time not null,
  check (end_time > start_time)
);
create index class_schedules_class_idx on public.class_schedules(class_id);

-- Matrículas em turmas
create table public.class_enrollments (
  id          uuid primary key default gen_random_uuid(),
  athlete_id  uuid not null references public.athletes(id) on delete cascade,
  class_id    uuid not null references public.classes(id) on delete cascade,
  start_date  date not null default current_date,
  end_date    date,
  active      boolean not null default true,
  created_at  timestamptz not null default now(),
  check (end_date is null or end_date >= start_date)
);
create unique index class_enrollments_active_uniq on public.class_enrollments(athlete_id, class_id) where active;
create index class_enrollments_class_idx on public.class_enrollments(class_id) where active;

-- ---------------------------------------------------------------------
-- Financeiro
-- ---------------------------------------------------------------------
create table public.invoices (
  id               uuid primary key default gen_random_uuid(),
  athlete_id       uuid not null references public.athletes(id) on delete restrict,
  plan_id          uuid references public.plans(id) on delete set null,
  reference_month  date not null check (extract(day from reference_month) = 1), -- 1º dia do mês
  amount           numeric(10,2) not null check (amount >= 0),
  discount         numeric(10,2) not null default 0 check (discount >= 0),
  due_date         date not null,
  status           public.invoice_status not null default 'pendente',
  paid_at          timestamptz,
  notes            text,
  created_by       uuid references public.profiles(id) on delete set null,
  created_at       timestamptz not null default now(),
  updated_at       timestamptz not null default now(),
  unique (athlete_id, reference_month),
  check (discount <= amount)
);
create index invoices_status_due_idx on public.invoices(status, due_date);
create index invoices_month_idx on public.invoices(reference_month);
create trigger invoices_updated_at before update on public.invoices
  for each row execute function public.set_updated_at();

create table public.payments (
  id               uuid primary key default gen_random_uuid(),
  invoice_id       uuid not null references public.invoices(id) on delete restrict,
  amount           numeric(10,2) not null check (amount > 0),
  method           public.payment_method not null,
  paid_at          timestamptz not null default now(),
  -- Estrutura para futura integração com Pix / cartão:
  provider         text,          -- ex.: 'mercadopago', 'asaas', 'stripe'
  provider_txid    text,          -- id da transação no provedor
  provider_payload jsonb,
  notes            text,
  registered_by    uuid references public.profiles(id) on delete set null,
  created_at       timestamptz not null default now()
);
create index payments_invoice_idx on public.payments(invoice_id);
create unique index payments_provider_txid_uniq on public.payments(provider, provider_txid) where provider_txid is not null;

-- ---------------------------------------------------------------------
-- Presença
-- ---------------------------------------------------------------------
create table public.attendances (
  id             uuid primary key default gen_random_uuid(),
  class_id       uuid not null references public.classes(id) on delete cascade,
  athlete_id     uuid not null references public.athletes(id) on delete cascade,
  session_date   date not null,
  status         public.attendance_status not null,
  justification  text,
  recorded_by    uuid references public.profiles(id) on delete set null,
  created_at     timestamptz not null default now(),
  updated_at     timestamptz not null default now(),
  unique (class_id, athlete_id, session_date)
);
create index attendances_athlete_idx on public.attendances(athlete_id, session_date);
create trigger attendances_updated_at before update on public.attendances
  for each row execute function public.set_updated_at();

-- Observações dos professores sobre os atletas
create table public.athlete_notes (
  id                  uuid primary key default gen_random_uuid(),
  athlete_id          uuid not null references public.athletes(id) on delete cascade,
  author_id           uuid references public.profiles(id) on delete set null,
  content             text not null check (length(trim(content)) > 0),
  visible_to_guardian boolean not null default false,
  created_at          timestamptz not null default now()
);
create index athlete_notes_athlete_idx on public.athlete_notes(athlete_id);

-- ---------------------------------------------------------------------
-- Comunicados
-- ---------------------------------------------------------------------
create table public.announcements (
  id            uuid primary key default gen_random_uuid(),
  title         text not null check (length(trim(title)) > 0),
  body          text not null,
  type          public.announcement_type not null default 'aviso_geral',
  audience      public.announcement_audience not null default 'todos',
  class_id      uuid references public.classes(id) on delete cascade,
  athlete_id    uuid references public.athletes(id) on delete cascade,
  event_date    timestamptz,
  published_at  timestamptz not null default now(),
  expires_at    timestamptz,
  created_by    uuid references public.profiles(id) on delete set null,
  created_at    timestamptz not null default now(),
  check (
    (audience = 'todos'      and class_id is null and athlete_id is null) or
    (audience = 'turma'      and class_id is not null and athlete_id is null) or
    (audience = 'individual' and athlete_id is not null and class_id is null)
  )
);
create index announcements_published_idx on public.announcements(published_at desc);

create table public.announcement_reads (
  announcement_id uuid not null references public.announcements(id) on delete cascade,
  profile_id      uuid not null references public.profiles(id) on delete cascade,
  read_at         timestamptz not null default now(),
  primary key (announcement_id, profile_id)
);

-- Fila para futuras notificações (e-mail / WhatsApp). Processada por
-- Edge Function quando houver integração configurada.
create table public.notification_outbox (
  id            uuid primary key default gen_random_uuid(),
  channel       text not null check (channel in ('email', 'whatsapp', 'push')),
  recipient     text not null,
  subject       text,
  body          text not null,
  announcement_id uuid references public.announcements(id) on delete set null,
  status        text not null default 'pendente' check (status in ('pendente', 'enviado', 'erro', 'cancelado')),
  attempts      smallint not null default 0,
  last_error    text,
  created_at    timestamptz not null default now(),
  sent_at       timestamptz
);

-- ---------------------------------------------------------------------
-- Auditoria (LGPD: rastreabilidade de acesso/alteração de dados)
-- ---------------------------------------------------------------------
create table public.audit_log (
  id          bigserial primary key,
  table_name  text not null,
  record_id   text,
  action      text not null,
  actor_id    uuid,
  old_data    jsonb,
  new_data    jsonb,
  created_at  timestamptz not null default now()
);
create index audit_log_table_idx on public.audit_log(table_name, created_at desc);

-- >>>>> 20261110000002_functions_triggers.sql
-- =====================================================================
-- ARENA GUARACY — Funções auxiliares, regras de negócio e gatilhos
-- =====================================================================

-- Data de hoje no fuso de Brasília
create or replace function public.today_br()
returns date language sql stable as $$
  select (now() at time zone 'America/Sao_Paulo')::date
$$;

-- Idade em anos completos
create or replace function public.age_years(p_birth date, p_ref date default null)
returns int language sql immutable as $$
  select extract(year from age(coalesce(p_ref, (now() at time zone 'America/Sao_Paulo')::date), p_birth))::int
$$;

-- ---------------------------------------------------------------------
-- Funções de identidade/permissão (SECURITY DEFINER para evitar recursão
-- de RLS). Sempre usam auth.uid() — nunca dados enviados pelo cliente.
-- ---------------------------------------------------------------------
create or replace function public.current_user_role()
returns public.user_role language sql stable security definer set search_path = public as $$
  select role from public.profiles where id = auth.uid() and active
$$;

create or replace function public.is_admin()
returns boolean language sql stable security definer set search_path = public as $$
  select coalesce((select role = 'admin' from public.profiles where id = auth.uid() and active), false)
$$;

create or replace function public.my_teacher_id()
returns uuid language sql stable security definer set search_path = public as $$
  select t.id from public.teachers t
  join public.profiles p on p.id = t.profile_id
  where t.profile_id = auth.uid() and p.active and p.role = 'professor' and t.active
$$;

create or replace function public.my_guardian_id()
returns uuid language sql stable security definer set search_path = public as $$
  select g.id from public.guardians g
  join public.profiles p on p.id = g.profile_id
  where g.profile_id = auth.uid() and p.active and p.role = 'responsavel'
$$;

-- O atleta é filho/dependente do responsável logado?
create or replace function public.is_my_child(p_athlete uuid)
returns boolean language sql stable security definer set search_path = public as $$
  select exists (
    select 1 from public.athlete_guardians ag
    where ag.athlete_id = p_athlete and ag.guardian_id = public.my_guardian_id()
  )
$$;

-- A turma é do professor logado?
create or replace function public.teaches_class(p_class uuid)
returns boolean language sql stable security definer set search_path = public as $$
  select exists (
    select 1 from public.classes c
    where c.id = p_class and c.teacher_id = public.my_teacher_id()
  )
$$;

-- O atleta está (ou esteve) matriculado em alguma turma do professor logado?
create or replace function public.teaches_athlete(p_athlete uuid)
returns boolean language sql stable security definer set search_path = public as $$
  select exists (
    select 1 from public.class_enrollments e
    join public.classes c on c.id = e.class_id
    where e.athlete_id = p_athlete and e.active and c.teacher_id = public.my_teacher_id()
  )
$$;

-- Algum filho do responsável logado está na turma?
create or replace function public.child_in_class(p_class uuid)
returns boolean language sql stable security definer set search_path = public as $$
  select exists (
    select 1 from public.class_enrollments e
    join public.athlete_guardians ag on ag.athlete_id = e.athlete_id
    where e.class_id = p_class and e.active and ag.guardian_id = public.my_guardian_id()
  )
$$;

-- O responsável logado é vínculado a algum atleta da turma do professor dado?
create or replace function public.teacher_of_my_child(p_teacher uuid)
returns boolean language sql stable security definer set search_path = public as $$
  select exists (
    select 1 from public.classes c
    join public.class_enrollments e on e.class_id = c.id and e.active
    join public.athlete_guardians ag on ag.athlete_id = e.athlete_id
    where c.teacher_id = p_teacher and ag.guardian_id = public.my_guardian_id()
  )
$$;

-- O responsável dado é de algum atleta do professor logado?
create or replace function public.guardian_of_my_athlete(p_guardian uuid)
returns boolean language sql stable security definer set search_path = public as $$
  select exists (
    select 1 from public.athlete_guardians ag
    where ag.guardian_id = p_guardian and public.teaches_athlete(ag.athlete_id)
  )
$$;

-- ---------------------------------------------------------------------
-- Criação automática de perfil quando um usuário é criado no Auth.
-- O papel vem de app_metadata (só pode ser definido pelo servidor),
-- nunca de user_metadata (editável pelo próprio usuário).
-- ---------------------------------------------------------------------
create or replace function public.handle_new_user()
returns trigger language plpgsql security definer set search_path = public as $$
declare
  v_role public.user_role;
begin
  begin
    v_role := coalesce((new.raw_app_meta_data ->> 'role')::public.user_role, 'responsavel');
  exception when others then
    v_role := 'responsavel';
  end;

  insert into public.profiles (id, email, full_name, role)
  values (
    new.id,
    coalesce(new.email, ''),
    coalesce(new.raw_user_meta_data ->> 'full_name', ''),
    v_role
  )
  on conflict (id) do nothing;
  return new;
end $$;

drop trigger if exists on_auth_user_created on auth.users;
create trigger on_auth_user_created after insert on auth.users
  for each row execute function public.handle_new_user();

-- Impede que um usuário altere o próprio papel, status ou e-mail.
create or replace function public.protect_profile_columns()
returns trigger language plpgsql security definer set search_path = public as $$
begin
  -- auth.uid() nulo = operação do servidor (service_role / migrações)
  if auth.uid() is not null and not public.is_admin() then
    if new.role is distinct from old.role
       or new.active is distinct from old.active
       or new.email is distinct from old.email
       or new.id is distinct from old.id then
      raise exception 'Sem permissão para alterar papel, status ou e-mail do perfil.'
        using errcode = '42501';
    end if;
  end if;
  -- Um administrador não pode remover o próprio acesso de administrador
  if auth.uid() = old.id and old.role = 'admin'
     and (new.role <> 'admin' or not new.active) then
    raise exception 'Você não pode remover o seu próprio acesso de administrador.'
      using errcode = '42501';
  end if;
  return new;
end $$;

create trigger profiles_protect before update on public.profiles
  for each row execute function public.protect_profile_columns();

-- ---------------------------------------------------------------------
-- Conflitos de horários: mesmo professor ou mesmo local, mesmo dia,
-- horários sobrepostos, em turmas ativas.
-- ---------------------------------------------------------------------
create or replace function public.find_schedule_conflict(
  p_class uuid, p_weekday smallint, p_start time, p_end time, p_ignore_schedule uuid default null
) returns text language sql stable security definer set search_path = public as $$
  select format('Conflito com a turma "%s" (%s, %s–%s).',
           c2.name,
           case when c2.teacher_id = c1.teacher_id then 'mesmo professor' else 'mesmo local' end,
           to_char(s2.start_time, 'HH24:MI'), to_char(s2.end_time, 'HH24:MI'))
  from public.classes c1
  join public.class_schedules s2 on s2.weekday = p_weekday
       and s2.start_time < p_end and s2.end_time > p_start
       and s2.id is distinct from p_ignore_schedule
  join public.classes c2 on c2.id = s2.class_id and c2.id <> c1.id and c2.active
  where c1.id = p_class and c1.active
    and (
      (c1.teacher_id is not null and c2.teacher_id = c1.teacher_id)
      or lower(trim(c1.location)) = lower(trim(c2.location))
    )
  limit 1
$$;

create or replace function public.check_schedule_conflict()
returns trigger language plpgsql as $$
declare v_msg text;
begin
  v_msg := public.find_schedule_conflict(new.class_id, new.weekday, new.start_time, new.end_time, new.id);
  if v_msg is not null then
    raise exception '%', v_msg using errcode = '23P01';
  end if;
  -- não permitir horários sobrepostos dentro da mesma turma
  if exists (select 1 from public.class_schedules s
             where s.class_id = new.class_id and s.id <> new.id and s.weekday = new.weekday
               and s.start_time < new.end_time and s.end_time > new.start_time) then
    raise exception 'A turma já possui um horário sobreposto neste dia.' using errcode = '23P01';
  end if;
  return new;
end $$;

create trigger class_schedules_conflict before insert or update on public.class_schedules
  for each row execute function public.check_schedule_conflict();

-- Ao trocar professor/local ou reativar uma turma, revalida os horários dela
create or replace function public.check_class_conflicts()
returns trigger language plpgsql as $$
declare r record; v_msg text;
begin
  if new.active and (new.teacher_id is distinct from old.teacher_id
      or new.location is distinct from old.location or (new.active and not old.active)) then
    for r in select * from public.class_schedules where class_id = new.id loop
      v_msg := public.find_schedule_conflict(new.id, r.weekday, r.start_time, r.end_time, r.id);
      if v_msg is not null then
        raise exception '%', v_msg using errcode = '23P01';
      end if;
    end loop;
  end if;
  return new;
end $$;

create trigger classes_conflict after update on public.classes
  for each row execute function public.check_class_conflicts();

-- ---------------------------------------------------------------------
-- Limite de atletas por turma
-- ---------------------------------------------------------------------
create or replace function public.check_class_capacity()
returns trigger language plpgsql as $$
declare v_max int; v_count int;
begin
  if new.active then
    select max_athletes into v_max from public.classes where id = new.class_id for update;
    select count(*) into v_count from public.class_enrollments
      where class_id = new.class_id and active and id <> new.id;
    if v_count >= v_max then
      raise exception 'A turma atingiu o limite de % atletas.', v_max using errcode = '23514';
    end if;
  end if;
  return new;
end $$;

create trigger class_enrollments_capacity before insert or update on public.class_enrollments
  for each row execute function public.check_class_capacity();

-- ---------------------------------------------------------------------
-- Presença: atleta precisa estar matriculado na turma
-- ---------------------------------------------------------------------
create or replace function public.check_attendance()
returns trigger language plpgsql as $$
begin
  if not exists (select 1 from public.class_enrollments e
                 where e.class_id = new.class_id and e.athlete_id = new.athlete_id
                   and e.start_date <= new.session_date
                   and (e.end_date is null or e.end_date >= new.session_date)) then
    raise exception 'O atleta não estava matriculado nesta turma na data informada.' using errcode = '23514';
  end if;
  if new.session_date > public.today_br() then
    raise exception 'Não é possível registrar presença em data futura.' using errcode = '23514';
  end if;
  if new.recorded_by is null then new.recorded_by := auth.uid(); end if;
  return new;
end $$;

create trigger attendances_check before insert or update on public.attendances
  for each row execute function public.check_attendance();

-- ---------------------------------------------------------------------
-- Financeiro: status da mensalidade acompanha os pagamentos
-- ---------------------------------------------------------------------
create or replace function public.sync_invoice_status()
returns trigger language plpgsql security definer set search_path = public as $$
declare
  v_invoice uuid := coalesce(new.invoice_id, old.invoice_id);
  v_paid numeric(10,2);
  v_last timestamptz;
  v_due numeric(10,2);
begin
  select coalesce(sum(amount), 0), max(paid_at) into v_paid, v_last
    from public.payments where invoice_id = v_invoice;
  select amount - discount into v_due from public.invoices where id = v_invoice;

  update public.invoices
     set status  = case when status = 'cancelado' then status
                        when v_paid >= v_due then 'pago'::public.invoice_status
                        else 'pendente'::public.invoice_status end,
         paid_at = case when v_paid >= v_due then v_last else null end
   where id = v_invoice;
  return null;
end $$;

create trigger payments_sync after insert or update or delete on public.payments
  for each row execute function public.sync_invoice_status();

create or replace function public.check_payment()
returns trigger language plpgsql as $$
begin
  if exists (select 1 from public.invoices where id = new.invoice_id and status = 'cancelado') then
    raise exception 'Não é possível registrar pagamento em mensalidade cancelada.' using errcode = '23514';
  end if;
  if new.registered_by is null then new.registered_by := auth.uid(); end if;
  return new;
end $$;

create trigger payments_check before insert on public.payments
  for each row execute function public.check_payment();

-- Gera as mensalidades de um mês para todos os atletas ativos com plano.
-- Somente administrador. Não duplica (único por atleta + mês).
create or replace function public.generate_monthly_invoices(p_month date)
returns integer language plpgsql security definer set search_path = public as $$
declare
  v_ref date := date_trunc('month', p_month)::date;
  v_day smallint;
  v_count int;
begin
  if not public.is_admin() then
    raise exception 'Apenas administradores podem gerar mensalidades.' using errcode = '42501';
  end if;
  select invoice_due_day into v_day from public.settings;

  insert into public.invoices (athlete_id, plan_id, reference_month, amount, due_date, created_by)
  select a.id, a.plan_id, v_ref, p.monthly_price,
         make_date(extract(year from v_ref)::int, extract(month from v_ref)::int, v_day),
         auth.uid()
    from public.athletes a
    join public.plans p on p.id = a.plan_id
   where a.status = 'ativo' and a.archived_at is null
     and a.enrollment_date <= (v_ref + interval '1 month - 1 day')::date
  on conflict (athlete_id, reference_month) do nothing;

  get diagnostics v_count = row_count;
  return v_count;
end $$;

-- ---------------------------------------------------------------------
-- Responsável atualiza apenas os próprios dados de contato permitidos
-- ---------------------------------------------------------------------
create or replace function public.update_my_contact(
  p_phone text, p_phone_secondary text, p_email text, p_address text
) returns void language plpgsql security definer set search_path = public as $$
declare v_gid uuid := public.my_guardian_id();
begin
  if v_gid is null then
    raise exception 'Cadastro de responsável não vinculado a esta conta.' using errcode = '42501';
  end if;
  if p_phone is null or length(regexp_replace(p_phone, '\D', '', 'g')) < 10 then
    raise exception 'Telefone inválido.' using errcode = '22023';
  end if;
  if p_email is not null and p_email <> '' and p_email !~* '^[^@\s]+@[^@\s]+\.[^@\s]+$' then
    raise exception 'E-mail inválido.' using errcode = '22023';
  end if;
  update public.guardians
     set phone = p_phone,
         phone_secondary = nullif(p_phone_secondary, ''),
         email = nullif(p_email, ''),
         address = nullif(p_address, '')
   where id = v_gid;
end $$;

-- ---------------------------------------------------------------------
-- Auditoria
-- ---------------------------------------------------------------------
create or replace function public.audit_trigger()
returns trigger language plpgsql security definer set search_path = public as $$
begin
  insert into public.audit_log (table_name, record_id, action, actor_id, old_data, new_data)
  values (
    tg_table_name,
    coalesce((to_jsonb(new) ->> 'id'), (to_jsonb(old) ->> 'id')),
    tg_op,
    auth.uid(),
    case when tg_op in ('UPDATE', 'DELETE') then to_jsonb(old) end,
    case when tg_op in ('INSERT', 'UPDATE') then to_jsonb(new) end
  );
  return null;
end $$;

create trigger audit_profiles   after insert or update or delete on public.profiles   for each row execute function public.audit_trigger();
create trigger audit_athletes   after insert or update or delete on public.athletes   for each row execute function public.audit_trigger();
create trigger audit_guardians  after insert or update or delete on public.guardians  for each row execute function public.audit_trigger();
create trigger audit_invoices   after insert or update or delete on public.invoices   for each row execute function public.audit_trigger();
create trigger audit_payments   after insert or update or delete on public.payments   for each row execute function public.audit_trigger();
create trigger audit_plans      after insert or update or delete on public.plans      for each row execute function public.audit_trigger();

-- ---------------------------------------------------------------------
-- Visões (respeitam o RLS de quem consulta: security_invoker)
-- ---------------------------------------------------------------------
create or replace view public.v_athletes with (security_invoker = true) as
select a.*,
       public.age_years(a.birth_date) as age,
       c.name as category_name,
       p.name as plan_name,
       p.monthly_price as plan_price
  from public.athletes a
  left join public.categories c on c.id = a.category_id
  left join public.plans p on p.id = a.plan_id;

create or replace view public.v_invoices with (security_invoker = true) as
select i.*,
       a.full_name as athlete_name,
       coalesce((select sum(pm.amount) from public.payments pm where pm.invoice_id = i.id), 0)::numeric(10,2) as paid_amount,
       case
         when i.status = 'pendente' and i.due_date < public.today_br() then 'atrasado'
         else i.status::text
       end as effective_status
  from public.invoices i
  join public.athletes a on a.id = i.athlete_id;

create or replace view public.v_attendance_summary with (security_invoker = true) as
select at.athlete_id,
       at.class_id,
       count(*)                                          as total_sessions,
       count(*) filter (where at.status = 'presente')    as presences,
       count(*) filter (where at.status <> 'presente')   as absences,
       round(100.0 * count(*) filter (where at.status = 'presente') / nullif(count(*), 0), 1) as attendance_rate
  from public.attendances at
 group by at.athlete_id, at.class_id;

-- >>>>> 20261110000003_rls.sql
-- =====================================================================
-- ARENA GUARACY — Segurança em nível de linha (RLS)
-- Regra geral: nada é visível sem política explícita.
--   admin       → acesso total
--   professor   → apenas suas turmas e os atletas delas
--   responsavel → apenas seus filhos/dependentes
-- Usuários anônimos não acessam nenhuma tabela.
-- =====================================================================

-- Anônimos: sem acesso a dados (proteção de menores / LGPD)
revoke all on all tables    in schema public from anon;
revoke all on all sequences in schema public from anon;
revoke execute on all functions in schema public from anon;
alter default privileges in schema public revoke all on tables from anon;
alter default privileges in schema public revoke execute on functions from anon;

-- Habilita RLS em todas as tabelas
alter table public.settings            enable row level security;
alter table public.profiles            enable row level security;
alter table public.guardians           enable row level security;
alter table public.teachers            enable row level security;
alter table public.categories          enable row level security;
alter table public.plans               enable row level security;
alter table public.athletes            enable row level security;
alter table public.athlete_guardians   enable row level security;
alter table public.classes             enable row level security;
alter table public.class_schedules     enable row level security;
alter table public.class_enrollments   enable row level security;
alter table public.invoices            enable row level security;
alter table public.payments            enable row level security;
alter table public.attendances         enable row level security;
alter table public.athlete_notes       enable row level security;
alter table public.announcements       enable row level security;
alter table public.announcement_reads  enable row level security;
alter table public.notification_outbox enable row level security;
alter table public.audit_log           enable row level security;

-- ---------------- Configurações, categorias e planos ----------------
create policy settings_read  on public.settings   for select to authenticated using (true);
create policy settings_admin on public.settings   for update to authenticated using (public.is_admin()) with check (public.is_admin());

create policy categories_read  on public.categories for select to authenticated using (true);
create policy categories_admin on public.categories for all    to authenticated using (public.is_admin()) with check (public.is_admin());

create policy plans_read  on public.plans for select to authenticated using (true);
create policy plans_admin on public.plans for all    to authenticated using (public.is_admin()) with check (public.is_admin());

-- ---------------- Perfis ----------------
create policy profiles_self_read   on public.profiles for select to authenticated using (id = auth.uid() or public.is_admin());
create policy profiles_self_update on public.profiles for update to authenticated
  using (id = auth.uid() or public.is_admin()) with check (id = auth.uid() or public.is_admin());
create policy profiles_admin_delete on public.profiles for delete to authenticated using (public.is_admin() and id <> auth.uid());
-- inserção de perfis apenas via gatilho do Auth (service role)

-- ---------------- Responsáveis ----------------
create policy guardians_admin on public.guardians for all to authenticated
  using (public.is_admin()) with check (public.is_admin());
create policy guardians_self_read on public.guardians for select to authenticated
  using (profile_id = auth.uid());
create policy guardians_teacher_read on public.guardians for select to authenticated
  using (public.guardian_of_my_athlete(id));
-- responsável altera contato somente via função update_my_contact()

-- ---------------- Professores ----------------
create policy teachers_admin on public.teachers for all to authenticated
  using (public.is_admin()) with check (public.is_admin());
create policy teachers_self_read on public.teachers for select to authenticated
  using (profile_id = auth.uid());
create policy teachers_guardian_read on public.teachers for select to authenticated
  using (public.teacher_of_my_child(id));

-- ---------------- Atletas ----------------
create policy athletes_admin on public.athletes for all to authenticated
  using (public.is_admin()) with check (public.is_admin());
create policy athletes_teacher_read on public.athletes for select to authenticated
  using (archived_at is null and public.teaches_athlete(id));
create policy athletes_guardian_read on public.athletes for select to authenticated
  using (public.is_my_child(id));

create policy athlete_guardians_admin on public.athlete_guardians for all to authenticated
  using (public.is_admin()) with check (public.is_admin());
create policy athlete_guardians_read on public.athlete_guardians for select to authenticated
  using (guardian_id = public.my_guardian_id() or public.teaches_athlete(athlete_id));

-- ---------------- Turmas, horários e matrículas ----------------
create policy classes_admin on public.classes for all to authenticated
  using (public.is_admin()) with check (public.is_admin());
create policy classes_teacher_read on public.classes for select to authenticated
  using (teacher_id = public.my_teacher_id());
create policy classes_guardian_read on public.classes for select to authenticated
  using (public.child_in_class(id));

create policy schedules_admin on public.class_schedules for all to authenticated
  using (public.is_admin()) with check (public.is_admin());
create policy schedules_read on public.class_schedules for select to authenticated
  using (public.teaches_class(class_id) or public.child_in_class(class_id));

create policy enrollments_admin on public.class_enrollments for all to authenticated
  using (public.is_admin()) with check (public.is_admin());
create policy enrollments_teacher_read on public.class_enrollments for select to authenticated
  using (public.teaches_class(class_id));
create policy enrollments_guardian_read on public.class_enrollments for select to authenticated
  using (public.is_my_child(athlete_id));

-- ---------------- Financeiro (professores NÃO têm acesso) ----------------
create policy invoices_admin on public.invoices for all to authenticated
  using (public.is_admin()) with check (public.is_admin());
create policy invoices_guardian_read on public.invoices for select to authenticated
  using (public.is_my_child(athlete_id));

create policy payments_admin on public.payments for all to authenticated
  using (public.is_admin()) with check (public.is_admin());
create policy payments_guardian_read on public.payments for select to authenticated
  using (exists (select 1 from public.invoices i where i.id = invoice_id and public.is_my_child(i.athlete_id)));

-- ---------------- Presença ----------------
create policy attendances_admin on public.attendances for all to authenticated
  using (public.is_admin()) with check (public.is_admin());
create policy attendances_teacher_read on public.attendances for select to authenticated
  using (public.teaches_class(class_id));
create policy attendances_teacher_insert on public.attendances for insert to authenticated
  with check (public.teaches_class(class_id));
create policy attendances_teacher_update on public.attendances for update to authenticated
  using (public.teaches_class(class_id)) with check (public.teaches_class(class_id));
create policy attendances_guardian_read on public.attendances for select to authenticated
  using (public.is_my_child(athlete_id));

-- ---------------- Observações ----------------
create policy notes_admin on public.athlete_notes for all to authenticated
  using (public.is_admin()) with check (public.is_admin());
create policy notes_teacher_read on public.athlete_notes for select to authenticated
  using (public.teaches_athlete(athlete_id));
create policy notes_teacher_insert on public.athlete_notes for insert to authenticated
  with check (public.teaches_athlete(athlete_id) and author_id = auth.uid());
create policy notes_teacher_update on public.athlete_notes for update to authenticated
  using (author_id = auth.uid() and public.teaches_athlete(athlete_id))
  with check (author_id = auth.uid() and public.teaches_athlete(athlete_id));
create policy notes_teacher_delete on public.athlete_notes for delete to authenticated
  using (author_id = auth.uid());
create policy notes_guardian_read on public.athlete_notes for select to authenticated
  using (visible_to_guardian and public.is_my_child(athlete_id));

-- ---------------- Comunicados ----------------
create policy announcements_admin on public.announcements for all to authenticated
  using (public.is_admin()) with check (public.is_admin());
create policy announcements_read on public.announcements for select to authenticated
  using (
    published_at <= now() and (expires_at is null or expires_at > now()) and (
      audience = 'todos'
      or (audience = 'turma' and (public.teaches_class(class_id) or public.child_in_class(class_id)))
      or (audience = 'individual' and (public.is_my_child(athlete_id) or public.teaches_athlete(athlete_id)))
    )
  );

create policy reads_own on public.announcement_reads for all to authenticated
  using (profile_id = auth.uid()) with check (profile_id = auth.uid());
create policy reads_admin on public.announcement_reads for select to authenticated
  using (public.is_admin());

-- ---------------- Fila de notificações e auditoria (somente admin lê) ----------------
create policy outbox_admin on public.notification_outbox for all to authenticated
  using (public.is_admin()) with check (public.is_admin());
create policy audit_admin_read on public.audit_log for select to authenticated
  using (public.is_admin());
-- audit_log: sem políticas de escrita → ninguém altera pelo app

-- Funções de negócio expostas ao app
grant execute on function public.generate_monthly_invoices(date) to authenticated;
grant execute on function public.update_my_contact(text, text, text, text) to authenticated;
grant execute on function public.current_user_role() to authenticated;

-- >>>>> 20261203000004_backfill_profiles.sql
-- Cria perfis para usuários que já existiam no Auth antes da instalação do banco
insert into public.profiles (id, email, full_name, role)
select u.id, coalesce(u.email, ''), coalesce(u.raw_user_meta_data ->> 'full_name', ''), 'responsavel'
  from auth.users u
on conflict (id) do nothing;

-- >>>>> 20261216000005_replay.sql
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

-- >>>>> 20261216000006_replay_storage.sql
-- =====================================================================
-- ARENA REPLAY — armazenamento dos vídeos (Supabase Storage)
-- =====================================================================
-- replays-public  : lances públicos (link direto, sem login)
-- replays-private : lances em horário da escolinha (só usuários logados)
-- replay-sponsors : logos dos patrocinadores (público)
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types) values
  ('replays-public',  'replays-public',  true,  52428800, array['video/mp4', 'image/jpeg']),
  ('replays-private', 'replays-private', false, 52428800, array['video/mp4', 'image/jpeg']),
  ('replay-sponsors', 'replay-sponsors', true,  2097152,  array['image/png', 'image/jpeg', 'image/webp'])
on conflict (id) do nothing;

-- Envio de vídeos: apenas pela Edge Function (service_role), por URL assinada.
-- Leitura de lances privados: admin, professores e responsáveis logados.
create policy replay_private_read on storage.objects for select to authenticated
  using (bucket_id = 'replays-private' and public.current_user_role() in ('admin', 'professor', 'responsavel'));

-- Logos de patrocinadores: admin gerencia
create policy replay_sponsors_admin_write on storage.objects for all to authenticated
  using (bucket_id = 'replay-sponsors' and public.is_admin())
  with check (bucket_id = 'replay-sponsors' and public.is_admin());
