-- CareerPathMate account-owned Supabase schema.
--
-- This migration is the first half of the #64 foundation. It creates the
-- client-visible tables, the private sync tables, and the ownership keys that
-- make cross-account access impossible at the database layer.
--
-- Ownership is always (owner_id, id): Auth user IDs are stable account IDs and
-- the existing Android job/step UUIDs are preserved. A step's parent link uses
-- the composite (owner_id, job_id) foreign key, so a step cannot point at a job
-- owned by a different account.

create schema if not exists app_private;

-- Internal sync state is never exposed through PostgREST. The API only exposes
-- the public and graphql_public schemas (see supabase/config.jsonc).
revoke all on schema app_private from public;

create table public.profiles (
    user_id uuid primary key references auth.users (id) on delete cascade,
    display_name text not null default '',
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

create table public.jobs (
    owner_id uuid not null references auth.users (id) on delete cascade,
    id uuid not null,
    company_name text not null,
    contact_name text not null default '',
    description text not null default '',
    status text not null,
    location text not null,
    revision bigint not null default 1,
    deleted boolean not null default false,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    deleted_at timestamptz,
    primary key (owner_id, id),
    constraint jobs_revision_positive check (revision > 0),
    constraint jobs_status_valid check (status in ('OnGoing', 'Old', 'Yes', 'No')),
    constraint jobs_location_valid check (location in ('OnSite', 'Remote', 'Hybrid')),
    constraint jobs_deletion_consistent check (deleted = (deleted_at is not null))
);

create table public.steps (
    owner_id uuid not null references auth.users (id) on delete cascade,
    id uuid not null,
    job_id uuid not null,
    name text not null,
    status text not null,
    location text not null,
    -- Room's old converter wrote a local wall-clock timestamp with a literal
    -- "Z". The cloud model stores only the calendar day, never a time or zone.
    step_date date not null,
    revision bigint not null default 1,
    deleted boolean not null default false,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    deleted_at timestamptz,
    primary key (owner_id, id),
    -- Composite parent key: a step and its job must have the same owner.
    constraint steps_job_owner_fk foreign key (owner_id, job_id)
        references public.jobs (owner_id, id) on delete cascade,
    constraint steps_revision_positive check (revision > 0),
    constraint steps_status_valid check (status in ('Done', 'Current', 'Future')),
    constraint steps_location_valid check (location in ('OnSite', 'Remote')),
    constraint steps_deletion_consistent check (deleted = (deleted_at is not null))
);

create index jobs_owner_active_idx
    on public.jobs (owner_id, updated_at desc)
    where not deleted;
create index steps_owner_job_idx on public.steps (owner_id, job_id);
create index steps_owner_active_idx
    on public.steps (owner_id, updated_at desc)
    where not deleted;

-- Per-account sync state. The row lock taken by the mutation functions makes
-- change-cursor allocation serial per account, so sequence order matches commit
-- visibility. Clients never read this table directly; pull_changes() is the
-- only read path.
create table app_private.account_sync_state (
    owner_id uuid primary key references auth.users (id) on delete cascade,
    next_change_seq bigint not null default 1,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    constraint account_sync_state_seq_positive check (next_change_seq > 0)
);

-- Ordered change feed used to resume a device from a cursor. It contains
-- identifiers and revisions only; job/step content is read from the live rows.
create table app_private.sync_changes (
    owner_id uuid not null references auth.users (id) on delete cascade,
    seq bigint not null,
    entity_type text not null,
    record_id uuid not null,
    revision bigint not null,
    deleted boolean not null,
    changed_at timestamptz not null default now(),
    primary key (owner_id, seq),
    constraint sync_changes_entity_valid check (entity_type in ('job', 'step')),
    constraint sync_changes_seq_positive check (seq > 0),
    constraint sync_changes_revision_positive check (revision > 0)
);

create index sync_changes_record_idx
    on app_private.sync_changes (owner_id, entity_type, record_id);

-- Deletion markers retain only the identifier and last revision. They stop a
-- long-offline device (or a stale retry) from resurrecting a deleted record.
create table app_private.deletion_markers (
    owner_id uuid not null references auth.users (id) on delete cascade,
    entity_type text not null,
    record_id uuid not null,
    revision bigint not null,
    deleted_at timestamptz not null default now(),
    primary key (owner_id, entity_type, record_id),
    constraint deletion_markers_entity_valid check (entity_type in ('job', 'step')),
    constraint deletion_markers_revision_positive check (revision > 0)
);

-- Replay protection. A mutation ID is scoped to the owning account and stores
-- the exact result returned the first time, so a lost response can be retried
-- without applying the write again.
create table app_private.processed_mutations (
    owner_id uuid not null references auth.users (id) on delete cascade,
    mutation_id uuid not null,
    operation text not null,
    entity_type text not null,
    record_id uuid not null,
    revision bigint not null,
    result jsonb not null,
    processed_at timestamptz not null default now(),
    primary key (owner_id, mutation_id),
    constraint processed_mutations_entity_valid check (entity_type in ('job', 'step')),
    constraint processed_mutations_revision_positive check (revision > 0)
);

alter table app_private.account_sync_state enable row level security;
alter table app_private.sync_changes enable row level security;
alter table app_private.deletion_markers enable row level security;
alter table app_private.processed_mutations enable row level security;

-- No client role receives privileges on the private schema. These revokes are
-- repeated here because hosted projects may have default grants from postgres.
revoke all on all tables in schema app_private from anon, authenticated;
revoke all on all sequences in schema app_private from anon, authenticated;

create or replace function app_private.touch_updated_at()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
    new.updated_at = now();
    return new;
end;
$$;

create trigger profiles_touch_updated_at
    before update on public.profiles
    for each row execute function app_private.touch_updated_at();

create trigger jobs_touch_updated_at
    before update on public.jobs
    for each row execute function app_private.touch_updated_at();

create trigger steps_touch_updated_at
    before update on public.steps
    for each row execute function app_private.touch_updated_at();

-- Create the profile row as soon as Supabase Auth creates the user. Display
-- names are optional; clients may edit their own profile later.
create or replace function app_private.handle_new_user()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    insert into public.profiles (user_id, display_name)
    values (new.id, left(coalesce(new.raw_user_meta_data ->> 'display_name', ''), 200))
    on conflict (user_id) do nothing;
    return new;
end;
$$;

drop trigger if exists on_auth_user_created on auth.users;
create trigger on_auth_user_created
    after insert on auth.users
    for each row execute function app_private.handle_new_user();

comment on table public.profiles is
    'One private profile per Auth account. No public profile browsing.';
comment on table public.jobs is
    'Account-owned job records. revision and deleted are server-managed; clients write through mutation RPCs only.';
comment on table public.steps is
    'Account-owned job steps. Parent ownership is enforced by the composite (owner_id, job_id) foreign key.';
comment on column public.steps.step_date is
    'Calendar day only. Legacy Room timestamps contain a literal Z and must be imported by date part, not UTC conversion.';
comment on table app_private.sync_changes is
    'Private per-account change cursor feed. Never grant this to anon or authenticated.';
comment on table app_private.deletion_markers is
    'Private deletion tombstones containing identifiers and revisions only.';
comment on table app_private.processed_mutations is
    'Private idempotency ledger keyed by account and client mutation ID.';
