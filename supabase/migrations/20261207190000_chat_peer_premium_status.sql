create or replace function public.chat_get_user_profiles(p_user_ids uuid[])
returns jsonb
language sql
security definer
set search_path = pg_catalog, auth, public
as $$
    with requested as (
        select distinct unnest(coalesce(p_user_ids, '{}'::uuid[])) as user_id
    ),
    permitted as (
        select case when p.user_low = auth.uid() then p.user_high else p.user_low end as user_id
        from public.chat_direct_pairs p
        where auth.uid() in (p.user_low, p.user_high)

        union

        select other_member.user_id
        from public.chat_conversation_members mine
        join public.chat_conversation_members other_member
          on other_member.conversation_id = mine.conversation_id
        where mine.user_id = auth.uid()
          and other_member.user_id <> auth.uid()

        union

        select (linked.contact ->> 'user_id')::uuid
        from jsonb_array_elements(public.chat_get_linked_contacts()) as linked(contact)
        where nullif(linked.contact ->> 'user_id', '') is not null
    )
    select coalesce(jsonb_agg(jsonb_build_object(
        'user_id', u.id,
        'email', coalesce(u.email, ''),
        'name', coalesce(
            nullif(btrim(u.raw_user_meta_data ->> 'full_name'), ''),
            nullif(btrim(u.raw_user_meta_data ->> 'name'), ''),
            split_part(coalesce(u.email, ''), '@', 1)
        ),
        'avatar_url', coalesce(u.raw_user_meta_data ->> 'avatar_url', ''),
        'status', coalesce(u.raw_user_meta_data ->> 'chat_status', ''),
        'about', coalesce(u.raw_user_meta_data ->> 'chat_about', ''),
        'is_premium', exists (
            select 1
            from public.marketplace_purchases mp
            where mp.user_id = u.id
              and mp.entitlement_type = 'subscription'
              and mp.status in ('active', 'grace_period', 'canceled')
              and mp.expires_at > now()
        )
    ) order by lower(coalesce(u.email, ''))), '[]'::jsonb)
    from requested r
    join permitted p using (user_id)
    join auth.users u on u.id = r.user_id
    where r.user_id <> auth.uid();
$$;

revoke all on function public.chat_get_user_profiles(uuid[]) from public, anon;
grant execute on function public.chat_get_user_profiles(uuid[]) to authenticated;
