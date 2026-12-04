-- #70 account-closure/deletion acceptance checks.
--
-- Run after the foundation suite on the same disposable database. These checks
-- prove that a closing account cannot write or sync even with an already-issued
-- JWT, that a trusted service-role path purges only that account, and that the
-- deletion receipt stays idempotent after the Auth identity is removed.
--
-- Fixtures
--   account C: cccccccc-cccc-4ccc-8ccc-cccccccccccc
--   account D: dddddddd-dddd-4ddd-8ddd-dddddddddddd

insert into auth.users (id, aud, role, email, email_confirmed_at, raw_app_meta_data, raw_user_meta_data)
values
    ('cccccccc-cccc-4ccc-8ccc-cccccccccccc', 'authenticated', 'authenticated',
     'account-c@example.test', now(), '{}'::jsonb, '{}'::jsonb),
    ('dddddddd-dddd-4ddd-8ddd-dddddddddddd', 'authenticated', 'authenticated',
     'account-d@example.test', now(), '{}'::jsonb, '{}'::jsonb)
on conflict (id) do nothing;

select app_test.ok(
    to_regclass('app_private.account_deletion_state') is not null
    and to_regclass('app_private.account_deletion_requests') is not null,
    'deletion state and receipt tables exist'
);

select app_test.ok(
    not has_function_privilege(
        'authenticated',
        'public.service_begin_account_deletion(uuid, uuid)',
        'EXECUTE'
    )
    and not has_function_privilege(
        'authenticated',
        'public.service_purge_account_data(uuid)',
        'EXECUTE'
    )
    and not has_function_privilege(
        'authenticated',
        'public.service_finish_account_deletion(uuid, uuid, text)',
        'EXECUTE'
    )
    and not has_function_privilege(
        'authenticated',
        'public.service_get_account_deletion_status(uuid)',
        'EXECUTE'
    ),
    'client roles cannot execute trusted deletion functions'
);

select app_test.ok(
    has_function_privilege(
        'service_role',
        'public.service_begin_account_deletion(uuid, uuid)',
        'EXECUTE'
    )
    and has_function_privilege(
        'service_role',
        'public.service_purge_account_data(uuid)',
        'EXECUTE'
    ),
    'service_role can execute the trusted deletion functions'
);

-- Account C has real data before it starts closing.
select set_config(
    'request.jwt.claims',
    '{"sub":"cccccccc-cccc-4ccc-8ccc-cccccccccccc","role":"authenticated"}',
    false
);
set role authenticated;

select app_test.ok(
    public.create_job(
        'c0000000-0000-4000-8000-000000000001',
        'c1111111-1111-4111-8111-111111111111',
        'Closing Co', '', '', 'OnGoing', 'Hybrid'
    ) ->> 'revision' = '1',
    'account C creates a job before deletion starts'
);

select app_test.ok(
    public.create_step(
        'c0000000-0000-4000-8000-000000000002',
        'c2222222-2222-4222-8222-222222222222',
        'c1111111-1111-4111-8111-111111111111',
        'Closing Step', date '2026-04-01', 'Current', 'Remote'
    ) ->> 'revision' = '1',
    'account C creates a linked step before deletion starts'
);

reset role;

select set_config(
    'request.jwt.claims',
    '{"sub":"dddddddd-dddd-4ddd-8ddd-dddddddddddd","role":"authenticated"}',
    false
);
set role authenticated;

select app_test.ok(
    public.create_job(
        'd0000000-0000-4000-8000-000000000001',
        'd1111111-1111-4111-8111-111111111111',
        'Surviving Co', '', '', 'OnGoing', 'OnSite'
    ) ->> 'revision' = '1',
    'account D creates its own job'
);

reset role;

-- The trusted edge function marks C closing and records the receipt.
set role service_role;
select set_config('request.jwt.claims', '{"role":"service_role"}', false);

select app_test.ok(
    public.service_begin_account_deletion(
        'c0000000-0000-4000-8000-0000000000aa',
        'cccccccc-cccc-4ccc-8ccc-cccccccccccc'
    ) ->> 'status' = 'closing',
    'trusted deletion marks account C closing'
);

