-- #64 acceptance checks: ownership, RLS, revision/idempotency invariants and
-- private sync metadata.
--
-- Run with scripts/test-supabase-sql.sh against an empty database. The runner
-- applies supabase/tests/bootstrap.sql and every migration first.
--
-- Fixtures
--   account A: aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa
--   account B: bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb

-- ---------------------------------------------------------------------------
-- Schema, privileges and trigger checks (as the database owner)
-- ---------------------------------------------------------------------------

insert into auth.users (id, aud, role, email, email_confirmed_at, raw_app_meta_data, raw_user_meta_data)
values
    ('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa', 'authenticated', 'authenticated',
     'account-a@example.test', now(), '{}'::jsonb,
     '{"display_name":"Account A"}'::jsonb),
    ('bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb', 'authenticated', 'authenticated',
     'account-b@example.test', now(), '{}'::jsonb, '{}'::jsonb)
on conflict (id) do nothing;

select app_test.ok(
    (select display_name from public.profiles
      where user_id = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa') = 'Account A',
    'new Auth user gets an owned profile through the auth trigger'
);

select app_test.ok(
    (select count(*)
       from pg_class c
       join pg_namespace n on n.oid = c.relnamespace
      where n.nspname = 'public'
        and c.relname in ('profiles', 'jobs', 'steps')
        and c.relrowsecurity) = 3,
    'RLS is enabled on every client-exposed table'
);

select app_test.ok(
    (select count(*)
       from pg_class c
       join pg_namespace n on n.oid = c.relnamespace
      where n.nspname = 'app_private'
        and c.relname in (
            'account_sync_state', 'sync_changes',
            'deletion_markers', 'processed_mutations'
        )
        and c.relrowsecurity) = 4,
    'RLS is enabled on every private sync table'
);

select app_test.ok(
    not exists (
        select 1
          from pg_policies
         where schemaname = 'public'
           and tablename in ('jobs', 'steps')
           and cmd in ('INSERT', 'UPDATE', 'DELETE')
    ),
    'jobs and steps have no client write policies'
);

select app_test.ok(
    has_table_privilege('authenticated', 'public.jobs', 'SELECT')
    and has_table_privilege('authenticated', 'public.steps', 'SELECT'),
    'authenticated can select jobs and steps'
);

select app_test.ok(
    not has_table_privilege('authenticated', 'public.jobs', 'INSERT')
    and not has_table_privilege('authenticated', 'public.jobs', 'UPDATE')
    and not has_table_privilege('authenticated', 'public.jobs', 'DELETE'),
    'authenticated has no direct DML privilege on jobs'
);

select app_test.ok(
    not has_table_privilege('authenticated', 'public.steps', 'INSERT')
    and not has_table_privilege('authenticated', 'public.steps', 'UPDATE')
    and not has_table_privilege('authenticated', 'public.steps', 'DELETE'),
    'authenticated has no direct DML privilege on steps'
);

select app_test.ok(
    not has_table_privilege('authenticated', 'public.profiles', 'INSERT')
    and not has_table_privilege('authenticated', 'public.profiles', 'DELETE')
    and has_column_privilege('authenticated', 'public.profiles', 'display_name', 'UPDATE')
    and not has_column_privilege('authenticated', 'public.profiles', 'user_id', 'UPDATE'),
    'profile access is limited to editing the own display name'
);

select app_test.ok(
    not has_schema_privilege('authenticated', 'app_private', 'USAGE')
    and not has_schema_privilege('anon', 'app_private', 'USAGE'),
    'client roles cannot use the private sync schema'
);

select app_test.ok(
    not has_table_privilege('authenticated', 'app_private.sync_changes', 'SELECT')
    and not has_table_privilege('authenticated', 'app_private.deletion_markers', 'SELECT')
    and not has_table_privilege('authenticated', 'app_private.processed_mutations', 'SELECT'),
    'client roles cannot read private sync internals'
);

select app_test.ok(
    (select data_type
       from information_schema.columns
      where table_schema = 'public'
        and table_name = 'steps'
        and column_name = 'step_date') = 'date',
    'step dates are stored as calendar dates'
);

select app_test.ok(
    exists (
        select 1
          from pg_constraint
         where conrelid = 'public.steps'::regclass
           and contype = 'f'
           and pg_get_constraintdef(oid) like '%(owner_id, job_id)%'
    ),
    'step parent link is a composite owner/job foreign key'
);

-- ---------------------------------------------------------------------------
-- Account A: normal writes, replay, revisions and calendar-date steps
-- ---------------------------------------------------------------------------

select set_config(
    'request.jwt.claims',
    '{"sub":"aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa","role":"authenticated"}',
    false
);
set role authenticated;

select app_test.ok(
    app_test.affected_rows($sql$update public.profiles
        set display_name = 'Account A Renamed'
      where user_id = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa'$sql$) = 1,
    'account A can edit its own display name'
);

select app_test.ok(
    app_test.affected_rows($sql$update public.profiles
        set display_name = 'Cross Account Profile Edit'
      where user_id = 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb'$sql$) = 0,
    'account A cannot edit account B profile'
);

select app_test.ok(
    (select display_name from public.profiles
      where user_id = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa') = 'Account A Renamed',
    'own profile edit persists'
);

select app_test.ok(
    public.create_job(
        'a0000000-0000-4000-8000-000000000001',
        '11111111-1111-4111-8111-111111111111',
        'Acme', 'Pat', 'First job', 'OnGoing', 'Hybrid'
    ) ->> 'revision' = '1',
    'account A creates its own job through the RPC'
);

select app_test.ok(
    (select count(*) from public.jobs
      where owner_id = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa'
        and id = '11111111-1111-4111-8111-111111111111') = 1,
    'account A can read the job it created'
);

select app_test.ok(
    public.create_job(
        'a0000000-0000-4000-8000-000000000001',
        '11111111-1111-4111-8111-111111111111',
        'Acme', 'Pat', 'First job', 'OnGoing', 'Hybrid'
    ) ->> 'replayed' = 'true',
    'retrying the same mutation ID reports a replay'
);

select app_test.ok(
    (select count(*) from public.jobs) = 1
    and (select revision from public.jobs
          where id = '11111111-1111-4111-8111-111111111111') = 1,
    'replay does not duplicate the job or advance its revision'
);

select app_test.ok(
    public.update_job(
        'a0000000-0000-4000-8000-000000000002',
        '11111111-1111-4111-8111-111111111111',
        1, 'Acme Updated', null, null, 'Yes', null
    ) ->> 'revision' = '2',
    'account A updates its own job against the current revision'
);

select app_test.ok(
    (select company_name from public.jobs
      where id = '11111111-1111-4111-8111-111111111111') = 'Acme Updated'
    and (select revision from public.jobs
          where id = '11111111-1111-4111-8111-111111111111') = 2,
    'job update changes the field and advances revision'
);

select app_test.expect_error(
    $sql$select public.update_job(
        'a0000000-0000-4000-8000-000000000003',
        '11111111-1111-4111-8111-111111111111',
        1, 'Stale Write', null, null, null, null
    )$sql$,
    'revision_conflict',
    'a stale base revision is rejected'
);

select app_test.ok(
    (select company_name from public.jobs
      where id = '11111111-1111-4111-8111-111111111111') = 'Acme Updated'
    and (select revision from public.jobs
          where id = '11111111-1111-4111-8111-111111111111') = 2,
    'a rejected stale update leaves the row and revision unchanged'
);

select app_test.ok(
    public.create_step(
        'a0000000-0000-4000-8000-000000000004',
        '22222222-2222-4222-8222-222222222222',
        '11111111-1111-4111-8111-111111111111',
        'Apply', date '2026-02-28', 'Done', 'Remote'
    ) ->> 'revision' = '1',
    'account A creates a step under its own job'
);

select app_test.ok(
    (select step_date from public.steps
      where id = '22222222-2222-4222-8222-222222222222') = date '2026-02-28',
    'step date keeps the selected calendar day'
);

select app_test.expect_error(
    $sql$insert into public.jobs (owner_id, id, company_name, status, location)
        values (auth.uid(), '33333333-3333-4333-8333-333333333333',
                'Direct Write', 'OnGoing', 'Hybrid')$sql$,
    'permission denied',
    'client role cannot insert a job directly'
);

select app_test.expect_error(
    $sql$update public.jobs set company_name = 'Direct Update'$sql$,
    'permission denied',
    'client role cannot update a job directly'
);

select app_test.expect_error(
    $sql$delete from public.jobs$sql$,
    'permission denied',
    'client role cannot delete a job directly'
);

select app_test.ok(
    public.create_job(
        'a0000000-0000-4000-8000-000000000005',
        '44444444-4444-4444-8444-444444444444',
        'Second', '', '', 'Old', 'Remote'
    ) ->> 'revision' = '1',
    'account A creates a second job used for deletion-marker checks'
);

-- ---------------------------------------------------------------------------
-- Account B: cannot read or mutate account A's data
-- ---------------------------------------------------------------------------

select set_config(
    'request.jwt.claims',
    '{"sub":"bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb","role":"authenticated"}',
    false
);

select app_test.ok(
    (select count(*) from public.profiles) = 1
    and (select user_id from public.profiles) = 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb'::uuid,
    'account B sees only its own profile'
);

select app_test.ok(
    (select count(*) from public.profiles
      where user_id = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa') = 0,
    'account B cannot read account A profile'
);

select app_test.ok(
    public.create_job(
        'b0000000-0000-4000-8000-000000000001',
        '55555555-5555-4555-8555-555555555555',
        'Beta', '', '', 'OnGoing', 'OnSite'
    ) ->> 'revision' = '1',
    'account B creates its own job'
);

select app_test.ok(
    (select count(*) from public.jobs) = 1
    and (select id from public.jobs) = '55555555-5555-4555-8555-555555555555'::uuid,
    'account B sees only its own job'
);

select app_test.ok(
    (select count(*) from public.jobs
      where id = '11111111-1111-4111-8111-111111111111') = 0,
    'account B cannot read account A job rows'
);

select app_test.ok(
    (select count(*) from public.steps) = 0,
    'account B cannot read account A step rows'
);

select app_test.expect_error(
    $sql$select public.update_job(
        'b0000000-0000-4000-8000-000000000002',
        '11111111-1111-4111-8111-111111111111',
        2, 'Cross Account', null, null, null, null
    )$sql$,
    'record_not_found',
    'account B cannot update account A job through the RPC'
);

select app_test.expect_error(
    $sql$select public.delete_job(
        'b0000000-0000-4000-8000-000000000003',
        '11111111-1111-4111-8111-111111111111',
        2
    )$sql$,
    'record_not_found',
    'account B cannot delete account A job through the RPC'
);

select app_test.expect_error(
    $sql$select public.create_step(
        'b0000000-0000-4000-8000-000000000004',
        '66666666-6666-4666-8666-666666666666',
        '11111111-1111-4111-8111-111111111111',
        'Attach Cross Account', date '2026-03-01', 'Current', 'Remote'
    )$sql$,
    'parent_not_found',
    'account B cannot attach a step to account A job'
);

select app_test.ok(
    not exists (
        select 1
          from public.pull_changes(0, 100) c
         where c.record_id = '11111111-1111-4111-8111-111111111111'
    ),
    'account B pull excludes account A changes'
);

-- ---------------------------------------------------------------------------
-- Account A: cross-account parent, deletion, resurrection and replay
-- ---------------------------------------------------------------------------

select set_config(
    'request.jwt.claims',
    '{"sub":"aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa","role":"authenticated"}',
    false
);

select app_test.expect_error(
    $sql$select public.create_step(
        'a0000000-0000-4000-8000-000000000006',
        '77777777-7777-4777-8777-777777777777',
        '55555555-5555-4555-8555-555555555555',
        'Attach To Other Account', date '2026-03-01', 'Current', 'Remote'
    )$sql$,
    'parent_not_found',
    'account A cannot attach a step to account B job'
);

select app_test.ok(
    public.delete_job(
        'a0000000-0000-4000-8000-000000000007',
        '11111111-1111-4111-8111-111111111111',
        2
    ) ->> 'deleted_steps' is not null,
    'deleting a job returns the soft-deleted step list'
);

select app_test.ok(
    (select deleted and revision = 3
       from public.jobs
      where id = '11111111-1111-4111-8111-111111111111'),
    'deleted job is marked and its revision advances'
);

select app_test.ok(
    (select deleted and revision = 2
       from public.steps
      where id = '22222222-2222-4222-8222-222222222222'),
    'deleting a job marks its steps deleted in the same transaction'
);

select app_test.ok(
    public.delete_job(
        'a0000000-0000-4000-8000-000000000007',
        '11111111-1111-4111-8111-111111111111',
        2
    ) ->> 'replayed' = 'true',
    'retrying a job delete is idempotent'
);

select app_test.expect_error(
    $sql$select public.update_job(
        'a0000000-0000-4000-8000-000000000008',
        '11111111-1111-4111-8111-111111111111',
        3, 'Edit Deleted', null, null, null, null
    )$sql$,
    'record_deleted',
    'a deleted job cannot be edited'
);

select app_test.expect_error(
    $sql$select public.create_step(
        'a0000000-0000-4000-8000-000000000009',
        '88888888-8888-4888-8888-888888888888',
        '11111111-1111-4111-8111-111111111111',
        'Under Deleted Job', date '2026-03-02', 'Current', 'Remote'
    )$sql$,
    'parent_deleted',
    'a new step cannot be added under a deleted job'
);

select app_test.expect_error(
    $sql$select public.update_step(
        'a0000000-0000-4000-8000-000000000010',
        '22222222-2222-4222-8222-222222222222',
        2, 'Edit Deleted Step', null, null, null
    )$sql$,
    'parent_deleted',
    'a step under a deleted job cannot be edited'
);

select app_test.expect_error(
    $sql$select public.create_job(
        'a0000000-0000-4000-8000-000000000011',
        '11111111-1111-4111-8111-111111111111',
        'Resurrected', '', '', 'OnGoing', 'Hybrid'
    )$sql$,
    'record_deleted',
    'a deleted job ID cannot be resurrected'
);

select app_test.expect_error(
    $sql$select public.create_step(
        'a0000000-0000-4000-8000-000000000012',
        '22222222-2222-4222-8222-222222222222',
        '44444444-4444-4444-8444-444444444444',
        'Resurrected Step', date '2026-03-03', 'Current', 'Remote'
    )$sql$,
    'record_deleted',
    'a deleted step ID cannot be resurrected under another job'
);

select app_test.ok(
    not exists (
        select 1
          from public.pull_changes(0, 100) c
         where c.record_id = '55555555-5555-4555-8555-555555555555'
    ),
    'account A pull excludes account B changes'
);

select app_test.ok(
    exists (
        select 1
          from public.pull_changes(0, 100) c
         where c.record_id = '11111111-1111-4111-8111-111111111111'
           and c.deleted
           and c.payload is null
    ),
    'pull exposes deletion events without deleted content'
);

-- ---------------------------------------------------------------------------
-- Anonymous role
-- ---------------------------------------------------------------------------

reset role;
set role anon;
select set_config('request.jwt.claims', '{"role":"anon"}', false);

select app_test.expect_error(
    'select count(*) from public.jobs',
    'permission denied',
    'anonymous role cannot read jobs'
);

select app_test.expect_error(
    $sql$select public.create_job(
        'c0000000-0000-4000-8000-000000000001',
        '99999999-9999-4999-8999-999999999999',
        'Anonymous', '', '', 'OnGoing', 'Hybrid'
    )$sql$,
    'permission denied',
    'anonymous role cannot call mutation RPCs'
);

select app_test.expect_error(
    'select * from public.pull_changes(0, 10)',
    'permission denied',
    'anonymous role cannot call pull_changes'
);

-- ---------------------------------------------------------------------------
-- Private-state assertions and finish
-- ---------------------------------------------------------------------------

reset role;

select app_test.ok(
    exists (
        select 1
          from app_private.deletion_markers
         where owner_id = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa'
           and entity_type = 'job'
           and record_id = '11111111-1111-4111-8111-111111111111'
    )
    and exists (
        select 1
          from app_private.deletion_markers
         where owner_id = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa'
           and entity_type = 'step'
           and record_id = '22222222-2222-4222-8222-222222222222'
    ),
    'deletion markers retain the deleted job and step identifiers'
);

select app_test.ok(
    (select count(*)
       from app_private.sync_changes
      where owner_id = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa'
        and entity_type = 'job'
        and record_id = '11111111-1111-4111-8111-111111111111'
        and deleted) = 1,
    'the change feed records exactly one deletion event per job'
);

select app_test.ok(
    (select count(*)
       from app_private.processed_mutations
      where owner_id = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa') > 0,
    'processed mutation IDs are stored privately per account'
);

select app_test.ok(
    (select display_name from public.profiles
      where user_id = 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb') = '',
    'cross-account profile edit left the other profile unchanged'
);

select app_test.finish();
