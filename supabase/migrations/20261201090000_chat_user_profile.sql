-- Chat public profile: profile fields are stored in auth metadata so existing
-- inbox/search/group-member RPCs immediately use the same display name.

create or replace function public.chat_get_my_profile()
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_user auth.users%rowtype;
begin
  if auth.uid() is null then raise exception 'Authentication required'; end if;
  select * into v_user from auth.users where id = auth.uid();
  if not found then raise exception 'User profile not found'; end if;
  return jsonb_build_object(
    'user_id', v_user.id,
    'email', coalesce(v_user.email, ''),
    'name', coalesce(nullif(btrim(v_user.raw_user_meta_data->>'full_name'), ''),
                     nullif(btrim(v_user.raw_user_meta_data->>'name'), ''),
                     split_part(coalesce(v_user.email, ''), '@', 1)),
    'avatar_url', coalesce(v_user.raw_user_meta_data->>'avatar_url', ''),
    'status', coalesce(v_user.raw_user_meta_data->>'chat_status', ''),
    'about', coalesce(v_user.raw_user_meta_data->>'chat_about', '')
  );
end;
$$;

create or replace function public.chat_update_my_profile(
  p_name text,
  p_status text default '',
  p_about text default '',
  p_avatar_url text default ''
)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_name text := btrim(coalesce(p_name, ''));
begin
  if auth.uid() is null then raise exception 'Authentication required'; end if;
  if length(v_name) < 2 or length(v_name) > 60 then
    raise exception 'Name must be between 2 and 60 characters';
  end if;
  if length(coalesce(p_status, '')) > 80 then raise exception 'Status is too long'; end if;
  if length(coalesce(p_about, '')) > 160 then raise exception 'About text is too long'; end if;
  if length(coalesce(p_avatar_url, '')) > 1000 then raise exception 'Profile photo URL is too long'; end if;

  update auth.users
  set raw_user_meta_data = coalesce(raw_user_meta_data, '{}'::jsonb) || jsonb_build_object(
    'full_name', v_name,
    'name', v_name,
    'chat_status', btrim(coalesce(p_status, '')),
    'chat_about', btrim(coalesce(p_about, '')),
    'avatar_url', btrim(coalesce(p_avatar_url, ''))
  ),
  updated_at = now()
  where id = auth.uid();
  return found;
end;
$$;

revoke all on function public.chat_get_my_profile() from public, anon;
revoke all on function public.chat_update_my_profile(text,text,text,text) from public, anon;
grant execute on function public.chat_get_my_profile() to authenticated;
grant execute on function public.chat_update_my_profile(text,text,text,text) to authenticated;

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('chat-avatars', 'chat-avatars', true, 8388608, array['image/jpeg','image/png','image/webp'])
on conflict (id) do update set public = true, file_size_limit = 8388608,
  allowed_mime_types = array['image/jpeg','image/png','image/webp'];

drop policy if exists chat_avatars_public_read on storage.objects;
create policy chat_avatars_public_read on storage.objects
for select to public using (bucket_id = 'chat-avatars');

drop policy if exists chat_avatars_owner_insert on storage.objects;
create policy chat_avatars_owner_insert on storage.objects
for insert to authenticated with check (
  bucket_id = 'chat-avatars' and (storage.foldername(name))[1] = auth.uid()::text
);

drop policy if exists chat_avatars_owner_update on storage.objects;
create policy chat_avatars_owner_update on storage.objects
for update to authenticated using (
  bucket_id = 'chat-avatars' and (storage.foldername(name))[1] = auth.uid()::text
) with check (
  bucket_id = 'chat-avatars' and (storage.foldername(name))[1] = auth.uid()::text
);

drop policy if exists chat_avatars_owner_delete on storage.objects;
create policy chat_avatars_owner_delete on storage.objects
for delete to authenticated using (
  bucket_id = 'chat-avatars' and (storage.foldername(name))[1] = auth.uid()::text
);