reset role;

select app_test.ok(
    (select count(*)
       from app_private.account_deletion_state
      where owner_id = 'cccccccc-cccc-4ccc-8ccc-cccccccccccc'
        and status = 'closing') = 1,
    'the closing state is persisted for old sessions to observe'
);

-- An already-issued account C session must now fail every write and sync path.
select set_config(
    'request.jwt.claims',
    '{"sub":"cccccccc-cccc-4ccc-8ccc-cccccccccccc","role":"authenticated"}',
    false
);
set role authenticated;

select app_test.expect_error(
    $sql$select public.create_job(
        'c0000000-0000-4000-8000-000000000003',
        'c3333333-3333-4333-8333-333333333333',
        'Late Write', '', '', 'OnGoing', 'Hybrid'
    )$sql$,
    'account_closing',
    'an old session cannot create a job while deletion is closing'
);

select app_test.expect_error(
    $sql$select public.update_job(
        'c0000000-0000-4000-8000-000000000004',
        'c1111111-1111-4111-8111-111111111111',
        1, 'Late Update', null, null, null, null
    )$sql$,
    'account_closing',
    'an old session cannot update a job while deletion is closing'
);

select app_test.expect_error(
    $sql$select public.create_step(
        'c0000000-0000-4000-8000-000000000005',
        'c4444444-4444-4444-8444-444444444444',
        'c1111111-1111-4111-8111-111111111111',
        'Late Step', date '2026-04-02', 'Current', 'Remote'
    )$sql$,
    'account_closing',
    'an old session cannot create a step while deletion is closing'
);

select app_test.expect_error(
    'select * from public.pull_changes(0, 100)',
    'account_closing',
    'an old session cannot pull sync changes while deletion is closing'
);

select app_test.expect_error(
    $sql$update public.profiles
        set display_name = 'Late Profile'
      where user_id = 'cccccccc-cccc-4ccc-8ccc-cccccccccccc'$sql$,
    'account_closing',
    'an old session cannot edit its profile while deletion is closing'
);

-- Account D is unaffected by account C's closure.
reset role;
select set_config(
    'request.jwt.claims',
    '{"sub":"dddddddd-dddd-4ddd-8ddd-dddddddddddd","role":"authenticated"}',
    false
);
set role authenticated;

select app_test.ok(
    public.update_job(
        'd0000000-0000-4000-8000-000000000002',
        'd1111111-1111-4111-8111-111111111111',
        1, 'Surviving Co Updated', null, null, null, null
    ) ->> 'revision' = '2',
    'another account can still write while account C is closing'
);

select app_test.ok(
    exists (
        select 1
          from public.pull_changes(0, 100) c
         where c.record_id = 'd1111111-1111-4111-8111-111111111111'
    ),
    'another account can still pull its own changes while account C is closing'
);

reset role;

-- The trusted path purges C, then removes its Auth identity and keeps the receipt.
set role service_role;
select set_config('request.jwt.claims', '{"role":"service_role"}', false);

select app_test.ok(
    public.service_purge_account_data(
        'cccccccc-cccc-4ccc-8ccc-cccccccccccc'
    ) ->> 'deleted_jobs' = '1',
    'trusted purge removes account C jobs'
);

reset role;

select app_test.ok(
    (select count(*) from public.jobs
      where owner_id = 'cccccccc-cccc-4ccc-8ccc-cccccccccccc') = 0
    and (select count(*) from public.steps
          where owner_id = 'cccccccc-cccc-4ccc-8ccc-cccccccccccc') = 0
    and (select count(*) from public.profiles
          where user_id = 'cccccccc-cccc-4ccc-8ccc-cccccccccccc') = 0,
    'account C job, step and profile rows are purged'
);

select app_test.ok(
    (select count(*) from app_private.sync_changes
      where owner_id = 'cccccccc-cccc-4ccc-8ccc-cccccccccccc') = 0
    and (select count(*) from app_private.deletion_markers
          where owner_id = 'cccccccc-cccc-4ccc-8ccc-cccccccccccc') = 0
    and (select count(*) from app_private.processed_mutations
          where owner_id = 'cccccccc-cccc-4ccc-8ccc-cccccccccccc') = 0
    and (select count(*) from app_private.account_sync_state
          where owner_id = 'cccccccc-cccc-4ccc-8ccc-cccccccccccc') = 0,
    'account C private sync metadata is purged'
);

