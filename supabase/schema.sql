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
