-- Test-only bootstrap for the #64 SQL policy suite.
--
-- This file is not a production migration. It provides the minimal pieces of a
-- Supabase project that the migrations and tests need when the suite is run on
-- a plain PostgreSQL database (for example a CI service container):
--   * the anon / authenticated / service_role roles,
--   * a minimal auth.users table,
--   * auth.uid(),
--   * a tiny assertion harness in the app_test schema.
--
-- It is safe to run against a local Supabase database as well: every object is
-- created only if it does not already exist. Run this before the migrations.

do $$
begin
    if not exists (select 1 from pg_roles where rolname = 'anon') then
        create role anon nologin;
    end if;
    if not exists (select 1 from pg_roles where rolname = 'authenticated') then
        create role authenticated nologin;
    end if;
    if not exists (select 1 from pg_roles where rolname = 'service_role') then
        create role service_role nologin bypassrls;
    end if;
end;
$$;

create schema if not exists auth;

create table if not exists auth.users (
    id uuid primary key,
    aud text,
    role text,
    email text unique,
    email_confirmed_at timestamptz,
    raw_app_meta_data jsonb default '{}'::jsonb,
    raw_user_meta_data jsonb default '{}'::jsonb,
    created_at timestamptz default now(),
    updated_at timestamptz default now()
);

do $$
begin
    if to_regprocedure('auth.uid()') is null then
        execute $fn$
            create function auth.uid()
            returns uuid
            language sql
            stable
            as $body$
                select coalesce(
                    nullif(current_setting('request.jwt.claim.sub', true), ''),
                    nullif(current_setting('request.jwt.claims', true), '')::jsonb ->> 'sub'
                )::uuid
            $body$;
        $fn$;
    end if;
end;
$$;

grant usage on schema auth to anon, authenticated, service_role;
grant execute on function auth.uid() to public;

create schema if not exists app_test;

create table if not exists app_test.results (
    id bigserial primary key,
    passed boolean not null,
    description text not null,
    detail text
);

create sequence if not exists app_test.tap_seq;
alter sequence app_test.tap_seq restart with 1;

-- Returns one TAP line so the same suite can be run with psql or pg_prove.
create or replace function app_test.ok(
    p_condition boolean,
    p_description text,
    p_detail text default null
)
returns text
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_number bigint := nextval('app_test.tap_seq');
    v_line text;
begin
    insert into app_test.results (passed, description, detail)
    values (p_condition, p_description, p_detail);

    if p_condition then
        v_line := format('ok %s - %s', v_number, p_description);
        raise notice 'PASS: %', p_description;
    else
        v_line := format('not ok %s - %s', v_number, p_description);
        raise notice 'FAIL: % %', p_description, coalesce('[' || p_detail || ']', '');
    end if;

    return v_line;
end;
$$;

-- Execute one SQL statement as the current role and assert that it raises an
-- error whose message matches the expected POSIX regex.
create or replace function app_test.expect_error(
    p_sql text,
    p_expected_message text,
    p_description text
)
returns text
language plpgsql
as $$
begin
    begin
        execute p_sql;
    exception
        when others then
            return app_test.ok(
                sqlerrm ~ p_expected_message,
                p_description,
                'got: ' || sqlerrm
            );
    end;

    return app_test.ok(false, p_description, 'no error was raised');
end;
$$;

-- Execute one statement as the current role and return its affected row count.
create or replace function app_test.affected_rows(p_sql text)
returns bigint
language plpgsql
as $$
declare
    v_count bigint;
begin
    execute p_sql;
    get diagnostics v_count = row_count;
    return v_count;
end;
$$;

create or replace function app_test.finish()
returns text
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_total integer;
    v_failed integer;
begin
    select count(*), count(*) filter (where not passed)
      into v_total, v_failed
      from app_test.results;

    if v_failed > 0 then
        raise exception '% of % SQL policy checks failed', v_failed, v_total;
    end if;

    raise notice 'ALL % SQL POLICY/MUTATION CHECKS PASSED', v_total;
    return format('1..%s', v_total);
end;
$$;

truncate app_test.results restart identity;

grant usage on schema app_test to public;
grant execute on function app_test.ok(boolean, text, text) to public;
grant execute on function app_test.expect_error(text, text, text) to public;
grant execute on function app_test.affected_rows(text) to public;
grant execute on function app_test.finish() to public;
