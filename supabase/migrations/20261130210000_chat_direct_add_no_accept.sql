-- Direct Add People now creates a mutual direct conversation immediately.
-- Group invitations remain pending and continue to use chat_accept_request.
create or replace function public.chat_open_direct(p_user_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_low uuid;
  v_high uuid;
  v_conversation uuid;
  v_my_status text;
  v_peer_status text;
  v_my_reason text;
  v_peer_reason text;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if p_user_id is null or p_user_id = v_me
     or not exists(select 1 from auth.users where id = p_user_id) then
    raise exception 'User not found';
  end if;

  v_low := least(v_me,p_user_id);
  v_high := greatest(v_me,p_user_id);
  perform pg_advisory_xact_lock(hashtextextended(v_low::text || ':' || v_high::text,0));

  if exists (
    select 1 from public.chat_user_blocks b
    where (b.blocker_id = v_me and b.blocked_id = p_user_id)
       or (b.blocker_id = p_user_id and b.blocked_id = v_me)
  ) then
    raise exception 'This user is unavailable for chat';
  end if;

  select conversation_id into v_conversation
  from public.chat_direct_pairs
  where user_low = v_low and user_high = v_high;

  if v_conversation is null then
    perform public.chat_consume_action_limit('direct_request',20,600);
    insert into public.chat_conversations(conversation_type,created_by)
      values('direct',v_me) returning id into v_conversation;
    insert into public.chat_direct_pairs(user_low,user_high,conversation_id)
      values(v_low,v_high,v_conversation);
    insert into public.chat_conversation_members(
      conversation_id,user_id,membership_status,category,decline_reason,declined_by
    )
    values
      (v_conversation,v_me,'accepted','personal',null,null),
      (v_conversation,p_user_id,'accepted','personal',null,null);
  else
    perform 1
    from public.chat_conversation_members
    where conversation_id = v_conversation
      and user_id in (v_me,p_user_id)
    order by user_id
    for update;

    select membership_status,decline_reason
      into v_my_status,v_my_reason
    from public.chat_conversation_members
    where conversation_id = v_conversation and user_id = v_me;

    select membership_status,decline_reason
      into v_peer_status,v_peer_reason
    from public.chat_conversation_members
    where conversation_id = v_conversation and user_id = p_user_id;

    if v_my_status is null or v_peer_status is null then
      raise exception 'Conversation membership is inconsistent';
    elsif v_peer_status = 'declined'
          and v_peer_reason = 'user_declined' then
      -- Respect an explicit refusal by the other account.
      raise exception 'The other user declined the previous request';
    elsif v_my_status = 'declined'
          and v_my_reason = 'user_declined' then
      -- The current user previously declined; initiating Add People again
      -- is an explicit choice to connect, so both sides become accepted.
      perform public.chat_consume_action_limit('direct_request',20,600);
      update public.chat_conversation_members
        set membership_status = 'accepted', joined_at = now(),
            last_read_at = null, decline_reason = null, declined_by = null
        where conversation_id = v_conversation
          and user_id in (v_me,p_user_id);
      update public.chat_conversations set updated_at = now()
        where id = v_conversation;
    elsif v_my_status = 'declined' or v_peer_status = 'declined' then
      -- A block-generated decline can be reopened after the block is removed.
      if coalesce(v_my_reason,'') = 'blocked'
         or coalesce(v_peer_reason,'') = 'blocked' then
        perform public.chat_consume_action_limit('direct_request',20,600);
        update public.chat_conversation_members
          set membership_status = 'accepted', joined_at = now(),
              last_read_at = null, decline_reason = null, declined_by = null
          where conversation_id = v_conversation
            and user_id in (v_me,p_user_id);
        update public.chat_conversations set updated_at = now()
          where id = v_conversation;
      else
        raise exception 'This request cannot be reopened';
      end if;
    elsif v_my_status = 'pending' or v_peer_status = 'pending' then
      -- Legacy direct requests are upgraded when a user explicitly adds the
      -- same account from Add People. No recipient-side Accept is required.
      perform public.chat_consume_action_limit('direct_request',20,600);
      update public.chat_conversation_members
        set membership_status = 'accepted', joined_at = now(),
            last_read_at = null, decline_reason = null, declined_by = null
        where conversation_id = v_conversation
          and user_id in (v_me,p_user_id);
      update public.chat_conversations set updated_at = now()
        where id = v_conversation;
    elsif v_my_status <> 'accepted' or v_peer_status <> 'accepted' then
      raise exception 'Conversation membership is inconsistent';
    end if;
  end if;

  return jsonb_build_object('conversation_id',v_conversation);
end;
$$;
