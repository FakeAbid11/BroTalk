create extension if not exists pgcrypto with schema extensions;
create schema if not exists private;
revoke all on schema private from public, anon, authenticated;

create table public.profiles (
 id uuid primary key references auth.users on delete cascade,
 username text not null check (username ~ '^[A-Za-z][A-Za-z0-9_]{2,23}$'),
 normalized text generated always as (lower(username)) stored unique,
 disabled boolean not null default false,
 sessions_valid_after bigint not null default 0,
 last_seen timestamptz, typing_peer uuid, typing_at timestamptz,
 created_at timestamptz not null default now()
);
create table private.owner (singleton boolean primary key default true check(singleton), user_id uuid unique references public.profiles);
create table private.invites (hash text primary key, expires_at timestamptz not null, claimed_by uuid, reserved_username text unique, reserved_at timestamptz, revoked boolean not null default false);
create table private.registrations (username text primary key, invitation_hash text unique not null references private.invites(hash), created_at timestamptz default now());
create table private.resets (hash text primary key, user_id uuid not null references public.profiles on delete cascade, expires_at timestamptz not null, used boolean default false);
create table private.rate_limits (key text primary key, window_start timestamptz not null, hits int not null);
create table private.audit (id bigint generated always as identity primary key, actor uuid, action text not null, target uuid, created_at timestamptz default now());
create table private.devices (user_id uuid references public.profiles on delete cascade, token text primary key, updated_at timestamptz default now());
create table public.friendships (
 id uuid primary key default extensions.gen_random_uuid(), requester uuid not null references public.profiles, recipient uuid not null references public.profiles,
 status text not null default 'pending' check(status in ('pending','accepted')), created_at timestamptz default now(), check(requester <> recipient)
);
create unique index unique_friend_pair on public.friendships(least(requester,recipient),greatest(requester,recipient));
create table public.blocks (blocker uuid references public.profiles, blocked uuid references public.profiles, primary key(blocker,blocked), check(blocker <> blocked));
create table public.messages (
 id uuid primary key, sender uuid not null references public.profiles, recipient uuid not null references public.profiles,
 body text not null check(char_length(body) between 1 and 4000), created_at timestamptz not null default now(), check(sender <> recipient)
);
create index messages_pair on public.messages(least(sender,recipient),greatest(sender,recipient),created_at desc,id desc);
create table public.reads (user_id uuid references public.profiles, peer_id uuid references public.profiles, read_at timestamptz not null default now(), primary key(user_id,peer_id));
create table public.calls (
 id uuid primary key default extensions.gen_random_uuid(), caller uuid not null references public.profiles, callee uuid not null references public.profiles,
 kind text not null check(kind in ('voice','video')), status text not null default 'ringing' check(status in ('ringing','active','ended','declined','missed')),
 transport text not null default 'direct' check(transport in ('direct','livekit')), created_at timestamptz not null default now(), updated_at timestamptz not null default now(), caller_ping timestamptz not null default now(), callee_ping timestamptz not null default now(), caller_sharing boolean not null default false, callee_sharing boolean not null default false, check(caller <> callee)
);
create index calls_parties on public.calls(caller,callee,created_at desc);
create table public.signals (id bigint generated always as identity primary key, call_id uuid not null references public.calls on delete cascade, sender uuid not null references public.profiles, payload jsonb not null, created_at timestamptz not null default now());
create index signals_call on public.signals(call_id,id);

create function private.active(p_id uuid) returns boolean language sql stable security definer set search_path='' as $$ select exists(select 1 from public.profiles where id=p_id and not disabled) $$;
create function private.friends(a uuid,b uuid) returns boolean language sql stable security definer set search_path='' as $$
 select private.active(a) and private.active(b) and exists(select 1 from public.friendships where least(requester,recipient)=least(a,b) and greatest(requester,recipient)=greatest(a,b) and status='accepted') and not exists(select 1 from public.blocks where (blocker=a and blocked=b) or (blocker=b and blocked=a))
$$;
create function public.visible_profile(p_id uuid) returns boolean language sql stable security definer set search_path='' as $$ select private.active(auth.uid()) and (p_id=auth.uid() or exists(select 1 from public.friendships where (requester=auth.uid() and recipient=p_id) or (recipient=auth.uid() and requester=p_id))) $$;
revoke all on function public.visible_profile(uuid) from public,anon;
grant execute on function public.visible_profile(uuid) to authenticated;
create function public.account_active() returns boolean language sql stable security definer set search_path='' as $$ select private.active(auth.uid()) and exists(select 1 from public.profiles where id=auth.uid() and sessions_valid_after<=coalesce((auth.jwt()->>'iat')::bigint,0)) $$;
revoke all on function public.account_active() from public,anon;
grant execute on function public.account_active() to authenticated;

