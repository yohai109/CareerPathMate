-- Account closure and permanent deletion (#70).
--
-- An account can be marked "closing" before any destructive work starts. From that
-- point every tracker mutation, sync pull and direct profile write is rejected for
-- already-issued sessions until the trusted deletion function removes the Auth
-- identity. The trusted edge function in supabase/functions/delete-account owns the
-- service-role credential; no client role may call the service_* functions below.

create table app_private.account_deletion_state (
    owner_id uuid primary key references auth.users (id) on delete cascade,
    request_id uuid not null,
    status text not null default 'closing',
    requested_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    constraint account_deletion_state_status_valid
        check (status in ('closing', 'purging'))
);

-- The receipt deliberately has no foreign key to auth.users. It must survive the
-- Auth identity deletion so a lost response can be retried with the same
-- client-generated request id. It stores no user content, tokens or sync data.
create table app_private.account_deletion_requests (
    request_id uuid primary key,
    owner_id uuid not null,
    status text not null,
    last_error_code text,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    constraint account_deletion_requests_status_valid
        check (status in ('closing', 'purging', 'completed', 'failed'))
);

create index account_deletion_requests_owner_idx
    on app_private.account_deletion_requests (owner_id);

alter table app_private.account_deletion_state enable row level security;
alter table app_private.account_deletion_requests enable row level security;

revoke all on app_private.account_deletion_state from anon, authenticated;
revoke all on app_private.account_deletion_requests from anon, authenticated;

-- The trusted edge function calls public service_* RPCs with the service role.
grant usage on schema public to service_role;

comment on table app_private.account_deletion_state is
    'Blocks client writes and sync while a trusted account deletion is in progress.';
comment on table app_private.account_deletion_requests is
    'Idempotent deletion receipts retained after the Auth identity is removed. No user content.';

-- Reject direct writes while a deletion is closing. Jobs/steps normally write
-- through RPCs (which call require_uid below), but profiles are directly writable,
-- so a trigger closes that path too. The trigger is deliberately not fired by
-- DELETE: the trusted purge removes rows after they have been protected.
create or replace function app_private.reject_closing_account_writes()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_owner uuid;
begin
    if tg_table_name = 'profiles' then
        v_owner := new.user_id;
    else
        v_owner := new.owner_id;
    end if;

    if exists (
        select 1
          from app_private.account_deletion_state
         where owner_id = v_owner
           and status in ('closing', 'purging')
    ) then
        raise exception 'account_closing' using errcode = '55000';
    end if;

    return new;
end;
$$;

drop trigger if exists profiles_block_closing_writes on public.profiles;
create trigger profiles_block_closing_writes
    before insert or update on public.profiles
    for each row execute function app_private.reject_closing_account_writes();

drop trigger if exists jobs_block_closing_writes on public.jobs;
create trigger jobs_block_closing_writes
    before insert or update on public.jobs
    for each row execute function app_private.reject_closing_account_writes();

drop trigger if exists steps_block_closing_writes on public.steps;
create trigger steps_block_closing_writes
    before insert or update on public.steps
    for each row execute function app_private.reject_closing_account_writes();

-- Replace the original helper so every existing mutation RPC and pull_changes
-- inherits the closing check. Rejecting a missing auth.users row also makes an
-- already-issued JWT useless after the Auth identity has been deleted.
create or replace function app_private.require_uid()
returns uuid
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_uid uuid := auth.uid();
begin
    if v_uid is null then
        raise exception 'not_authenticated' using errcode = '28000';
    end if;

    if not exists (select 1 from auth.users where id = v_uid) then
        raise exception 'not_authenticated' using errcode = '28000';
    end if;

    if exists (
        select 1
          from app_private.account_deletion_state
         where owner_id = v_uid
           and status in ('closing', 'purging')
    ) then
        raise exception 'account_closing' using errcode = '55000';
    end if;

    return v_uid;
end;
$$;

revoke all on function app_private.require_uid() from public;
revoke all on function app_private.require_uid() from anon, authenticated;

-- ---------------------------------------------------------------------------
-- Trusted service-role functions
-- ---------------------------------------------------------------------------

-- Called by the trusted edge function after it verifies the caller's JWT and
-- recent authentication. It marks the account closing before any destructive
-- step, so old sessions are blocked even if the function later fails.
create or replace function public.service_begin_account_deletion(
    p_request_id uuid,
    p_owner_id uuid
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_existing app_private.account_deletion_requests%rowtype;
    v_request_exists boolean := false;
    v_status text := 'closing';
begin
    if p_request_id is null or p_owner_id is null then
        raise exception 'invalid_deletion_request';
    end if;

    select * into v_existing
      from app_private.account_deletion_requests
     where request_id = p_request_id;
    v_request_exists := found;

    if v_request_exists then
        if v_existing.owner_id <> p_owner_id then
            raise exception 'deletion_request_owner_mismatch';
        end if;
        if v_existing.status = 'completed' then
            return jsonb_build_object(
                'request_id', p_request_id,
                'status', 'completed',
                'replayed', true
            );
        end if;
    end if;

    if not exists (select 1 from auth.users where id = p_owner_id) then
        -- The Auth identity is already gone. A matching receipt proves the trusted
        -- path already started this deletion, so closing the receipt is a safe
        -- terminal retry (for example after a response was lost).
        if v_request_exists then
            update app_private.account_deletion_requests
               set status = 'completed',
                   last_error_code = null,
                   updated_at = now()
             where request_id = p_request_id;
            return jsonb_build_object(
                'request_id', p_request_id,
                'status', 'completed',
                'replayed', true
            );
        end if;
        raise exception 'account_not_found';
    end if;

    insert into app_private.account_deletion_requests (
        request_id, owner_id, status, last_error_code, created_at, updated_at
    )
    values (p_request_id, p_owner_id, 'closing', null, now(), now())
    on conflict (request_id) do update
        set status = case
                when account_deletion_requests.status = 'completed' then 'completed'
                else 'closing'
            end,
            last_error_code = case
                when account_deletion_requests.status = 'completed' then null
                else null
            end,
            updated_at = now();

    insert into app_private.account_deletion_state (
        owner_id, request_id, status, requested_at, updated_at
    )
    values (p_owner_id, p_request_id, 'closing', now(), now())
    on conflict (owner_id) do update
        set request_id = excluded.request_id,
            status = 'closing',
            updated_at = now();

    return jsonb_build_object(
        'request_id', p_request_id,
        'status', v_status,
        'replayed', false
    );
end;
$$;

-- Delete every account-owned row. The per-account state row is kept until the
-- Auth identity is removed (its FK cascades) so old sessions stay blocked during
-- retries. Repeating this function is safe.
create or replace function public.service_purge_account_data(p_owner_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_steps integer := 0;
    v_jobs integer := 0;
    v_profiles integer := 0;
begin
    if p_owner_id is null then
        raise exception 'invalid_owner';
    end if;

    if not exists (
        select 1
          from app_private.account_deletion_state
         where owner_id = p_owner_id
    ) then
        raise exception 'deletion_not_started';
    end if;

    update app_private.account_deletion_state
       set status = 'purging',
           updated_at = now()
     where owner_id = p_owner_id;

    update app_private.account_deletion_requests
       set status = 'purging',
           updated_at = now()
     where owner_id = p_owner_id
       and status in ('closing', 'failed');

    delete from public.steps where owner_id = p_owner_id;
    get diagnostics v_steps = row_count;

    delete from public.jobs where owner_id = p_owner_id;
    get diagnostics v_jobs = row_count;

    delete from public.profiles where user_id = p_owner_id;
    get diagnostics v_profiles = row_count;

    delete from app_private.sync_changes where owner_id = p_owner_id;
    delete from app_private.deletion_markers where owner_id = p_owner_id;
    delete from app_private.processed_mutations where owner_id = p_owner_id;
    delete from app_private.account_sync_state where owner_id = p_owner_id;

    return jsonb_build_object(
        'deleted_steps', v_steps,
        'deleted_jobs', v_jobs,
        'deleted_profiles', v_profiles
    );
end;
$$;

-- Record the terminal result. A completed receipt is retained after Auth deletion
-- so a retry with the same request id is answered without touching user data.
create or replace function public.service_finish_account_deletion(
    p_request_id uuid,
    p_owner_id uuid,
    p_error_code text default null
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_status text;
begin
    if p_request_id is null or p_owner_id is null then
        raise exception 'invalid_deletion_request';
    end if;

    select status into v_status
      from app_private.account_deletion_requests
     where request_id = p_request_id
       and owner_id = p_owner_id;

    if not found then
        raise exception 'deletion_request_not_found';
    end if;

    if v_status = 'completed' then
        return jsonb_build_object(
            'request_id', p_request_id,
            'status', 'completed'
        );
    end if;

    if p_error_code is null then
        update app_private.account_deletion_requests
           set status = 'completed',
               last_error_code = null,
               updated_at = now()
         where request_id = p_request_id
           and owner_id = p_owner_id;
        return jsonb_build_object(
            'request_id', p_request_id,
            'status', 'completed'
        );
    end if;

    update app_private.account_deletion_requests
       set status = 'failed',
           last_error_code = left(p_error_code, 80),
           updated_at = now()
     where request_id = p_request_id
       and owner_id = p_owner_id;

    return jsonb_build_object(
        'request_id', p_request_id,
        'status', 'failed'
    );
end;
$$;

-- Capability-style status read for a retry after a lost response. The random
-- request id is generated by the client; no account content is returned.
create or replace function public.service_get_account_deletion_status(p_request_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_status text;
    v_owner uuid;
begin
    if p_request_id is null then
        raise exception 'invalid_deletion_request';
    end if;

    select status, owner_id into v_status, v_owner
      from app_private.account_deletion_requests
     where request_id = p_request_id;

    if not found then
        return jsonb_build_object('status', 'not_found', 'auth_deleted', false);
    end if;

    return jsonb_build_object(
        'status', v_status,
        'auth_deleted', not exists (select 1 from auth.users where id = v_owner)
    );
end;
$$;

revoke all on function public.service_begin_account_deletion(uuid, uuid)
    from public, anon, authenticated;
revoke all on function public.service_purge_account_data(uuid)
    from public, anon, authenticated;
revoke all on function public.service_finish_account_deletion(uuid, uuid, text)
    from public, anon, authenticated;
revoke all on function public.service_get_account_deletion_status(uuid)
    from public, anon, authenticated;

grant execute on function public.service_begin_account_deletion(uuid, uuid)
    to service_role;
grant execute on function public.service_purge_account_data(uuid)
    to service_role;
grant execute on function public.service_finish_account_deletion(uuid, uuid, text)
    to service_role;
grant execute on function public.service_get_account_deletion_status(uuid)
    to service_role;

comment on function public.service_begin_account_deletion(uuid, uuid) is
    'Trusted service-role only: mark an account closing before deletion work starts.';
comment on function public.service_purge_account_data(uuid) is
    'Trusted service-role only: delete all account-owned rows and sync state idempotently.';
comment on function public.service_finish_account_deletion(uuid, uuid, text) is
    'Trusted service-role only: persist the terminal deletion receipt.';
comment on function public.service_get_account_deletion_status(uuid) is
    'Trusted service-role only: capability-style receipt lookup for safe retries.';
