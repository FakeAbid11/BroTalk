-- The order in which messages appear stays fixed. A separate, per-conversation
-- revision tracks the latest change to each row, including old edits/deletions.
alter table public.messages
  add column revision bigint check (revision > 0),
  add column edited_at timestamptz,
  add column deleted_at timestamptz,
  add column reply_to uuid references public.messages(id),
  add constraint deleted_body_removed check (deleted_at is null or body = 'Message deleted');

with numbered as (
  select id, row_number() over (
    partition by least(sender,recipient), greatest(sender,recipient)
    order by created_at,id
  ) as revision from public.messages
)
update public.messages m set revision=n.revision from numbered n where m.id=n.id;
alter table public.messages alter column revision set not null;
create unique index messages_pair_revision on public.messages
  (least(sender,recipient),greatest(sender,recipient),revision);

create function private.thread_revision(a uuid,b uuid)
returns bigint language sql stable set search_path='' as $$
  select coalesce(max(revision),0) from public.messages
    where least(sender,recipient)=least(a,b)
      and greatest(sender,recipient)=greatest(a,b)
$$;

-- All writers take the same row lock before looking up the latest revision.
-- A concurrent writer cannot commit a smaller revision after a sync has read it.
create function private.lock_conversation(a uuid,b uuid)
returns void language plpgsql set search_path='' as $$
begin
  perform 1 from public.friendships
    where least(requester,recipient)=least(a,b)
      and greatest(requester,recipient)=greatest(a,b)
      and status='accepted'
    for update;
  if not found or not private.friends(a,b) then
    raise exception 'Add this person as a friend before messaging';
  end if;
end $$;

-- Never store a second copy of the quoted text. Even a retry reads the current
-- preview, with no nested quotes or profile information.
create function private.message_json(msg public.messages)
returns jsonb language sql stable set search_path='' as $$
  select to_jsonb(msg) || jsonb_build_object('reply', (
    select jsonb_build_object(
      'id',q.id, 'sender',q.sender, 'body',left(q.body,160),
      'revision',q.revision, 'deleted_at',q.deleted_at
    )
    from public.messages q where q.id=(msg).reply_to
      and least(q.sender,q.recipient)=least((msg).sender,(msg).recipient)
      and greatest(q.sender,q.recipient)=greatest((msg).sender,(msg).recipient)
  ))
$$;

revoke all on function private.thread_revision(uuid,uuid),private.lock_conversation(uuid,uuid),
  private.message_json(public.messages) from public,anon,authenticated;

create or replace function public.send_message(p_actor uuid, p_body jsonb)
returns jsonb language plpgsql security definer set search_path='' as $$
declare
  peer uuid := (p_body->>'peer')::uuid;
  item uuid := (p_body->>'id')::uuid;
  target uuid := (p_body->>'reply_to')::uuid;
  previous_at timestamptz;
  saved public.messages;
begin
  if not private.active(p_actor) then raise exception 'Account unavailable'; end if;
  perform private.lock_conversation(p_actor,peer);

  -- A lost send response may be retried after the original or its quoted
  -- message has changed. Return the saved row without sending another push.
  select * into saved from public.messages where id=item and sender=p_actor and recipient=peer;
  if found then
    return jsonb_build_object('message',private.message_json(saved),'inserted',false);
  end if;
  if jsonb_typeof(p_body->'body') is distinct from 'string'
    or (p_body->>'body') !~ '[^[:space:]]' then raise exception 'Message is empty'; end if;
  if target is not null and not exists (
    select 1 from public.messages where id=target and deleted_at is null
      and least(sender,recipient)=least(p_actor,peer)
      and greatest(sender,recipient)=greatest(p_actor,peer)
  ) then raise exception 'Reply unavailable'; end if;

  select created_at into previous_at from public.messages
    where least(sender,recipient)=least(p_actor,peer)
      and greatest(sender,recipient)=greatest(p_actor,peer)
    order by created_at desc,id desc limit 1;
  insert into public.messages(id,sender,recipient,body,created_at,revision,reply_to)
    values(item,p_actor,peer,p_body->>'body',greatest(clock_timestamp(), previous_at + interval '1 microsecond'),
           private.thread_revision(p_actor,peer)+1,target)
    on conflict(id) do nothing returning * into saved;
  if not found then raise exception 'Invalid message ID'; end if;
  return jsonb_build_object('message',private.message_json(saved),'inserted',true);
