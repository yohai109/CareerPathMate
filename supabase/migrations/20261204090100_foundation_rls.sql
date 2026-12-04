-- Row-level security and client privileges for account-owned data.
--
-- The client roles may SELECT only their own rows. They intentionally receive
-- no INSERT/UPDATE/DELETE privilege on jobs or steps: every tracker write goes
-- through the transactional mutation functions in the next migration, which
-- own revision allocation, parent-state checks, deletion markers and idempotency.
--
-- Profiles are the one direct-write exception: a signed-in user may edit only
-- the display name of their own profile.

alter table public.profiles enable row level security;
alter table public.jobs enable row level security;
alter table public.steps enable row level security;

revoke all on public.profiles from anon, authenticated;
revoke all on public.jobs from anon, authenticated;
revoke all on public.steps from anon, authenticated;

grant usage on schema public to anon, authenticated;

grant select on public.profiles to authenticated;
grant update (display_name, updated_at) on public.profiles to authenticated;

grant select on public.jobs to authenticated;
grant select on public.steps to authenticated;

create policy profiles_select_own
    on public.profiles
    for select
    to authenticated
    using ((select auth.uid()) = user_id);

create policy profiles_update_own
    on public.profiles
    for update
    to authenticated
    using ((select auth.uid()) = user_id)
    with check ((select auth.uid()) = user_id);

create policy jobs_select_own
    on public.jobs
    for select
    to authenticated
    using ((select auth.uid()) = owner_id);

create policy steps_select_own
    on public.steps
    for select
    to authenticated
    using ((select auth.uid()) = owner_id);

-- Defense in depth: even if a future migration accidentally grants DML to a
-- client role, these tables still have no write policy. RLS therefore denies
-- the operation unless it runs as the SECURITY DEFINER mutation functions.
comment on table public.jobs is
    'Account-owned job records. revision and deleted are server-managed; clients have SELECT-only access and write through mutation RPCs.';
comment on table public.steps is
    'Account-owned job steps. Clients have SELECT-only access; writes go through mutation RPCs.';
