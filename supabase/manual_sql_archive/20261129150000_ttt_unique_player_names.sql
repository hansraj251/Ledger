-- Align Ledger Tic Tac Toe: unique player display names.
-- Names are unique case-insensitively after trimming whitespace.

begin;

-- Reconcile any duplicate names already stored before creating the unique index.
-- Keep the oldest profile's chosen name; assign deterministic unique fallback
-- names to later duplicates so this migration can be applied without dropping profiles.
with ranked_profiles as (
    select
        user_id,
        row_number() over (
            partition by lower(btrim(display_name))
            order by updated_at asc, user_id asc
        ) as duplicate_number
    from public.ttt_player_profiles
)
update public.ttt_player_profiles as profiles
set
    display_name = 'Player-' || upper(substr(replace(profiles.user_id::text, '-', ''), 1, 17)),
    updated_at = now()
from ranked_profiles
where ranked_profiles.user_id = profiles.user_id
  and ranked_profiles.duplicate_number > 1;

create unique index if not exists ttt_player_profiles_display_name_unique
    on public.ttt_player_profiles (lower(btrim(display_name)));

create or replace function public.ttt_set_display_name(p_display_name text)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    v_uid uuid := auth.uid();
    v_name text := btrim(coalesce(p_display_name, ''));
begin
    if v_uid is null then
        raise exception 'Authentication required';
    end if;

    if char_length(v_name) < 2 or char_length(v_name) > 24 then
        raise exception 'Player name must be 2 to 24 characters';
    end if;

    -- Serialize name changes to provide a clear duplicate-name error.
    perform pg_advisory_xact_lock(91422, 1);

    if exists (
        select 1
        from public.ttt_player_profiles
        where lower(btrim(display_name)) = lower(v_name)
          and user_id <> v_uid
    ) then
        raise exception 'This player name is already taken. Please choose another name.'
            using errcode = '23505';
    end if;

    insert into public.ttt_player_profiles(user_id, display_name, updated_at)
    values (v_uid, v_name, now())
    on conflict (user_id) do update
        set display_name = excluded.display_name,
            updated_at = now();

    return jsonb_build_object('display_name', v_name);
end;
$$;

revoke all on function public.ttt_set_display_name(text) from public, anon;
grant execute on function public.ttt_set_display_name(text) to authenticated;

commit;