end $$;

revoke all on function public.send_message(uuid,jsonb) from public,anon,authenticated;
grant execute on function public.send_message(uuid,jsonb) to service_role;

-- Existing command callers, including the Edge Function during rollout, still
-- receive a plain message. Only the new service RPC returns delivery metadata.
create or replace function public.command(p_actor uuid,p_action text,p_body jsonb default '{}') returns jsonb language plpgsql security definer set search_path='' as $$
declare peer uuid; item uuid; result jsonb; c public.calls; owner_flag boolean; tok text; h text;
 cursor_at timestamptz; cursor_id uuid; read_time timestamptz; read_message uuid; changed public.messages;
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
   -- Blocking removes the friendship. Return only identities for the requester's
   -- own unblock list; this must not grant profile/presence visibility.
   'blocked_profiles',coalesce((select jsonb_agg(jsonb_build_object('id',p.id,'username',p.username) order by p.username,p.id) from public.blocks b join public.profiles p on p.id=b.blocked where b.blocker=p_actor),'[]'::jsonb),
   'unread',coalesce((select jsonb_object_agg(sender,n) from (select m.sender,count(*) n from public.messages m left join public.reads r on r.user_id=p_actor and r.peer_id=m.sender where m.recipient=p_actor and m.deleted_at is null and (r.user_id is null or (m.created_at,m.id)>(r.read_at,r.read_id)) group by m.sender) u),'{}'::jsonb),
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
  if p_body?'after' or p_body?'after_id' then
   if not(p_body?'after' and p_body?'after_id') or p_body->>'after' is null or p_body->>'after_id' is null then raise exception 'Provide both after and after_id'; end if;
   if p_body?'before' or p_body?'before_id' then raise exception 'Use either before or after pagination'; end if;
   cursor_at=(p_body->>'after')::timestamptz;
   cursor_id=(p_body->>'after_id')::uuid;
   -- Fetch the next chronological page, not the newest page, so reconnects can
   -- advance through more than 50 messages without silently skipping a gap.
   return coalesce((
    select jsonb_agg(private.message_json(t.msg) order by (t.msg).created_at,(t.msg).id) from (
     select m as msg from public.messages m
      where least(sender,recipient)=least(p_actor,peer) and greatest(sender,recipient)=greatest(p_actor,peer)
        and (created_at,id)>(cursor_at,cursor_id)
      order by created_at,id limit 50
    ) t
   ),'[]'::jsonb);
  end if;
  return coalesce((
   select jsonb_agg(private.message_json(t.msg) order by (t.msg).created_at,(t.msg).id) from (
    select m as msg from public.messages m
     where least(sender,recipient)=least(p_actor,peer) and greatest(sender,recipient)=greatest(p_actor,peer)
       and (not(p_body?'before') or (created_at,id)<((p_body->>'before')::timestamptz,(p_body->>'before_id')::uuid))
     order by created_at desc,id desc limit 50
   ) t
  ),'[]'::jsonb);
 elsif p_action='message_sync' then
  if p_body?'after_revision' then
   if jsonb_typeof(p_body->'after_revision') is distinct from 'number'
     or (p_body->>'after_revision') !~ '^[0-9]+$' then raise exception 'Invalid sync revision'; end if;
   return coalesce((
    select jsonb_agg(private.message_json(t.msg) order by (t.msg).revision) from (
     select m as msg from public.messages m
      where least(sender,recipient)=least(p_actor,peer) and greatest(sender,recipient)=greatest(p_actor,peer)
        and revision>(p_body->>'after_revision')::bigint
      order by revision limit 50
    ) t
   ),'[]'::jsonb);
  end if;
  -- Take the high-water mark and latest chronological page in ONE snapshot.
  -- The most recently edited message can be outside this first page.
  return coalesce((
   select jsonb_agg(private.message_json(t.msg) ||
      jsonb_build_object('sync_revision',(select private.thread_revision(p_actor,peer)))
      order by (t.msg).created_at,(t.msg).id)
    from (
     select m as msg from public.messages m
      where least(sender,recipient)=least(p_actor,peer) and greatest(sender,recipient)=greatest(p_actor,peer)
      order by created_at desc,id desc limit 50
    ) t
  ),'[]'::jsonb);
 elsif p_action in ('message_edit','message_delete') then
  perform private.lock_conversation(p_actor,peer);
  if jsonb_typeof(p_body->'revision') is distinct from 'number'
    or (p_body->>'revision') !~ '^[1-9][0-9]*$' then raise exception 'Invalid message revision'; end if;
  if p_action='message_edit' and (jsonb_typeof(p_body->'body') is distinct from 'string'
    or (p_body->>'body') !~ '[^[:space:]]') then raise exception 'Message is empty'; end if;
  update public.messages
   set revision=private.thread_revision(p_actor,peer)+1,
       body=case when p_action='message_delete' then 'Message deleted' else p_body->>'body' end,
       edited_at=case when p_action='message_edit' then clock_timestamp() else edited_at end,
       deleted_at=case when p_action='message_delete' then clock_timestamp() end
   where id=item and sender=p_actor and recipient=peer and deleted_at is null
     and revision=(p_body->>'revision')::bigint
   returning * into changed;
  if not found then raise exception 'Message changed or unavailable'; end if;
  return private.message_json(changed);
 elsif p_action='send' then
  return public.send_message(p_actor,p_body)->'message';
 elsif p_action='read' then
  if p_body?'message_id' then
   select created_at,id into read_time,read_message from public.messages
    where id=(p_body->>'message_id')::uuid and sender=peer and recipient=p_actor;
   if not found then raise exception 'Read message unavailable'; end if;
  else
   -- Older clients still acknowledge everything through the server timestamp.
   read_time=now(); read_message='ffffffff-ffff-ffff-ffff-ffffffffffff'::uuid;
  end if;
  -- The conflict update locks the receipt row and compares its current value,
  -- so delayed or concurrent acknowledgements can never move it backwards.
  insert into public.reads(user_id,peer_id,read_at,read_id) values(p_actor,peer,read_time,read_message)
   on conflict(user_id,peer_id) do update set read_at=excluded.read_at,read_id=excluded.read_id
   where (public.reads.read_at,public.reads.read_id)<(excluded.read_at,excluded.read_id);
  return '{}';
 elsif p_action='call_start' then
  perform pg_advisory_xact_lock(hashtext('brotalk-calls'));
  -- New clients persist an owned UUID before sending. Retrying a lost response
  -- must return that call's current state, including an already terminal state.
  if item is not null then
   select * into c from public.calls where id=item for update;
   if found then
    if c.caller<>p_actor or c.callee is distinct from peer or c.kind is distinct from p_body->>'kind' then raise exception 'Invalid call ID'; end if;
    if c.status='ringing' and c.created_at<now()-interval '45 seconds' then update public.calls set status='missed',updated_at=now() where id=item returning * into c;
    elsif c.status='active' and least(c.caller_ping,c.callee_ping)<now()-interval '2 minutes' then update public.calls set status='ended',updated_at=now() where id=item returning * into c; end if;
    return to_jsonb(c);
   end if;
  end if;
  if not private.friends(p_actor,peer) then raise exception 'Call unavailable'; end if;
  update public.calls set status=case when status='ringing' then 'missed' else 'ended' end,updated_at=now() where (status='ringing' and created_at<now()-interval '45 seconds')or(status='active' and least(caller_ping,callee_ping)<now()-interval '2 minutes');
  if exists(select 1 from public.calls where status in('ringing','active') and (p_actor in(caller,callee) or peer in(caller,callee))) then raise exception 'One of you is already in a call'; end if;
  insert into public.calls(id,caller,callee,kind) values(coalesce(item,extensions.gen_random_uuid()),p_actor,peer,p_body->>'kind') returning * into c; return to_jsonb(c);
 elsif p_action like 'call_%' or p_action in('signal','signals') then
  select * into c from public.calls where id=item and p_actor in(caller,callee) for update;
  if c.id is null then
   -- Ending a call is safe to retry after a lost start response or process death.
   if p_action='call_end' and item is not null then return '{}'; end if;
   raise exception 'Call unavailable';
  end if;
  peer=case when c.caller=p_actor then c.callee else c.caller end;
  if p_action='call_end' then
   if c.status in('active','ringing') then update public.calls set status='ended',updated_at=now() where id=item returning * into c; end if;
   return to_jsonb(c);
  elsif p_action='call_decline' then
   if c.callee<>p_actor then raise exception 'Call unavailable'; end if;
   if c.status='ringing' then update public.calls set status='declined',updated_at=now() where id=item returning * into c;
   elsif c.status='active' then raise exception 'Call already accepted'; end if;
   return to_jsonb(c);
  end if;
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
