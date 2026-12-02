-- Chat presence and typing indicators.
-- Presence is app-wide (MainActivity foreground lifecycle), not Chat-screen scoped.
-- Client access is exclusively through SECURITY DEFINER RPCs.

create table if not exists public.chat_app_presence (
    user_id uuid primary key references auth.users(id) on delete cascade,
    is_online boolean not null default false,
    last_seen_at timestamptz not null default now()
);

create table if not exists public.chat_typing_states (
    conversation_id uuid not null references public.chat_conversations(id) on delete cascade,
    user_id uuid not null references auth.users(id) on delete cascade,
    updated_at timestamptz not null default now(),
    primary key (conversation_id, user_id)
);

create index if not exists chat_typing_states_recent_idx
    on public.chat_typing_states(conversation_id, updated_at desc);

alter table public.chat_app_presence enable row level security;
alter table public.chat_typing_states enable row level security;

revoke all on public.chat_app_presence, public.chat_typing_states
    from public, anon, authenticated;

create or replace function public.chat_set_app_presence(p_is_online boolean)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
    v_me uuid := auth.uid();
begin
    if v_me is null then raise exception 'Authentication required'; end if;

    insert into public.chat_app_presence(user_id, is_online, last_seen_at)
    values (v_me, coalesce(p_is_online, false), now())
    on conflict (user_id) do update
       set is_online = excluded.is_online,
           last_seen_at = now();

    return true;
end;
$$;

create or replace function public.chat_set_typing(p_conversation_id uuid, p_is_typing boolean)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
    v_me uuid := auth.uid();
begin
    if v_me is null then raise exception 'Authentication required'; end if;

    if not exists (
        select 1 from public.chat_conversation_members m
         where m.conversation_id = p_conversation_id
           and m.user_id = v_me
           and m.membership_status = 'accepted'
    ) then
        raise exception 'Accepted conversation membership required';
    end if;

    if coalesce(p_is_typing, false) then
        -- A block in either direction suppresses direct-chat typing.
        if exists (
            select 1
              from public.chat_conversations c
              join public.chat_conversation_members peer
                on peer.conversation_id = c.id
               and peer.user_id <> v_me
              join public.chat_user_blocks b
                on (b.blocker_id = v_me and b.blocked_id = peer.user_id)
                or (b.blocker_id = peer.user_id and b.blocked_id = v_me)
             where c.id = p_conversation_id
               and c.conversation_type = 'direct'
        ) then
            raise exception 'Messaging unavailable for this conversation';
        end if;

        insert into public.chat_typing_states(conversation_id, user_id, updated_at)
        values (p_conversation_id, v_me, now())
        on conflict (conversation_id, user_id) do update set updated_at = now();
    else
        -- Clearing one's own typing row remains allowed after a block.
        delete from public.chat_typing_states
         where conversation_id = p_conversation_id and user_id = v_me;
    end if;

    return true;
end;
$$;

create or replace function public.chat_get_conversation_status(p_conversation_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
    v_me uuid := auth.uid();
    v_members jsonb;
    v_typing jsonb;
begin
    if v_me is null then raise exception 'Authentication required'; end if;

    if not exists (
        select 1 from public.chat_conversation_members mine
         where mine.conversation_id = p_conversation_id
           and mine.user_id = v_me
           and mine.membership_status = 'accepted'
    ) then
        raise exception 'Accepted conversation membership required';
    end if;

    -- Do not disclose direct-chat presence if either party blocked the other.
    -- Group-chat visibility remains based on accepted membership as before.
    if exists (
        select 1
          from public.chat_conversations c
          join public.chat_conversation_members peer
            on peer.conversation_id = c.id
           and peer.user_id <> v_me
          join public.chat_user_blocks b
            on (b.blocker_id = v_me and b.blocked_id = peer.user_id)
            or (b.blocker_id = peer.user_id and b.blocked_id = v_me)
         where c.id = p_conversation_id
           and c.conversation_type = 'direct'
    ) then
        return jsonb_build_object('members', '[]'::jsonb, 'typing', '[]'::jsonb);
    end if;

    select coalesce(
        jsonb_agg(jsonb_build_object(
            'user_id', member_rows.user_id,
            'display_name', member_rows.display_name,
            'is_online', member_rows.is_online,
            'last_seen_at', member_rows.last_seen_at
        ) order by member_rows.display_name),
        '[]'::jsonb
    )
      into v_members
      from (
        select
            m.user_id,
            coalesce(
                nullif(btrim(u.raw_user_meta_data ->> 'full_name'), ''),
                nullif(btrim(u.raw_user_meta_data ->> 'name'), ''),
                nullif(split_part(coalesce(u.email, ''), '@', 1), ''),
                'Ledger user'
            ) as display_name,
            coalesce(p.is_online and p.last_seen_at >= now() - interval '60 seconds', false) as is_online,
            p.last_seen_at
          from public.chat_conversation_members m
          join auth.users u on u.id = m.user_id
          left join public.chat_app_presence p on p.user_id = m.user_id
         where m.conversation_id = p_conversation_id
           and m.membership_status = 'accepted'
           and m.user_id <> v_me
      ) as member_rows;

    select coalesce(
        jsonb_agg(jsonb_build_object(
            'user_id', typing_rows.user_id,
            'display_name', typing_rows.display_name
        ) order by typing_rows.display_name),
        '[]'::jsonb
    )
      into v_typing
      from (
        select
            t.user_id,
            coalesce(
                nullif(btrim(u.raw_user_meta_data ->> 'full_name'), ''),
                nullif(btrim(u.raw_user_meta_data ->> 'name'), ''),
                nullif(split_part(coalesce(u.email, ''), '@', 1), ''),
                'Ledger user'
            ) as display_name
          from public.chat_typing_states t
          join public.chat_conversation_members m
            on m.conversation_id = t.conversation_id
           and m.user_id = t.user_id
           and m.membership_status = 'accepted'
          join auth.users u on u.id = t.user_id
         where t.conversation_id = p_conversation_id
           and t.user_id <> v_me
           and t.updated_at >= now() - interval '10 seconds'
      ) as typing_rows;

    return jsonb_build_object('members', v_members, 'typing', v_typing);
end;
$$;

revoke all on function public.chat_set_app_presence(boolean) from public, anon, authenticated;
revoke all on function public.chat_set_typing(uuid, boolean) from public, anon, authenticated;
revoke all on function public.chat_get_conversation_status(uuid) from public, anon, authenticated;

grant execute on function public.chat_set_app_presence(boolean) to authenticated;
grant execute on function public.chat_set_typing(uuid, boolean) to authenticated;
grant execute on function public.chat_get_conversation_status(uuid) to authenticated;
