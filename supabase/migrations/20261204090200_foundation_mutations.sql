-- Transactional mutation and sync functions.
--
-- All functions derive the owner from the verified Supabase session
-- (auth.uid()). No function accepts an owner ID from the client. Job and step
-- writes are serialized per account by locking account_sync_state, which also
-- makes change-cursor allocation match commit visibility.
--
-- Every mutation accepts a client-generated mutation ID and records its result
-- in the same transaction. Retrying a lost response returns the original result
-- (replayed = true) and does not apply the write again.

create or replace function app_private.require_uid()
returns uuid
language plpgsql
stable
set search_path = ''
as $$
declare
    v_uid uuid := auth.uid();
begin
    if v_uid is null then
        raise exception 'not_authenticated' using errcode = '28000';
    end if;
    return v_uid;
end;
$$;

-- Insert the per-account row if needed and lock it for the rest of the
-- transaction. The lock is released at commit, after the change rows and the
-- processed-mutation row are visible.
create or replace function app_private.lock_account(p_owner uuid)
returns bigint
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_next bigint;
begin
    insert into app_private.account_sync_state (owner_id)
    values (p_owner)
    on conflict (owner_id) do nothing;

    select next_change_seq
      into v_next
      from app_private.account_sync_state
     where owner_id = p_owner
       for update;

    if v_next is null then
        raise exception 'sync_state_missing';
    end if;

    return v_next;
end;
$$;

create or replace function app_private.append_change(
    p_owner uuid,
    p_entity_type text,
    p_record_id uuid,
    p_revision bigint,
    p_deleted boolean
)
returns bigint
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_seq bigint;
begin
    update app_private.account_sync_state
       set next_change_seq = next_change_seq + 1,
           updated_at = now()
     where owner_id = p_owner
    returning next_change_seq - 1 into v_seq;

    if v_seq is null then
        raise exception 'sync_state_missing';
    end if;

    insert into app_private.sync_changes (
        owner_id, seq, entity_type, record_id, revision, deleted
    )
    values (
        p_owner, v_seq, p_entity_type, p_record_id, p_revision, p_deleted
    );

    return v_seq;
end;
$$;

-- ---------------------------------------------------------------------------
-- Jobs
-- ---------------------------------------------------------------------------

