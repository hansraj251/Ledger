-- Private PDF attachments for Ledger Chat.
-- Apply after 20261201130000_chat_profile_avatars_and_delete_chat.sql.

alter table public.chat_messages
  add column if not exists attachment_path text,
  add column if not exists attachment_name text,
  add column if not exists attachment_size bigint;

alter table public.chat_messages
  drop constraint if exists chat_messages_attachment_metadata_check;

alter table public.chat_messages
  add constraint chat_messages_attachment_metadata_check
  check (
    (attachment_path is null and attachment_name is null and attachment_size is null)
    or
    (attachment_path is not null and attachment_name is not null
      and attachment_size between 1 and 15728640)
  );

create index if not exists chat_messages_attachment_path_idx
  on public.chat_messages(attachment_path) where attachment_path is not null;

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('chat-attachments', 'chat-attachments', false, 15728640, array['application/pdf'])
on conflict (id) do update
set public = false,
    file_size_limit = 15728640,
    allowed_mime_types = array['application/pdf'];

drop policy if exists chat_attachments_upload on storage.objects;
create policy chat_attachments_upload
on storage.objects
for insert
to authenticated
with check (
  bucket_id = 'chat-attachments'
  and split_part(name, '/', 2) = auth.uid()::text
  and split_part(name, '/', 1) ~ '^[0-9a-f-]{36}$'
  and name ~ '^[0-9a-f-]{36}/[0-9a-f-]{36}/[0-9a-f-]+[.]pdf$'
  and exists (
    select 1
    from public.chat_conversation_members m
    where m.conversation_id = split_part(name, '/', 1)::uuid
      and m.user_id = auth.uid()
      and m.membership_status = 'accepted'
  )
);

drop policy if exists chat_attachments_delete_own_unattached on storage.objects;
create policy chat_attachments_delete_own_unattached
on storage.objects
for delete
to authenticated
using (
  bucket_id = 'chat-attachments'
  and split_part(name, '/', 2) = auth.uid()::text
  and not exists (
    select 1 from public.chat_messages m
    where m.attachment_path = storage.objects.name
  )
);

drop policy if exists chat_attachments_read on storage.objects;
create policy chat_attachments_read
on storage.objects
for select
to authenticated
using (
  bucket_id = 'chat-attachments'
  and (
    exists (
      select 1
      from public.chat_messages m
      where m.attachment_path = storage.objects.name
        and m.conversation_id::text = split_part(storage.objects.name, '/', 1)
        and public.chat_can_read_message(m.conversation_id, m.created_at)
    )
    or (
      split_part(name, '/', 2) = auth.uid()::text
      and not exists (
        select 1 from public.chat_messages m
        where m.attachment_path = storage.objects.name
      )
    )
  )
);

create or replace function public.chat_send_attachment(
  p_conversation_id uuid,
  p_body text,
  p_attachment_path text,
  p_attachment_name text,
  p_attachment_size bigint
)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_type text;
  v_status text;
  v_peer uuid;
  v_peer_status text;
  v_low uuid;
  v_high uuid;
begin
  if v_me is null then
    raise exception 'Authentication required';
  end if;
  if length(btrim(coalesce(p_body, ''))) not between 1 and 4000 then
    raise exception 'Message must be 1-4000 characters';
  end if;
  if p_attachment_size is null or p_attachment_size < 1 or p_attachment_size > 15728640 then
    raise exception 'PDF attachment must be between 1 byte and 15 MB';
  end if;
  if coalesce(p_attachment_name, '') = '' or length(p_attachment_name) > 180 then
    raise exception 'Invalid attachment file name';
  end if;
  if p_attachment_path !~ ('^' || p_conversation_id::text || '/' || v_me::text || '/[0-9a-f-]+[.]pdf$') then
    raise exception 'Invalid attachment storage path';
  end if;
  if not exists (
    select 1 from storage.objects
    where bucket_id = 'chat-attachments' and name = p_attachment_path
  ) then
    raise exception 'PDF attachment upload was not found';
  end if;

  select c.conversation_type
    into v_type
  from public.chat_conversations c
  join public.chat_conversation_members m
    on m.conversation_id = c.id and m.user_id = v_me
  where c.id = p_conversation_id;

  if v_type is null then
    raise exception 'Conversation access denied';
  end if;

  if v_type = 'direct' then
    select user_id into v_peer
    from public.chat_conversation_members
    where conversation_id = p_conversation_id
      and user_id <> v_me
    limit 1;

    if v_peer is null then
      raise exception 'Conversation membership is inconsistent';
    end if;

    v_low := least(v_me, v_peer);
    v_high := greatest(v_me, v_peer);
    perform pg_advisory_xact_lock(
      hashtextextended(v_low::text || ':' || v_high::text, 0)
    );

    perform 1
    from public.chat_conversation_members
    where conversation_id = p_conversation_id
      and user_id in (v_me, v_peer)
    order by user_id
    for update;

    select membership_status into v_status
    from public.chat_conversation_members
    where conversation_id = p_conversation_id and user_id = v_me;

    select membership_status into v_peer_status
    from public.chat_conversation_members
    where conversation_id = p_conversation_id and user_id = v_peer;

    if v_status is distinct from 'accepted' then
      raise exception 'Your direct chat membership is not active';
    end if;
    if v_peer_status is null or v_peer_status = 'declined' then
      raise exception 'The recipient is unavailable for messaging';
    end if;
    if exists (
      select 1 from public.chat_user_blocks b
      where (b.blocker_id = v_me and b.blocked_id = v_peer)
         or (b.blocker_id = v_peer and b.blocked_id = v_me)
    ) then
      raise exception 'Messaging is unavailable for this conversation';
    end if;

    -- Direct chats are mutual immediately; no recipient Accept step is needed.
    if v_peer_status = 'pending' then
      update public.chat_conversation_members
      set membership_status = 'accepted',
          joined_at = now(),
          last_read_at = null,
          decline_reason = null,
          declined_by = null
      where conversation_id = p_conversation_id and user_id = v_peer;
    end if;

    -- If the recipient previously hid this direct chat, a fresh incoming message
    -- makes it visible again without requiring them to add the sender as a contact.
    delete from public.chat_hidden_conversations
    where user_id = v_peer and conversation_id = p_conversation_id;
  else
    select membership_status into v_status
    from public.chat_conversation_members
    where conversation_id = p_conversation_id and user_id = v_me
    for update;

    if v_status is distinct from 'accepted' then
      raise exception 'Accept the group invitation before sending messages';
    end if;
  end if;

  insert into public.chat_messages(
    conversation_id, sender_id, body,
    attachment_path, attachment_name, attachment_size
  )
  values (
    p_conversation_id, v_me, btrim(p_body),
    p_attachment_path, p_attachment_name, p_attachment_size
  );

  update public.chat_conversations
  set updated_at = now()
  where id = p_conversation_id;

  return jsonb_build_object('sent', true);