alter table public.profiles enable row level security;
alter table public.friendships enable row level security;
alter table public.blocks enable row level security;
alter table public.messages enable row level security;
alter table public.reads enable row level security;
alter table public.calls enable row level security;
alter table public.signals enable row level security;
revoke all on public.profiles, public.friendships, public.blocks, public.messages, public.reads, public.calls, public.signals from anon,authenticated;
grant select on public.profiles, public.friendships, public.blocks, public.messages, public.reads, public.calls, public.signals to authenticated;
create policy profiles_read on public.profiles for select to authenticated using(public.account_active() and public.visible_profile(id));
create policy friendships_read on public.friendships for select to authenticated using(public.account_active() and auth.uid() in (requester,recipient));
create policy blocks_read on public.blocks for select to authenticated using(public.account_active() and blocker=auth.uid());
create policy messages_read on public.messages for select to authenticated using(public.account_active() and auth.uid() in (sender,recipient));
create policy reads_read on public.reads for select to authenticated using(public.account_active() and user_id=auth.uid());
create policy calls_read on public.calls for select to authenticated using(public.account_active() and auth.uid() in (caller,callee));
create policy signals_read on public.signals for select to authenticated using(public.account_active() and exists(select 1 from public.calls c where c.id=call_id and auth.uid() in (c.caller,c.callee) and c.status='active'));
alter publication supabase_realtime add table public.messages, public.friendships, public.calls, public.signals, public.profiles, public.blocks;

create function public.rate_limit(p_key text, p_limit int, p_seconds int) returns boolean language plpgsql security definer set search_path='' as $$
declare h int;
begin
 insert into private.rate_limits values(p_key,now(),1) on conflict(key) do update set
 hits=case when private.rate_limits.window_start < now()-make_interval(secs=>p_seconds) then 1 else private.rate_limits.hits+1 end,
 window_start=case when private.rate_limits.window_start < now()-make_interval(secs=>p_seconds) then now() else private.rate_limits.window_start end returning hits into h;
 delete from private.rate_limits where window_start < now()-interval '1 day';
 return h<=p_limit;
end $$;

create function public.reserve_registration(p_username text,p_hash text,p_bootstrap boolean default false) returns void language plpgsql security definer set search_path='' as $$
begin
 perform pg_advisory_xact_lock(hashtext('brotalk-registration'));
 if p_username !~ '^[A-Za-z][A-Za-z0-9_]{2,23}$' then raise exception 'Use 3–24 letters, numbers, or underscores; start with a letter'; end if;
 if exists(select 1 from public.profiles where normalized=lower(p_username)) or exists(select 1 from private.registrations where username=lower(p_username)) then raise exception 'Username unavailable'; end if;
 if p_bootstrap then
  if lower(p_username)<>'fakeabid' or exists(select 1 from private.owner) then raise exception 'Owner setup unavailable'; end if;
   insert into private.invites(hash,expires_at) values(p_hash,now()+interval '15 minutes') on conflict(hash) do update set expires_at=excluded.expires_at;
 elsif lower(p_username)='fakeabid' then raise exception 'Username reserved';
 end if;
 update private.invites set reserved_username=lower(p_username),reserved_at=now() where hash=p_hash and not revoked and expires_at>now() and claimed_by is null and reserved_username is null;
 if not found then raise exception 'Invitation invalid, expired, or already used'; end if;
 insert into private.registrations(username,invitation_hash) values(lower(p_username),p_hash);
end $$;
create function public.finish_registration(p_username text,p_user uuid,p_bootstrap boolean default false) returns void language plpgsql security definer set search_path='' as $$
begin
 perform 1 from private.registrations where username=lower(p_username) for update;
 if not found then raise exception 'Registration reservation missing'; end if;
 insert into public.profiles(id,username) values(p_user,p_username);
 update private.invites set claimed_by=p_user where reserved_username=lower(p_username);
 delete from private.registrations where username=lower(p_username);
 if p_bootstrap then insert into private.owner(user_id) values(p_user); end if;
end $$;
create function public.cancel_registration(p_username text) returns void language plpgsql security definer set search_path='' as $$ begin
 delete from private.registrations where username=lower(p_username);
 update private.invites set reserved_username=null,reserved_at=null where reserved_username=lower(p_username) and claimed_by is null;
end $$;