create or replace function public.create_job(
    p_mutation_id uuid,
    p_job_id uuid,
    p_company_name text,
    p_contact_name text default '',
    p_description text default '',
    p_status text default 'OnGoing',
    p_location text default 'Hybrid'
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_owner uuid := app_private.require_uid();
    v_existing jsonb;
    v_revision bigint;
    v_seq bigint;
    v_result jsonb;
begin
    perform app_private.lock_account(v_owner);

    select result
      into v_existing
      from app_private.processed_mutations
     where owner_id = v_owner
       and mutation_id = p_mutation_id;

    if v_existing is not null then
        return jsonb_set(v_existing, '{replayed}', 'true'::jsonb, true);
    end if;

    if p_mutation_id is null or p_job_id is null then
        raise exception 'invalid_id';
    end if;
    if p_company_name is null then
        raise exception 'invalid_company_name';
    end if;
    if p_status is null or p_status not in ('OnGoing', 'Old', 'Yes', 'No') then
        raise exception 'invalid_status';
    end if;
    if p_location is null or p_location not in ('OnSite', 'Remote', 'Hybrid') then
        raise exception 'invalid_location';
    end if;

    if exists (
        select 1
          from app_private.deletion_markers
         where owner_id = v_owner
           and entity_type = 'job'
           and record_id = p_job_id
    ) then
        raise exception 'record_deleted';
    end if;

    insert into public.jobs (
        owner_id, id, company_name, contact_name, description, status, location
    )
    values (
        v_owner,
        p_job_id,
        p_company_name,
        coalesce(p_contact_name, ''),
        coalesce(p_description, ''),
        p_status,
        p_location
    )
    returning revision into v_revision;

    v_seq := app_private.append_change(v_owner, 'job', p_job_id, v_revision, false);

    v_result := jsonb_build_object(
        'mutation_id', p_mutation_id,
        'entity', 'job',
        'id', p_job_id,
        'revision', v_revision,
        'deleted', false,
        'change_seq', v_seq,
        'replayed', false
    );

    insert into app_private.processed_mutations (
        owner_id, mutation_id, operation, entity_type, record_id, revision, result
    )
    values (
        v_owner, p_mutation_id, 'create_job', 'job', p_job_id, v_revision, v_result
    );

    return v_result;
exception
    when unique_violation then
        raise exception 'record_already_exists' using errcode = '23505';
end;
$$;

create or replace function public.update_job(
    p_mutation_id uuid,
    p_job_id uuid,
    p_base_revision bigint,
    p_company_name text default null,
    p_contact_name text default null,
    p_description text default null,
    p_status text default null,
    p_location text default null
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_owner uuid := app_private.require_uid();
    v_existing jsonb;
    v_job public.jobs%rowtype;
    v_revision bigint;
    v_seq bigint;
    v_result jsonb;
begin
    perform app_private.lock_account(v_owner);

    select result
      into v_existing
      from app_private.processed_mutations
     where owner_id = v_owner
       and mutation_id = p_mutation_id;

    if v_existing is not null then
        return jsonb_set(v_existing, '{replayed}', 'true'::jsonb, true);
    end if;

    if p_mutation_id is null or p_job_id is null or p_base_revision is null then
        raise exception 'invalid_id_or_revision';
    end if;
    if p_status is not null and p_status not in ('OnGoing', 'Old', 'Yes', 'No') then
        raise exception 'invalid_status';
    end if;
    if p_location is not null and p_location not in ('OnSite', 'Remote', 'Hybrid') then
        raise exception 'invalid_location';
    end if;

    select * into v_job
      from public.jobs
     where owner_id = v_owner
       and id = p_job_id
       for update;

    if not found then
        raise exception 'record_not_found';
    end if;
    if v_job.deleted then
        raise exception 'record_deleted';
    end if;
    if v_job.revision <> p_base_revision then
        raise exception 'revision_conflict'
            using detail = jsonb_build_object('current_revision', v_job.revision)::text;
    end if;

    update public.jobs
       set company_name = coalesce(p_company_name, company_name),
           contact_name = coalesce(p_contact_name, contact_name),
           description = coalesce(p_description, description),
           status = coalesce(p_status, status),
           location = coalesce(p_location, location),
           revision = revision + 1
     where owner_id = v_owner
       and id = p_job_id
    returning revision into v_revision;

    v_seq := app_private.append_change(v_owner, 'job', p_job_id, v_revision, false);

    v_result := jsonb_build_object(
        'mutation_id', p_mutation_id,
        'entity', 'job',
        'id', p_job_id,
        'revision', v_revision,
        'deleted', false,
        'change_seq', v_seq,
        'replayed', false
    );

    insert into app_private.processed_mutations (
        owner_id, mutation_id, operation, entity_type, record_id, revision, result
    )
    values (
        v_owner, p_mutation_id, 'update_job', 'job', p_job_id, v_revision, v_result
    );

    return v_result;
end;
$$;

create or replace function public.delete_job(
    p_mutation_id uuid,
    p_job_id uuid,
    p_base_revision bigint
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_owner uuid := app_private.require_uid();
    v_existing jsonb;
    v_job public.jobs%rowtype;
    v_revision bigint;
    v_seq bigint;
    v_result jsonb;
    v_deleted_steps jsonb := '[]'::jsonb;
    v_step record;
begin
    perform app_private.lock_account(v_owner);

    select result
      into v_existing
      from app_private.processed_mutations
     where owner_id = v_owner
       and mutation_id = p_mutation_id;

    if v_existing is not null then
        return jsonb_set(v_existing, '{replayed}', 'true'::jsonb, true);
    end if;

    if p_mutation_id is null or p_job_id is null or p_base_revision is null then
        raise exception 'invalid_id_or_revision';
    end if;

    select * into v_job
      from public.jobs
     where owner_id = v_owner
       and id = p_job_id
       for update;

    if not found then
        raise exception 'record_not_found';
    end if;

    -- A delete that arrives after another device already deleted the job is a
    -- success. Deletion wins; the client receives the current deletion state.
    if v_job.deleted then
        v_result := jsonb_build_object(
            'mutation_id', p_mutation_id,
            'entity', 'job',
            'id', p_job_id,
            'revision', v_job.revision,
            'deleted', true,
            'change_seq', null,
            'deleted_steps', '[]'::jsonb,
            'replayed', false
        );
        insert into app_private.processed_mutations (
            owner_id, mutation_id, operation, entity_type, record_id, revision, result
        )
        values (
            v_owner, p_mutation_id, 'delete_job', 'job', p_job_id, v_job.revision, v_result
        );
        return v_result;
    end if;

    if v_job.revision <> p_base_revision then
        raise exception 'revision_conflict'
            using detail = jsonb_build_object('current_revision', v_job.revision)::text;
    end if;

    -- Soft-delete every active step and the job in this single transaction.
    -- The per-account lock prevents a concurrent create_step from slipping in.
    for v_step in
        with deleted_steps as (
            update public.steps
               set deleted = true,
                   deleted_at = now(),
                   revision = revision + 1
             where owner_id = v_owner
               and job_id = p_job_id
               and not deleted
            returning id, revision
        )
        select id, revision from deleted_steps
    loop
        insert into app_private.deletion_markers (
            owner_id, entity_type, record_id, revision
        )
        values (v_owner, 'step', v_step.id, v_step.revision)
        on conflict (owner_id, entity_type, record_id) do update
            set revision = excluded.revision,
                deleted_at = excluded.deleted_at;

        perform app_private.append_change(
            v_owner, 'step', v_step.id, v_step.revision, true
        );

        v_deleted_steps := v_deleted_steps || jsonb_build_array(
            jsonb_build_object('id', v_step.id, 'revision', v_step.revision)
        );
    end loop;

    update public.jobs
       set deleted = true,
           deleted_at = now(),
           revision = revision + 1
     where owner_id = v_owner
       and id = p_job_id
    returning revision into v_revision;

    insert into app_private.deletion_markers (
        owner_id, entity_type, record_id, revision
    )
    values (v_owner, 'job', p_job_id, v_revision)
    on conflict (owner_id, entity_type, record_id) do update
        set revision = excluded.revision,
            deleted_at = excluded.deleted_at;

    v_seq := app_private.append_change(v_owner, 'job', p_job_id, v_revision, true);

    v_result := jsonb_build_object(
        'mutation_id', p_mutation_id,
        'entity', 'job',
        'id', p_job_id,
        'revision', v_revision,
        'deleted', true,
        'change_seq', v_seq,
        'deleted_steps', v_deleted_steps,
        'replayed', false
    );

    insert into app_private.processed_mutations (
        owner_id, mutation_id, operation, entity_type, record_id, revision, result
    )
    values (
        v_owner, p_mutation_id, 'delete_job', 'job', p_job_id, v_revision, v_result
    );

    return v_result;
end;
$$;

-- ---------------------------------------------------------------------------
-- Steps
-- ---------------------------------------------------------------------------

create or replace function public.create_step(
    p_mutation_id uuid,
    p_step_id uuid,
    p_job_id uuid,
    p_name text,
    p_step_date date,
    p_status text default 'Current',
    p_location text default 'Remote'
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_owner uuid := app_private.require_uid();
    v_existing jsonb;
    v_job public.jobs%rowtype;
    v_revision bigint;
    v_seq bigint;
    v_result jsonb;
begin
    perform app_private.lock_account(v_owner);

    select result
      into v_existing
      from app_private.processed_mutations
     where owner_id = v_owner
       and mutation_id = p_mutation_id;

    if v_existing is not null then
        return jsonb_set(v_existing, '{replayed}', 'true'::jsonb, true);
    end if;

    if p_mutation_id is null or p_step_id is null or p_job_id is null then
        raise exception 'invalid_id';
    end if;
    if p_name is null then
        raise exception 'invalid_step_name';
    end if;
    if p_step_date is null then
        raise exception 'invalid_step_date';
    end if;
    if p_status is null or p_status not in ('Done', 'Current', 'Future') then
        raise exception 'invalid_status';
    end if;
    if p_location is null or p_location not in ('OnSite', 'Remote') then
        raise exception 'invalid_location';
    end if;

    select * into v_job
      from public.jobs
     where owner_id = v_owner
       and id = p_job_id
       for update;

    if not found then
        raise exception 'parent_not_found';
    end if;
    if v_job.deleted then
        raise exception 'parent_deleted';
    end if;

    if exists (
        select 1
          from app_private.deletion_markers
         where owner_id = v_owner
           and entity_type = 'step'
           and record_id = p_step_id
    ) then
        raise exception 'record_deleted';
    end if;

    insert into public.steps (
        owner_id, id, job_id, name, step_date, status, location
    )
    values (
        v_owner, p_step_id, p_job_id, p_name, p_step_date, p_status, p_location
    )
    returning revision into v_revision;

    v_seq := app_private.append_change(v_owner, 'step', p_step_id, v_revision, false);

    v_result := jsonb_build_object(
        'mutation_id', p_mutation_id,
        'entity', 'step',
        'id', p_step_id,
        'job_id', p_job_id,
        'revision', v_revision,
        'deleted', false,
        'change_seq', v_seq,
        'replayed', false
    );

    insert into app_private.processed_mutations (
        owner_id, mutation_id, operation, entity_type, record_id, revision, result
    )
    values (
        v_owner, p_mutation_id, 'create_step', 'step', p_step_id, v_revision, v_result
    );

    return v_result;
exception
    when unique_violation then
        raise exception 'record_already_exists' using errcode = '23505';
end;
$$;

create or replace function public.update_step(
    p_mutation_id uuid,
    p_step_id uuid,
    p_base_revision bigint,
    p_name text default null,
    p_step_date date default null,
    p_status text default null,
    p_location text default null
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_owner uuid := app_private.require_uid();
    v_existing jsonb;
    v_job public.jobs%rowtype;
    v_step public.steps%rowtype;
    v_job_id uuid;
    v_revision bigint;
    v_seq bigint;
    v_result jsonb;
begin
    perform app_private.lock_account(v_owner);

    select result
      into v_existing
      from app_private.processed_mutations
     where owner_id = v_owner
       and mutation_id = p_mutation_id;

    if v_existing is not null then
        return jsonb_set(v_existing, '{replayed}', 'true'::jsonb, true);
    end if;

    if p_mutation_id is null or p_step_id is null or p_base_revision is null then
        raise exception 'invalid_id_or_revision';
    end if;
    if p_status is not null and p_status not in ('Done', 'Current', 'Future') then
        raise exception 'invalid_status';
    end if;
    if p_location is not null and p_location not in ('OnSite', 'Remote') then
        raise exception 'invalid_location';
    end if;

    select job_id into v_job_id
      from public.steps
     where owner_id = v_owner
       and id = p_step_id;

    if not found then
        raise exception 'record_not_found';
    end if;

    select * into v_job
      from public.jobs
     where owner_id = v_owner
       and id = v_job_id
       for update;

    if not found then
        raise exception 'parent_not_found';
    end if;
    if v_job.deleted then
        raise exception 'parent_deleted';
    end if;

    select * into v_step
      from public.steps
     where owner_id = v_owner
       and id = p_step_id
       for update;

    if not found then
        raise exception 'record_not_found';
    end if;
    if v_step.deleted then
        raise exception 'record_deleted';
    end if;
    if v_step.revision <> p_base_revision then
        raise exception 'revision_conflict'
            using detail = jsonb_build_object('current_revision', v_step.revision)::text;
    end if;

    update public.steps
       set name = coalesce(p_name, name),
           step_date = coalesce(p_step_date, step_date),
           status = coalesce(p_status, status),
           location = coalesce(p_location, location),
           revision = revision + 1
     where owner_id = v_owner
       and id = p_step_id
    returning revision into v_revision;

    v_seq := app_private.append_change(v_owner, 'step', p_step_id, v_revision, false);

    v_result := jsonb_build_object(
        'mutation_id', p_mutation_id,
        'entity', 'step',
        'id', p_step_id,
        'job_id', v_job_id,
        'revision', v_revision,
        'deleted', false,
        'change_seq', v_seq,
        'replayed', false
    );

    insert into app_private.processed_mutations (
        owner_id, mutation_id, operation, entity_type, record_id, revision, result
    )
    values (
        v_owner, p_mutation_id, 'update_step', 'step', p_step_id, v_revision, v_result
    );

    return v_result;
end;
$$;

create or replace function public.delete_step(
    p_mutation_id uuid,
    p_step_id uuid,
    p_base_revision bigint
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_owner uuid := app_private.require_uid();
    v_existing jsonb;
    v_step public.steps%rowtype;
    v_revision bigint;
    v_seq bigint;
    v_result jsonb;
begin
    perform app_private.lock_account(v_owner);

    select result
      into v_existing
      from app_private.processed_mutations
     where owner_id = v_owner
       and mutation_id = p_mutation_id;

    if v_existing is not null then
        return jsonb_set(v_existing, '{replayed}', 'true'::jsonb, true);
    end if;

    if p_mutation_id is null or p_step_id is null or p_base_revision is null then
        raise exception 'invalid_id_or_revision';
    end if;

    select * into v_step
      from public.steps
     where owner_id = v_owner
       and id = p_step_id
       for update;

    if not found then
        raise exception 'record_not_found';
    end if;

    if v_step.deleted then
        v_result := jsonb_build_object(
            'mutation_id', p_mutation_id,
            'entity', 'step',
            'id', p_step_id,
            'job_id', v_step.job_id,
            'revision', v_step.revision,
            'deleted', true,
            'change_seq', null,
            'replayed', false
        );
        insert into app_private.processed_mutations (
            owner_id, mutation_id, operation, entity_type, record_id, revision, result
        )
        values (
            v_owner, p_mutation_id, 'delete_step', 'step', p_step_id, v_step.revision, v_result
        );
        return v_result;
    end if;

    if v_step.revision <> p_base_revision then
        raise exception 'revision_conflict'
            using detail = jsonb_build_object('current_revision', v_step.revision)::text;
    end if;

    update public.steps
       set deleted = true,
           deleted_at = now(),
           revision = revision + 1
     where owner_id = v_owner
       and id = p_step_id
    returning revision into v_revision;

    insert into app_private.deletion_markers (
        owner_id, entity_type, record_id, revision
    )
    values (v_owner, 'step', p_step_id, v_revision)
    on conflict (owner_id, entity_type, record_id) do update
        set revision = excluded.revision,
            deleted_at = excluded.deleted_at;

    v_seq := app_private.append_change(v_owner, 'step', p_step_id, v_revision, true);

    v_result := jsonb_build_object(
        'mutation_id', p_mutation_id,
        'entity', 'step',
        'id', p_step_id,
        'job_id', v_step.job_id,
        'revision', v_revision,
        'deleted', true,
        'change_seq', v_seq,
        'replayed', false
    );

    insert into app_private.processed_mutations (
        owner_id, mutation_id, operation, entity_type, record_id, revision, result
    )
    values (
        v_owner, p_mutation_id, 'delete_step', 'step', p_step_id, v_revision, v_result
    );

    return v_result;
end;
$$;

-- ---------------------------------------------------------------------------
-- Pull
-- ---------------------------------------------------------------------------

create or replace function public.pull_changes(
    p_since_seq bigint default 0,
    p_limit integer default 500
)
returns table (
    seq bigint,
    entity_type text,
    record_id uuid,
    revision bigint,
    deleted boolean,
    payload jsonb,
    changed_at timestamptz
)
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_owner uuid := app_private.require_uid();
begin
    if p_since_seq is null or p_since_seq < 0 then
        raise exception 'invalid_cursor';
    end if;
    if p_limit is null or p_limit < 1 or p_limit > 1000 then
        raise exception 'invalid_limit';
    end if;

    return query
    select
        c.seq,
        c.entity_type,
        c.record_id,
        c.revision,
        c.deleted,
        case
            when c.deleted then null::jsonb
            when c.entity_type = 'job' then jsonb_build_object(
                'id', j.id,
                'company_name', j.company_name,
                'contact_name', j.contact_name,
                'description', j.description,
                'status', j.status,
                'location', j.location,
                'revision', j.revision,
                'deleted', j.deleted
            )
            when c.entity_type = 'step' then jsonb_build_object(
                'id', s.id,
                'job_id', s.job_id,
                'name', s.name,
                'status', s.status,
                'location', s.location,
                'step_date', s.step_date,
                'revision', s.revision,
                'deleted', s.deleted
            )
            else null::jsonb
        end,
        c.changed_at
      from app_private.sync_changes c
      left join public.jobs j
        on c.entity_type = 'job'
       and j.owner_id = c.owner_id
       and j.id = c.record_id
      left join public.steps s
        on c.entity_type = 'step'
       and s.owner_id = c.owner_id
       and s.id = c.record_id
     where c.owner_id = v_owner
       and c.seq > p_since_seq
     order by c.seq
     limit p_limit;
end;
$$;

-- ---------------------------------------------------------------------------
-- Privileges
-- ---------------------------------------------------------------------------

revoke all on all functions in schema app_private from public;
revoke all on all functions in schema app_private from anon, authenticated;

revoke all on function public.create_job(uuid, uuid, text, text, text, text, text) from public;
revoke all on function public.update_job(uuid, uuid, bigint, text, text, text, text, text) from public;
revoke all on function public.delete_job(uuid, uuid, bigint) from public;
revoke all on function public.create_step(uuid, uuid, uuid, text, date, text, text) from public;
revoke all on function public.update_step(uuid, uuid, bigint, text, date, text, text) from public;
revoke all on function public.delete_step(uuid, uuid, bigint) from public;
revoke all on function public.pull_changes(bigint, integer) from public;

revoke all on function public.create_job(uuid, uuid, text, text, text, text, text) from anon;
revoke all on function public.update_job(uuid, uuid, bigint, text, text, text, text, text) from anon;
revoke all on function public.delete_job(uuid, uuid, bigint) from anon;
revoke all on function public.create_step(uuid, uuid, uuid, text, date, text, text) from anon;
revoke all on function public.update_step(uuid, uuid, bigint, text, date, text, text) from anon;
revoke all on function public.delete_step(uuid, uuid, bigint) from anon;
revoke all on function public.pull_changes(bigint, integer) from anon;

grant execute on function public.create_job(uuid, uuid, text, text, text, text, text) to authenticated;
grant execute on function public.update_job(uuid, uuid, bigint, text, text, text, text, text) to authenticated;
grant execute on function public.delete_job(uuid, uuid, bigint) to authenticated;
grant execute on function public.create_step(uuid, uuid, uuid, text, date, text, text) to authenticated;
grant execute on function public.update_step(uuid, uuid, bigint, text, date, text, text) to authenticated;
grant execute on function public.delete_step(uuid, uuid, bigint) to authenticated;
grant execute on function public.pull_changes(bigint, integer) to authenticated;

comment on function public.create_job(uuid, uuid, text, text, text, text, text) is
    'Create an account-owned job. Owner comes from auth.uid(); mutation ID makes retries idempotent.';
comment on function public.update_job(uuid, uuid, bigint, text, text, text, text, text) is
    'Update an owned job against its base revision. Stale revisions raise revision_conflict.';
comment on function public.delete_job(uuid, uuid, bigint) is
    'Soft-delete an owned job and all of its steps in one transaction, including deletion markers.';
comment on function public.create_step(uuid, uuid, uuid, text, date, text, text) is
    'Create a step under an owned, non-deleted job. Cross-account parent IDs raise parent_not_found.';
comment on function public.update_step(uuid, uuid, bigint, text, date, text, text) is
    'Update an owned step against its base revision; edits under a deleted job are rejected.';
comment on function public.delete_step(uuid, uuid, bigint) is
    'Soft-delete an owned step and record its deletion marker.';
comment on function public.pull_changes(bigint, integer) is
    'Read the signed-in account change feed after a cursor. Never exposes another account or private sync tables.';