select app_test.ok(
    (select count(*) from public.jobs
      where owner_id = 'dddddddd-dddd-4ddd-8ddd-dddddddddddd') = 1
    and (select count(*) from app_private.sync_changes
          where owner_id = 'dddddddd-dddd-4ddd-8ddd-dddddddddddd') > 0,
    'trusted purge leaves account D data and sync state untouched'
);

select app_test.ok(
    (select status
       from app_private.account_deletion_state
      where owner_id = 'cccccccc-cccc-4ccc-8ccc-cccccccccccc') = 'purging',
    'the closing state remains until the Auth identity is removed'
);

set role service_role;

select app_test.ok(
    public.service_purge_account_data(
        'cccccccc-cccc-4ccc-8ccc-cccccccccccc'
    ) ->> 'deleted_jobs' = '0',
    'repeating the purge is safe and removes nothing else'
);

reset role;

delete from auth.users where id = 'cccccccc-cccc-4ccc-8ccc-cccccccccccc';

select app_test.ok(
    not exists (
        select 1
          from app_private.account_deletion_state
         where owner_id = 'cccccccc-cccc-4ccc-8ccc-cccccccccccc'
    ),
    'removing the Auth identity cascades the closing state'
);

select app_test.ok(
    (select status
       from app_private.account_deletion_requests
      where request_id = 'c0000000-0000-4000-8000-0000000000aa') = 'purging',
    'the deletion receipt survives the Auth identity removal'
);

set role service_role;

select app_test.ok(
    public.service_finish_account_deletion(
        'c0000000-0000-4000-8000-0000000000aa',
        'cccccccc-cccc-4ccc-8ccc-cccccccccccc',
        null
    ) ->> 'status' = 'completed',
    'the trusted path records a completed deletion receipt'
);

select app_test.ok(
    public.service_begin_account_deletion(
        'c0000000-0000-4000-8000-0000000000aa',
        'cccccccc-cccc-4ccc-8ccc-cccccccccccc'
    ) ->> 'replayed' = 'true',
    'retrying the same request after Auth deletion is idempotent'
);

select app_test.ok(
    public.service_get_account_deletion_status(
        'c0000000-0000-4000-8000-0000000000aa'
    ) ->> 'status' = 'completed',
    'the completed receipt can be read for a lost-response retry'
);

select app_test.ok(
    public.service_get_account_deletion_status(
        'c0000000-0000-4000-8000-0000000000ff'
    ) ->> 'status' = 'not_found',
    'an unknown request id has no receipt'
);

reset role;

-- Even a JWT that still names C cannot write after the Auth identity is gone.
select set_config(
    'request.jwt.claims',
    '{"sub":"cccccccc-cccc-4ccc-8ccc-cccccccccccc","role":"authenticated"}',
    false
);
set role authenticated;

select app_test.expect_error(
    $sql$select public.create_job(
        'c0000000-0000-4000-8000-000000000006',
        'c5555555-5555-4555-8555-555555555555',
        'After Auth Delete', '', '', 'OnGoing', 'Hybrid'
    )$sql$,
    'not_authenticated',
    'an old JWT cannot write after the Auth identity is deleted'
);

select app_test.expect_error(
    'select * from public.pull_changes(0, 100)',
    'not_authenticated',
    'an old JWT cannot sync after the Auth identity is deleted'
);

reset role;

-- Account D is still intact and isolated.
select set_config(
    'request.jwt.claims',
    '{"sub":"dddddddd-dddd-4ddd-8ddd-dddddddddddd","role":"authenticated"}',
    false
);
set role authenticated;

select app_test.ok(
    (select count(*) from public.jobs) = 1
    and (select id from public.jobs) = 'd1111111-1111-4111-8111-111111111111'::uuid,
    'account D still sees only its own surviving job'
);

reset role;

select app_test.finish();