end;
$$;

revoke all on function public.chat_send_attachment(uuid, text, text, text, bigint)
from public, anon;
grant execute on function public.chat_send_attachment(uuid, text, text, text, bigint)
to authenticated;

create or replace function public.chat_get_messages(p_conversation_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_status text;
  v_type text;
  v_peer uuid;
  v_low uuid;
  v_high uuid;
  v_joined_at timestamptz;
  v_cleared_at timestamptz;
  v_result jsonb;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  select c.conversation_type, m.joined_at
    into v_type, v_joined_at
  from public.chat_conversations c
  join public.chat_conversation_members m
    on m.conversation_id = c.id and m.user_id = v_me
  where c.id = p_conversation_id;
  if v_type is null then raise exception 'Conversation access denied'; end if;

  if v_type = 'direct' then
    select user_id into v_peer from public.chat_conversation_members
    where conversation_id = p_conversation_id and user_id <> v_me limit 1;
    if v_peer is null then raise exception 'Conversation membership is inconsistent'; end if;
    v_low := least(v_me, v_peer); v_high := greatest(v_me, v_peer);
    perform pg_advisory_xact_lock(hashtextextended(v_low::text || ':' || v_high::text, 0));
  end if;

  select membership_status into v_status
  from public.chat_conversation_members
  where conversation_id = p_conversation_id and user_id = v_me for update;
  select cleared_at into v_cleared_at
  from public.chat_cleared_conversations
  where user_id = v_me and conversation_id = p_conversation_id;

  if v_status = 'accepted' then
    update public.chat_conversation_members set last_read_at = now()
    where conversation_id = p_conversation_id and user_id = v_me;
    select coalesce(jsonb_agg(jsonb_build_object(
      'id', recent.id, 'sender_id', recent.sender_id,
      'body', recent.body, 'created_at', recent.created_at,
      'attachment_path', recent.attachment_path,
      'attachment_name', recent.attachment_name,
      'attachment_size', recent.attachment_size
    ) order by recent.created_at, recent.id), '[]'::jsonb)
    into v_result
    from (
      select * from public.chat_messages
      where conversation_id = p_conversation_id
        and (v_type <> 'group' or created_at >= coalesce(v_joined_at, '-infinity'::timestamptz))
        and created_at > coalesce(v_cleared_at, '-infinity'::timestamptz)
      order by created_at desc, id desc limit 500
    ) recent;
    return v_result;
  elsif v_status = 'pending' and v_type = 'direct' then
    select coalesce(jsonb_agg(jsonb_build_object(
      'id', first_message.id, 'sender_id', first_message.sender_id,
      'body', first_message.body, 'created_at', first_message.created_at,
      'attachment_path', first_message.attachment_path,
      'attachment_name', first_message.attachment_name,
      'attachment_size', first_message.attachment_size
    )), '[]'::jsonb)
    into v_result
    from (
      select id, sender_id, body, created_at, attachment_path, attachment_name, attachment_size from public.chat_messages
      where conversation_id = p_conversation_id and sender_id <> v_me
        and created_at >= greatest(coalesce(v_joined_at, '-infinity'::timestamptz), coalesce(v_cleared_at, '-infinity'::timestamptz))
      order by created_at, id limit 1
    ) first_message;
    return v_result;
  end if;
  raise exception 'Accept the group invitation before viewing messages';
end;
$$;

revoke all on function public.chat_get_messages(uuid) from public, anon;
grant execute on function public.chat_get_messages(uuid) to authenticated;
