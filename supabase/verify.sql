-- Read-only deployment verification for a Supabase project that has had all
-- committed migrations applied. Run with psql as a database owner or a role
-- that can read pg_catalog:
--
--   psql "$SUPABASE_DB_URL" -f supabase/verify.sql
--
-- This file creates only a session-local temporary table.

\set ON_ERROR_STOP on
\pset pager off

drop table if exists pg_temp.verify_results;
create temp table pg_temp.verify_results (
    id serial primary key,
    check_name text not null,
    passed boolean not null,
    detail text
);

insert into pg_temp.verify_results (check_name, passed, detail)
values
    (
        'client tables exist',
        to_regclass('public.profiles') is not null
        and to_regclass('public.jobs') is not null
        and to_regclass('public.steps') is not null,
        'profiles, jobs, steps'
    ),
    (
        'private sync tables exist',
        to_regclass('app_private.account_sync_state') is not null
        and to_regclass('app_private.sync_changes') is not null
        and to_regclass('app_private.deletion_markers') is not null
        and to_regclass('app_private.processed_mutations') is not null
        and to_regclass('app_private.account_deletion_state') is not null
        and to_regclass('app_private.account_deletion_requests') is not null,
        'account_sync_state, sync_changes, deletion_markers, processed_mutations, deletion state/requests'
    ),
    (
        'RLS enabled on client tables',
        (
            select count(*) = 3
              from pg_class c
              join pg_namespace n on n.oid = c.relnamespace
             where n.nspname = 'public'
               and c.relname in ('profiles', 'jobs', 'steps')
               and c.relrowsecurity
        ),
        'profiles, jobs, steps'
    ),
    (
        'RLS enabled on private tables',
        (
            select count(*) = 6
              from pg_class c
              join pg_namespace n on n.oid = c.relnamespace
             where n.nspname = 'app_private'
               and c.relname in (
                   'account_sync_state', 'sync_changes',
                   'deletion_markers', 'processed_mutations',
                   'account_deletion_state', 'account_deletion_requests'
               )
               and c.relrowsecurity
        ),
        'all private sync and deletion tables'
    ),
    (
        'own-row select policies exist',
        (
            select count(*) = 3
              from pg_policies
             where schemaname = 'public'
               and tablename in ('profiles', 'jobs', 'steps')
               and cmd = 'SELECT'
        ),
        'profiles, jobs, steps'
    ),
    (
        'no client write policies on jobs/steps',
        not exists (
            select 1
              from pg_policies
             where schemaname = 'public'
               and tablename in ('jobs', 'steps')
               and cmd in ('INSERT', 'UPDATE', 'DELETE')
        ),
        'writes must go through mutation RPCs'
    ),
    (
        'authenticated can select jobs/steps',
        has_table_privilege('authenticated', 'public.jobs', 'SELECT')
        and has_table_privilege('authenticated', 'public.steps', 'SELECT'),
        'SELECT only'
    ),
    (
        'authenticated cannot write jobs/steps directly',
        not has_table_privilege('authenticated', 'public.jobs', 'INSERT')
        and not has_table_privilege('authenticated', 'public.jobs', 'UPDATE')
        and not has_table_privilege('authenticated', 'public.jobs', 'DELETE')
        and not has_table_privilege('authenticated', 'public.steps', 'INSERT')
        and not has_table_privilege('authenticated', 'public.steps', 'UPDATE')
        and not has_table_privilege('authenticated', 'public.steps', 'DELETE'),
        'no INSERT/UPDATE/DELETE grant'
    ),
    (
        'anonymous has no client-table access',
        not has_table_privilege('anon', 'public.profiles', 'SELECT')
        and not has_table_privilege('anon', 'public.jobs', 'SELECT')
        and not has_table_privilege('anon', 'public.steps', 'SELECT'),
        'anon role'
    ),
    (
        'private schema hidden from clients',
        not has_schema_privilege('anon', 'app_private', 'USAGE')
        and not has_schema_privilege('authenticated', 'app_private', 'USAGE')
        and not has_table_privilege('authenticated', 'app_private.sync_changes', 'SELECT')
        and not has_table_privilege('authenticated', 'app_private.deletion_markers', 'SELECT')
        and not has_table_privilege('authenticated', 'app_private.processed_mutations', 'SELECT'),
        'no anon/authenticated grants'
    ),
    (
        'mutation RPCs exist and are security definer',
        (
            select count(*) = 7
              from pg_proc p
              join pg_namespace n on n.oid = p.pronamespace
             where n.nspname = 'public'
               and p.proname in (
                   'create_job', 'update_job', 'delete_job',
                   'create_step', 'update_step', 'delete_step', 'pull_changes'
               )
               and p.prosecdef
        ),
        'create/update/delete job, create/update/delete step, pull_changes'
    ),
    (
        'step dates are calendar dates',
        (
            select data_type = 'date'
              from information_schema.columns
             where table_schema = 'public'
               and table_name = 'steps'
               and column_name = 'step_date'
        ),
        'public.steps.step_date'
    ),
    (
        'trusted deletion RPCs are service-role only',
        (
            select count(*) = 4
              from pg_proc p
              join pg_namespace n on n.oid = p.pronamespace
             where n.nspname = 'public'
               and p.proname in (
                   'service_begin_account_deletion',
                   'service_purge_account_data',
                   'service_finish_account_deletion',
                   'service_get_account_deletion_status'
               )
               and p.prosecdef
        )
        and not has_function_privilege(
            'authenticated',
            'public.service_begin_account_deletion(uuid, uuid)',
            'EXECUTE'
        )
        and has_function_privilege(
            'service_role',
            'public.service_begin_account_deletion(uuid, uuid)',
            'EXECUTE'
        ),
        'service_begin/purge/finish/status'
    ),
    (
        'step parent ownership is composite',
        exists (
            select 1
              from pg_constraint
             where conrelid = 'public.steps'::regclass
               and contype = 'f'
               and pg_get_constraintdef(oid) like '%(owner_id, job_id)%'
        ),
        '(owner_id, job_id) references jobs(owner_id, id)'
    ),
    (
        'new Auth users get a profile',
        exists (
            select 1
              from pg_trigger
             where tgname = 'on_auth_user_created'
               and tgrelid = 'auth.users'::regclass
               and not tgisinternal
        ),
        'auth.users insert trigger'
    );

select
    case when passed then 'PASS' else 'FAIL' end as status,
    check_name,
    detail
  from pg_temp.verify_results
 order by id;

do $$
declare
    v_failed integer;
begin
    select count(*)
      into v_failed
      from pg_temp.verify_results
     where not passed;

    if v_failed > 0 then
        raise exception '% deployment verification check(s) failed', v_failed;
    end if;
end;
$$;

\echo 'All committed Supabase foundation checks passed.'
