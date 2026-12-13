-- Run once in Supabase SQL Editor.
create extension if not exists pgcrypto;

create table if not exists public.profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  username text not null unique,
  display_name text not null,
  avatar_url text,
  created_at timestamptz not null default now(),
  constraint username_format check (username ~ '^[a-zA-Z0-9_]{3,24}$')
);

create table if not exists public.chats (
  id uuid primary key default gen_random_uuid(),
  type text not null default 'direct' check (type in ('direct','group')),
  title text,
  created_by uuid not null references auth.users(id),
  created_at timestamptz not null default now()
);

create table if not exists public.chat_members (
  chat_id uuid not null references public.chats(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  role text not null default 'member',
  joined_at timestamptz not null default now(),
  primary key (chat_id,user_id)
);

create table if not exists public.messages (
  id uuid primary key default gen_random_uuid(),
  chat_id uuid not null references public.chats(id) on delete cascade,
  sender_id uuid not null references auth.users(id),
  content text not null default '',
  attachment_url text,
  attachment_type text,
  created_at timestamptz not null default now(),
  edited_at timestamptz
);

create index if not exists messages_chat_created_idx on public.messages(chat_id,created_at);

alter table public.profiles enable row level security;
alter table public.chats enable row level security;
alter table public.chat_members enable row level security;
alter table public.messages enable row level security;

drop policy if exists "profiles readable by authenticated" on public.profiles;
create policy "profiles readable by authenticated" on public.profiles
for select to authenticated using (true);

drop policy if exists "users insert own profile" on public.profiles;
create policy "users insert own profile" on public.profiles
for insert to authenticated with check (auth.uid() = id);

drop policy if exists "users update own profile" on public.profiles;
create policy "users update own profile" on public.profiles
for update to authenticated using (auth.uid() = id) with check (auth.uid() = id);

drop policy if exists "members read own memberships" on public.chat_members;
create policy "members read own memberships" on public.chat_members
for select to authenticated using (auth.uid() = user_id);

drop policy if exists "users create own membership" on public.chat_members;
create policy "users create own membership" on public.chat_members
for insert to authenticated with check (auth.uid() = user_id);

drop policy if exists "chat members can read chats" on public.chats;
create policy "chat members can read chats" on public.chats
for select to authenticated using (
  exists (select 1 from public.chat_members m where m.chat_id = chats.id and m.user_id = auth.uid())
);

drop policy if exists "authenticated create chats" on public.chats;
create policy "authenticated create chats" on public.chats
for insert to authenticated with check (auth.uid() = created_by);

drop policy if exists "members read messages" on public.messages;
create policy "members read messages" on public.messages
for select to authenticated using (
  exists (select 1 from public.chat_members m where m.chat_id = messages.chat_id and m.user_id = auth.uid())
);

drop policy if exists "members send messages" on public.messages;
create policy "members send messages" on public.messages
for insert to authenticated with check (
  auth.uid() = sender_id and
  exists (select 1 from public.chat_members m where m.chat_id = messages.chat_id and m.user_id = auth.uid())
);

-- Create a private Storage bucket named "nexus-media" in the Supabase dashboard.
-- Add authenticated-only storage policies before enabling uploads.


-- Explicit table privileges for the Supabase authenticated role.
-- RLS policies below still restrict each row to the signed-in user's permissions.
grant usage on schema public to authenticated;
grant select, insert, update on table public.profiles to authenticated;
grant select, insert on table public.chats to authenticated;
grant select, insert on table public.chat_members to authenticated;
grant select, insert on table public.messages to authenticated;

-- Safe RPC helpers for chat creation. These functions run with a restricted search_path.
create or replace function public.create_direct_chat(p_other_user_id uuid)
returns uuid
language plpgsql
security definer
set search_path = public, auth
as $$
declare
  v_chat_id uuid;
begin
  if auth.uid() is null then raise exception 'Authentication required'; end if;
  if p_other_user_id = auth.uid() then raise exception 'Cannot create a chat with yourself'; end if;
  if not exists (select 1 from public.profiles where id = p_other_user_id) then
    raise exception 'User not found';
  end if;
  insert into public.chats(type, created_by) values ('direct', auth.uid()) returning id into v_chat_id;
  insert into public.chat_members(chat_id, user_id, role)
  values (v_chat_id, auth.uid(), 'member'), (v_chat_id, p_other_user_id, 'member');
  return v_chat_id;
end;
$$;

create or replace function public.create_group_chat(p_title text, p_member_ids uuid[])
returns uuid
language plpgsql
security definer
set search_path = public, auth
as $$
declare
  v_chat_id uuid;
  v_member uuid;
begin
  if auth.uid() is null then raise exception 'Authentication required'; end if;
  if length(trim(coalesce(p_title, ''))) = 0 then raise exception 'Group title is required'; end if;
  insert into public.chats(type, title, created_by)
  values ('group', trim(p_title), auth.uid()) returning id into v_chat_id;
  insert into public.chat_members(chat_id, user_id, role)
  values (v_chat_id, auth.uid(), 'owner');
  foreach v_member in array coalesce(p_member_ids, '{}'::uuid[]) loop
    if v_member <> auth.uid() then
      insert into public.chat_members(chat_id, user_id, role)
      values (v_chat_id, v_member, 'member') on conflict do nothing;
    end if;
  end loop;
  return v_chat_id;
end;
$$;

revoke all on function public.create_direct_chat(uuid) from public;
revoke all on function public.create_group_chat(text, uuid[]) from public;
grant execute on function public.create_direct_chat(uuid) to authenticated;
grant execute on function public.create_group_chat(text, uuid[]) to authenticated;

-- Private media storage. Access is limited to authenticated chat members.
insert into storage.buckets (id, name, public)
values ('nexus-media', 'nexus-media', false)
on conflict (id) do update set public = false;

create or replace function public.nexus_is_chat_member(p_chat_id uuid)
returns boolean
language sql
stable
security definer
set search_path = public, auth
as $$
  select exists (
    select 1 from public.chat_members
    where chat_id = p_chat_id and user_id = auth.uid()
  );
$$;

revoke all on function public.nexus_is_chat_member(uuid) from public;
grant execute on function public.nexus_is_chat_member(uuid) to authenticated;

drop policy if exists "NEXUS media members read" on storage.objects;
create policy "NEXUS media members read" on storage.objects
for select to authenticated using (
  bucket_id = 'nexus-media'
  and public.nexus_is_chat_member(((storage.foldername(name))[1])::uuid)
);

drop policy if exists "NEXUS media chat members upload" on storage.objects;
create policy "NEXUS media chat members upload" on storage.objects
for insert to authenticated with check (
  bucket_id = 'nexus-media'
  and public.nexus_is_chat_member(((storage.foldername(name))[1])::uuid)
  and (storage.foldername(name))[2] = auth.uid()::text
);