create function public.command(p_actor uuid,p_action text,p_body jsonb default '{}') returns jsonb language plpgsql security definer set search_path='' as $$
declare peer uuid; item uuid; result jsonb; c public.calls; owner_flag boolean; tok text; h text;
begin
 if not private.active(p_actor) then raise exception 'Account unavailable'; end if;
 select exists(select 1 from private.owner where user_id=p_actor) into owner_flag;
 if p_body ? 'peer' then peer=(p_body->>'peer')::uuid; end if;
 if p_body ? 'id' then item=(p_body->>'id')::uuid; end if;
 if p_action='snapshot' then
  update public.calls set status='missed',updated_at=now() where status='ringing' and created_at<now()-interval '45 seconds' and p_actor in (caller,callee);
  update public.calls set status='ended',updated_at=now() where status='active' and least(caller_ping,callee_ping)<now()-interval '2 minutes' and p_actor in (caller,callee);
  return jsonb_build_object(
   'me',(select to_jsonb(p)||jsonb_build_object('owner',owner_flag) from public.profiles p where id=p_actor),
   'people',coalesce((select jsonb_agg(to_jsonb(p)) from public.profiles p where p.id in (select case when requester=p_actor then recipient else requester end from public.friendships where p_actor in(requester,recipient))), '[]'::jsonb),
   'friends',coalesce((select jsonb_agg(to_jsonb(f)) from public.friendships f where p_actor in(requester,recipient)),'[]'::jsonb),
   'blocks',coalesce((select jsonb_agg(blocked) from public.blocks where blocker=p_actor),'[]'::jsonb),
   'unread',coalesce((select jsonb_object_agg(sender,n) from (select m.sender,count(*) n from public.messages m left join public.reads r on r.user_id=p_actor and r.peer_id=m.sender where m.recipient=p_actor and m.created_at>coalesce(r.read_at,'epoch') group by m.sender) u),'{}'::jsonb),
   'calls',coalesce((select jsonb_agg(to_jsonb(t)) from (select * from public.calls where p_actor in(caller,callee) order by created_at desc limit 20)t),'[]'::jsonb));
 elsif p_action='presence' then update public.profiles set last_seen=now() where id=p_actor; return '{}';
 elsif p_action='typing' then if private.friends(p_actor,peer) then update public.profiles set typing_peer=peer,typing_at=now() where id=p_actor; end if; return '{}';
 elsif p_action='lookup' then
  return coalesce((select jsonb_build_object('id',id,'username',username) from public.profiles where normalized=lower(trim(p_body->>'username')) and not disabled and id<>p_actor),'null'::jsonb);
 elsif p_action='request' then
  if peer=p_actor or not private.active(peer) or exists(select 1 from public.blocks where (blocker=p_actor and blocked=peer) or(blocker=peer and blocked=p_actor)) then raise exception 'Cannot add this user'; end if;
  insert into public.friendships(requester,recipient) values(p_actor,peer) on conflict do nothing; return '{}';
 elsif p_action='accept' then
  select requester into peer from public.friendships where id=item and recipient=p_actor and status='pending';
  if peer is null or not private.active(peer) or exists(select 1 from public.blocks where(blocker=p_actor and blocked=peer)or(blocker=peer and blocked=p_actor)) then raise exception 'Request unavailable'; end if;
  update public.friendships set status='accepted' where id=item; return '{}';
  elsif p_action='remove' then
   delete from public.friendships where id=item and p_actor in(requester,recipient) returning case when requester=p_actor then recipient else requester end into peer;
   update public.calls set status='ended',updated_at=now() where p_actor in(caller,callee) and peer in(caller,callee) and status in('ringing','active'); return '{}';
 elsif p_action='block' then
  if peer=p_actor or peer is null then raise exception 'Invalid user'; end if;
  insert into public.blocks values(p_actor,peer) on conflict do nothing;
  delete from public.friendships where least(requester,recipient)=least(p_actor,peer) and greatest(requester,recipient)=greatest(p_actor,peer);
  update public.calls set status='ended',updated_at=now() where p_actor in(caller,callee) and peer in(caller,callee) and status in('ringing','active'); return '{}';
 elsif p_action='unblock' then delete from public.blocks where blocker=p_actor and blocked=peer; return '{}';
 elsif p_action='messages' then
  return coalesce((select jsonb_agg(to_jsonb(t) order by created_at,id) from (select * from public.messages where ((sender=p_actor and recipient=peer)or(sender=peer and recipient=p_actor)) and (not(p_body?'before') or (created_at,id)<((p_body->>'before')::timestamptz,(p_body->>'before_id')::uuid)) order by created_at desc,id desc limit 50)t),'[]'::jsonb);
 elsif p_action='send' then
  if not private.friends(p_actor,peer) then raise exception 'Add this person as a friend before messaging'; end if;
  if trim(coalesce(p_body->>'body',''))='' then raise exception 'Message is empty'; end if;
  insert into public.messages(id,sender,recipient,body) values(item,p_actor,peer,p_body->>'body') on conflict(id) do nothing;
  select to_jsonb(m) into result from public.messages m where id=item and sender=p_actor and recipient=peer;
  if result is null then raise exception 'Invalid message ID'; end if; return result;
 elsif p_action='read' then insert into public.reads values(p_actor,peer,now()) on conflict(user_id,peer_id) do update set read_at=now(); return '{}';
 elsif p_action='call_start' then
  perform pg_advisory_xact_lock(hashtext('brotalk-calls'));
  if not private.friends(p_actor,peer) then raise exception 'Call unavailable'; end if;
  update public.calls set status=case when status='ringing' then 'missed' else 'ended' end,updated_at=now() where (status='ringing' and created_at<now()-interval '45 seconds')or(status='active' and least(caller_ping,callee_ping)<now()-interval '2 minutes');
  if exists(select 1 from public.calls where status in('ringing','active') and (p_actor in(caller,callee) or peer in(caller,callee))) then raise exception 'One of you is already in a call'; end if;
  insert into public.calls(caller,callee,kind) values(p_actor,peer,p_body->>'kind') returning * into c; return to_jsonb(c);
 elsif p_action like 'call_%' or p_action in('signal','signals') then
  select * into c from public.calls where id=item and p_actor in(caller,callee) for update;
  if c.id is null then raise exception 'Call unavailable'; end if;
  peer=case when c.caller=p_actor then c.callee else c.caller end;
  if p_action='call_end' then update public.calls set status='ended',updated_at=now() where id=item and status in('active','ringing'); return to_jsonb(c);
  elsif p_action='call_decline' then update public.calls set status='declined',updated_at=now() where id=item and callee=p_actor and status='ringing'; return '{}'; end if;
  if not private.friends(p_actor,peer) then raise exception 'Call unavailable'; end if;
  if p_action='call_accept' then
   if c.callee<>p_actor or c.status<>'ringing' or c.created_at<now()-interval '45 seconds' then raise exception 'Call expired'; end if;
   update public.calls set status='active',updated_at=now(),caller_ping=now(),callee_ping=now() where id=item returning * into c; return to_jsonb(c);
  end if;
  if p_action='call_heartbeat' then
   if c.status='active' and least(c.caller_ping,c.callee_ping)<now()-interval '2 minutes' then update public.calls set status='ended',updated_at=now() where id=item returning * into c;
   elsif c.status='active' then update public.calls set caller_ping=case when caller=p_actor then now() else caller_ping end,callee_ping=case when callee=p_actor then now() else callee_ping end where id=item returning * into c; end if;
   return to_jsonb(c);
  end if;
  if c.status<>'active' then raise exception 'Call has ended'; end if;
  if p_action='call_fallback' then update public.calls set transport='livekit',updated_at=now() where id=item returning * into c; return to_jsonb(c);
  elsif p_action='call_token' then return to_jsonb(c);
  elsif p_action='call_media' then update public.calls set caller_sharing=case when caller=p_actor then coalesce((p_body->>'sharing')::boolean,false) else caller_sharing end,callee_sharing=case when callee=p_actor then coalesce((p_body->>'sharing')::boolean,false) else callee_sharing end where id=item returning * into c; return to_jsonb(c);
  elsif p_action='signal' then
   if c.transport<>'direct' or octet_length((p_body->'payload')::text)>65536 then raise exception 'Invalid signal'; end if;
   insert into public.signals(call_id,sender,payload) values(item,p_actor,p_body->'payload'); return '{}';
  elsif p_action='signals' then return coalesce((select jsonb_agg(to_jsonb(s) order by s.id) from public.signals s where call_id=item and sender<>p_actor and s.id>coalesce((p_body->>'after')::bigint,0)),'[]'::jsonb); end if;
 elsif p_action='device' then
  tok=p_body->>'token'; if length(tok) not between 10 and 4096 then raise exception 'Invalid device'; end if;
  insert into private.devices(user_id,token) values(p_actor,tok) on conflict(token) do update set user_id=p_actor,updated_at=now(); return '{}';
 elsif p_action='device_remove' then delete from private.devices where user_id=p_actor and token=p_body->>'token'; return '{}';
 elsif p_action like 'owner_%' then
  if not owner_flag then raise exception 'Owner access required'; end if;
  if p_action='owner_users' then return coalesce((select jsonb_agg(to_jsonb(p)) from public.profiles p),'[]'::jsonb);
  elsif p_action='owner_invites' then return coalesce((select jsonb_agg(jsonb_build_object('id',hash,'expires_at',expires_at,'used',claimed_by is not null,'revoked',revoked,'reserved',reserved_username is not null)) from private.invites),'[]'::jsonb);
  elsif p_action='owner_invite' then
   tok=encode(extensions.gen_random_bytes(18),'hex'); h=encode(extensions.digest(tok,'sha256'),'hex');
   insert into private.invites(hash,expires_at) values(h,now()+interval '7 days');
   insert into private.audit(actor,action) values(p_actor,p_action); return jsonb_build_object('code',tok);
  elsif p_action='owner_revoke' then update private.invites set revoked=true where hash=p_body->>'hash'; return '{}';
  elsif p_action='owner_disable' then
   if peer=p_actor then raise exception 'Cannot disable the owner'; end if;
    update public.profiles set disabled=(p_body->>'disabled')::boolean,sessions_valid_after=floor(extract(epoch from now()))::bigint+1 where id=peer;
   if to_regclass('auth.sessions') is not null then execute 'delete from auth.sessions where user_id=$1' using peer; end if;
   update public.calls set status='ended',updated_at=now() where peer in(caller,callee) and status in('active','ringing');
   insert into private.audit(actor,action,target) values(p_actor,p_action,peer); return '{}';
  elsif p_action='owner_reset' then
   tok=encode(extensions.gen_random_bytes(18),'hex'); h=encode(extensions.digest(tok,'sha256'),'hex');
   update private.resets set used=true where user_id=peer;
   insert into private.resets(hash,user_id,expires_at) values(h,peer,now()+interval '30 minutes');
   insert into private.audit(actor,action,target) values(p_actor,p_action,peer); return jsonb_build_object('code',tok);
  end if;
 end if;
 raise exception 'Unknown operation';
