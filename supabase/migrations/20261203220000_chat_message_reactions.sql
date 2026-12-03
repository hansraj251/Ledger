-- Secure per-user message reactions for direct and group chats.
-- Apply this migration after the existing Chat migrations.

begin;

create table if not exists public.chat_message_reactions (
    id uuid primary key default gen_random_uuid(),
    conversation_id uuid not null references public.chat_conversations(id) on delete cascade,
    message_id uuid not null references public.chat_messages(id) on delete cascade,
    user_id uuid not null references auth.users(id) on delete cascade,
    emoji text not null check (emoji in ('👍','❤️','😂','😮','😢','🙏')),
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    constraint chat_message_reactions_one_per_user unique (message_id, user_id)
);

create index if not exists chat_message_reactions_conversation_message_idx
    on public.chat_message_reactions(conversation_id, message_id);

alter table public.chat_message_reactions enable row level security;
revoke all on public.chat_message_reactions from public, anon, authenticated;

create or replace function public.chat_can_receive_message_reaction(
    p_conversation_id uuid,
    p_message_id uuid
)
returns boolean
language sql
stable
security definer
set search_path = pg_catalog, auth, public
as $$
    select auth.uid() is not null and exists (
        select 1
        from public.chat_messages m
        where m.id = p_message_id
          and m.conversation_id = p_conversation_id
          and m.deleted_at is null
          and public.chat_can_read_message(m.conversation_id, m.created_at)
          and not exists (
              select 1 from public.chat_hidden_messages h
              where h.user_id = auth.uid() and h.message_id = m.id
          )
    );
$$;
revoke all on function public.chat_can_receive_message_reaction(uuid, uuid) from public, anon, authenticated;
grant execute on function public.chat_can_receive_message_reaction(uuid, uuid) to authenticated;

-- Realtime SELECT policy: only members who can currently read the underlying
-- message receive row-change events. RPCs remain the only write/read interface.
drop policy if exists chat_message_reactions_member_select on public.chat_message_reactions;
create policy chat_message_reactions_member_select
on public.chat_message_reactions
for select to authenticated
using (
    public.chat_can_receive_message_reaction(
        chat_message_reactions.conversation_id,
        chat_message_reactions.message_id
    )
);
grant select on public.chat_message_reactions to authenticated;


create or replace function public.chat_get_message_reactions(p_conversation_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
    v_me uuid := auth.uid();
    v_result jsonb;
begin
    if v_me is null then raise exception 'Authentication required'; end if;
    if not public.chat_can_read_message(p_conversation_id, now()) then
        raise exception 'Conversation access denied';
    end if;

    select coalesce(jsonb_agg(jsonb_build_object(
        'message_id', coalesce(m.client_message_id, m.id),
        'user_id', r.user_id,
        'emoji', r.emoji
    ) order by r.created_at, r.id), '[]'::jsonb)
      into v_result
      from public.chat_message_reactions r
      join public.chat_messages m
        on m.id = r.message_id
       and m.conversation_id = r.conversation_id
     where r.conversation_id = p_conversation_id
       and m.deleted_at is null
       and public.chat_can_read_message(m.conversation_id, m.created_at)
       and not exists (
           select 1 from public.chat_hidden_messages h
           where h.user_id = v_me and h.message_id = m.id
       );

    return v_result;
end;
$$;

create or replace function public.chat_toggle_message_reaction(
    p_conversation_id uuid,
    p_message_id uuid,
    p_emoji text
)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
    v_me uuid := auth.uid();
    v_message public.chat_messages%rowtype;
    v_existing_emoji text;
begin
    if v_me is null then raise exception 'Authentication required'; end if;
    if p_emoji not in ('👍','❤️','😂','😮','😢','🙏') then
        raise exception 'Unsupported reaction';
    end if;
    if not public.chat_can_read_message(p_conversation_id, now()) then
        raise exception 'Conversation access denied';
    end if;

    select * into v_message
      from public.chat_messages m
     where m.conversation_id = p_conversation_id
       and (m.id = p_message_id or m.client_message_id = p_message_id)
       and m.deleted_at is null
     limit 1
     for update;

    if v_message.id is null
       or not public.chat_can_receive_message_reaction(p_conversation_id, v_message.id) then
        raise exception 'Message is unavailable';
    end if;

    select emoji into v_existing_emoji
      from public.chat_message_reactions
     where message_id = v_message.id and user_id = v_me
     for update;

    if v_existing_emoji = p_emoji then
        delete from public.chat_message_reactions
         where message_id = v_message.id and user_id = v_me;
    else
        insert into public.chat_message_reactions(
            conversation_id, message_id, user_id, emoji
        )
        values (p_conversation_id, v_message.id, v_me, p_emoji)
        on conflict (message_id, user_id)
        do update set emoji = excluded.emoji, updated_at = now();
    end if;

    return true;
end;
$$;

revoke all on function public.chat_get_message_reactions(uuid) from public, anon, authenticated;
revoke all on function public.chat_toggle_message_reaction(uuid, uuid, text) from public, anon, authenticated;
grant execute on function public.chat_get_message_reactions(uuid) to authenticated;
grant execute on function public.chat_toggle_message_reaction(uuid, uuid, text) to authenticated;

do $$
begin
    if not exists (
        select 1
        from pg_publication_tables
        where pubname = 'supabase_realtime'
          and schemaname = 'public'
          and tablename = 'chat_message_reactions'
    ) then
        alter publication supabase_realtime add table public.chat_message_reactions;
    end if;
end;
$$;

commit;