end $$;

create function public.consume_reset(p_username text,p_hash text) returns uuid language plpgsql security definer set search_path='' as $$ declare u uuid; begin
 update private.resets set used=true where hash=p_hash and not used and expires_at>now() and user_id in(select id from public.profiles where normalized=lower(p_username) and not disabled) returning user_id into u;
 if u is null then raise exception 'Reset code invalid or expired'; end if;
  update public.profiles set sessions_valid_after=floor(extract(epoch from now()))::bigint+1 where id=u;
  if to_regclass('auth.sessions') is not null then execute 'delete from auth.sessions where user_id=$1' using u; end if;
  update public.calls set status='ended',updated_at=now() where u in(caller,callee) and status in('ringing','active');
 return u;
end $$;
create function public.validate_session(p_user uuid,p_issued bigint) returns boolean language sql stable security definer set search_path='' as $$ select exists(select 1 from public.profiles where id=p_user and not disabled and sessions_valid_after<=p_issued) $$;
create function public.invalidate_sessions(p_user uuid) returns void language plpgsql security definer set search_path='' as $$ begin
  update public.profiles set sessions_valid_after=floor(extract(epoch from now()))::bigint+1 where id=p_user;
 if to_regclass('auth.sessions') is not null then execute 'delete from auth.sessions where user_id=$1' using p_user; end if;
 update public.calls set status='ended',updated_at=now() where p_user in(caller,callee) and status in('ringing','active');
end $$;
create function public.push_devices(p_user uuid) returns setof text language sql security definer set search_path='' as $$ select token from private.devices where user_id=p_user $$;
create function public.closed_call_rooms(p_user uuid) returns setof public.calls language sql security definer set search_path='' as $$ select * from public.calls where p_user in(caller,callee) and transport='livekit' and status in('ended','declined','missed') and updated_at>now()-interval '5 minutes' $$;
create function public.maintenance() returns void language plpgsql security definer set search_path='' as $$ begin
 delete from public.signals where created_at<now()-interval '1 day';
 delete from private.rate_limits where window_start<now()-interval '1 day';
 delete from private.resets where expires_at<now()-interval '1 day';
 delete from private.devices where updated_at<now()-interval '90 days';
end $$;
revoke all on all functions in schema public from public,anon;
revoke all on function public.rate_limit(text,int,int),public.reserve_registration(text,text,boolean),public.finish_registration(text,uuid,boolean),public.cancel_registration(text),public.command(uuid,text,jsonb),public.consume_reset(text,text),public.push_devices(uuid),public.maintenance(),public.validate_session(uuid,bigint),public.invalidate_sessions(uuid),public.closed_call_rooms(uuid) from authenticated;
grant execute on all functions in schema public to service_role;
grant execute on function public.visible_profile(uuid),public.account_active() to authenticated;
