begin;
insert into auth.users values('00000000-0000-0000-0000-000000000001'),('00000000-0000-0000-0000-000000000002'),('00000000-0000-0000-0000-000000000003');
insert into public.profiles(id,username) values('00000000-0000-0000-0000-000000000002','Friend'),('00000000-0000-0000-0000-000000000003','Stranger');
select public.reserve_registration('FakeAbid', repeat('a', 64), true);
select public.finish_registration('FakeAbid','00000000-0000-0000-0000-000000000001', true);
do $$ begin
 if (select count(*) from private.owner) <> 1 then raise exception 'Expected one owner'; end if;
 begin
  perform public.reserve_registration('FakeAbid', repeat('b', 64), true);
  raise exception 'Duplicate owner registration accepted';
 exception when others then
  if sqlerrm not in ('Username unavailable','Owner setup unavailable') then raise; end if;
 end;
end $$;
do $$ declare a uuid='00000000-0000-0000-0000-000000000001'; b uuid='00000000-0000-0000-0000-000000000002'; f uuid; c jsonb; begin
 if has_function_privilege('authenticated','public.command(uuid,text,jsonb)','EXECUTE') then raise exception 'Client can impersonate another user'; end if;
 if has_table_privilege('authenticated','public.messages','INSERT') then raise exception 'Client can bypass message checks'; end if;
 if has_function_privilege('authenticated','public.closed_call_rooms(uuid)','EXECUTE') then raise exception 'Client can query other users media rooms'; end if;
 begin perform public.command(a,'send',jsonb_build_object('peer',b,'id',extensions.gen_random_uuid(),'body','no')); raise exception 'Unfriended message accepted'; exception when others then if SQLERRM='Unfriended message accepted' then raise; end if; end;
 perform public.command(a,'request',jsonb_build_object('peer',b)); select id into f from public.friendships;
 perform public.command(b,'accept',jsonb_build_object('id',f));
 perform public.command(a,'send',jsonb_build_object('peer',b,'id','10000000-0000-0000-0000-000000000001','body','Hello বাংলা'));
 perform public.command(a,'send',jsonb_build_object('peer',b,'id','10000000-0000-0000-0000-000000000001','body','Hello বাংলা'));
 if (select count(*) from public.messages)<>1 then raise exception 'Message retry duplicated'; end if;
 if public.command(b,'snapshot','{"alerts":true}')->'unread_latest'->(a::text)->>'id'
     is distinct from '10000000-0000-0000-0000-000000000001'
    or public.command(a,'snapshot','{"alerts":true}')->'unread_latest' is distinct from '{}'::jsonb
    or public.command(b,'snapshot') ? 'unread_latest'
 then raise exception 'Incorrect or unsolicited alert positions'; end if;
 if has_function_privilege('authenticated','public.send_message(uuid,jsonb)','EXECUTE')
  or has_function_privilege('anon','public.send_message(uuid,jsonb)','EXECUTE')
  or not has_function_privilege('service_role','public.send_message(uuid,jsonb)','EXECUTE')
 then raise exception 'Delivery metadata must be restricted to the service'; end if;
 declare
  request_body jsonb := jsonb_build_object('peer',b,'id','10000000-0000-0000-0000-000000000003','body','Notify once');
  first_send jsonb; retry jsonb; reply jsonb; after_page jsonb;
 begin
  -- Simulate a backwards clock and send in both directions with descending UUIDs.
  update public.messages set created_at=clock_timestamp()+interval '1 hour' where sender=a;
  first_send := public.send_message(a,request_body);
  if public.command(b,'snapshot','{"alerts":true}')->'unread_latest'->(a::text)->>'id'
     is distinct from request_body->>'id' then raise exception 'New message cursor did not advance'; end if;
  retry := public.send_message(a,request_body);
  if first_send->'inserted' is distinct from 'true'::jsonb or retry->'inserted' is distinct from 'false'::jsonb
    or first_send->'message' is distinct from retry->'message'
    or public.command(a,'send',request_body) is distinct from first_send->'message'
  then raise exception 'Message replay changed the response or repeated delivery'; end if;
  reply := public.command(b,'send',jsonb_build_object('peer',a,'id','10000000-0000-0000-0000-000000000002','body','Reply'));
  after_page := public.command(b,'messages',jsonb_build_object('peer',a,'after',first_send->'message'->>'created_at','after_id',request_body->>'id'));
  if after_page is distinct from jsonb_build_array(reply)
     or (first_send->'message'->>'created_at')::timestamptz <= (select created_at from public.messages where id='10000000-0000-0000-0000-000000000001')
  then raise exception 'Conversation timestamp failed to advance across senders'; end if;
 end;
 c=public.command(a,'call_start',jsonb_build_object('peer',b,'kind','voice','id','50000000-0000-0000-0000-000000000001'));
 if c->>'id' is distinct from '50000000-0000-0000-0000-000000000001' then raise exception 'Owned call UUID was not retained'; end if;
 if public.command(a,'call_start',jsonb_build_object('peer',b,'kind','voice','id',c->>'id')) is distinct from c then raise exception 'Call start retry created or changed a call'; end if;
 begin perform public.command(b,'call_start',jsonb_build_object('peer',a,'kind','voice','id',c->>'id')); raise exception 'Another caller reused owned call UUID'; exception when others then if SQLERRM='Another caller reused owned call UUID' then raise; end if; end;
 begin perform public.command(a,'call_start',jsonb_build_object('peer',b,'kind','video','id',c->>'id')); raise exception 'Call retry changed media kind'; exception when others then if SQLERRM='Call retry changed media kind' then raise; end if; end;
 begin perform public.command(a,'call_start',jsonb_build_object('peer','00000000-0000-0000-0000-000000000003','kind','voice','id',c->>'id')); raise exception 'Call retry changed recipient'; exception when others then if SQLERRM='Call retry changed recipient' then raise; end if; end;
 perform public.command(b,'call_accept',jsonb_build_object('id',c->>'id'));
 if not (public.command(a,'snapshot')->'calls' @> jsonb_build_array(jsonb_build_object('id',c->>'id','status','active')))
 or not (public.command(b,'snapshot')->'calls' @> jsonb_build_array(jsonb_build_object('id',c->>'id','status','active'))) then raise exception 'Accepted call missing from participant snapshot'; end if;
 c=public.command(a,'call_end',jsonb_build_object('id',c->>'id'));
 if c->>'status' is distinct from 'ended' then raise exception 'End response returned the old active call'; end if;
 if public.command(a,'call_end',jsonb_build_object('id',c->>'id'))->>'status' is distinct from 'ended' then raise exception 'Repeated end resurrected call'; end if;
 if public.command(b,'call_heartbeat',jsonb_build_object('id',c->>'id'))->>'status' is distinct from 'ended' then raise exception 'Late heartbeat resurrected call'; end if;
 if public.command(a,'call_start',jsonb_build_object('peer',b,'kind','voice','id',c->>'id'))->>'status' is distinct from 'ended' then raise exception 'Call start retry resurrected terminal call'; end if;
 if not (public.command(a,'snapshot')->'calls' @> jsonb_build_array(jsonb_build_object('id',c->>'id','status','ended')))
 or not (public.command(b,'snapshot')->'calls' @> jsonb_build_array(jsonb_build_object('id',c->>'id','status','ended'))) then raise exception 'Ended call missing from participant snapshot'; end if;
 c=public.command(a,'call_start',jsonb_build_object('peer',b,'kind','voice','id','50000000-0000-0000-0000-000000000002'));
 update public.calls set created_at=now()-interval '1 minute' where id=(c->>'id')::uuid;
 c=public.command(a,'call_start',jsonb_build_object('peer',b,'kind','voice','id',c->>'id'));
 if c->>'status' is distinct from 'missed' then raise exception 'Expired start retry returned live ringing call'; end if;
 if public.command(a,'call_end',jsonb_build_object('id',c->>'id'))->>'status' is distinct from 'missed' then raise exception 'Ending missed call replaced terminal status'; end if;
 c=public.command(a,'call_start',jsonb_build_object('peer',b,'kind','voice'));
 c=public.command(b,'call_decline',jsonb_build_object('id',c->>'id'));
 if c->>'status' is distinct from 'declined' then raise exception 'Decline response did not return terminal call'; end if;
 if public.command(b,'call_decline',jsonb_build_object('id',c->>'id'))->>'status' is distinct from 'declined' then raise exception 'Repeated decline resurrected call'; end if;
 if public.command(a,'call_end',jsonb_build_object('id',c->>'id'))->>'status' is distinct from 'declined' then raise exception 'End replaced an existing terminal status'; end if;
 if not (public.command(a,'snapshot')->'calls' @> jsonb_build_array(jsonb_build_object('id',c->>'id','status','declined')))
 or not (public.command(b,'snapshot')->'calls' @> jsonb_build_array(jsonb_build_object('id',c->>'id','status','declined'))) then raise exception 'Declined call missing from participant snapshot'; end if;
  if public.command(a,'call_end',jsonb_build_object('id','50000000-0000-0000-0000-000000000099')) is distinct from '{}'::jsonb then raise exception 'Ending a missing call was not idempotent'; end if;
  begin
    perform public.command(a,'call_start',jsonb_build_object('peer',b,'kind','voice','id','50000000-0000-0000-0000-000000000099'));
    raise exception 'Late start rang after quit';
  exception when others then if SQLERRM <> 'Call cancelled' then raise; end if; end;
  c=public.command(b,'call_start',jsonb_build_object('peer',a,'kind','voice','id','50000000-0000-0000-0000-000000000099'));
  perform public.command(a,'call_decline',jsonb_build_object('id',c->>'id'));
 c=public.command(a,'call_start',jsonb_build_object('peer',b,'kind','voice'));
 perform public.command(b,'call_accept',jsonb_build_object('id',c->>'id'));
 perform public.command(b,'block',jsonb_build_object('peer',a));
 if exists(select 1 from public.calls where status='active') then raise exception 'Block left a call active'; end if;
 perform public.command(b,'unblock',jsonb_build_object('peer',a));
 perform public.command(a,'request',jsonb_build_object('peer',b)); select id into f from public.friendships;
 perform public.command(b,'accept',jsonb_build_object('id',f));
 c=public.command(a,'call_start',jsonb_build_object('peer',b,'kind','voice'));
 perform public.command(b,'call_accept',jsonb_build_object('id',c->>'id'));
 perform public.command(a,'call_fallback',jsonb_build_object('id',c->>'id'));
 perform public.command(a,'remove',jsonb_build_object('id',f));
 if exists(select 1 from public.calls where status='active') then raise exception 'Removing a friend left a call active'; end if;
 if not exists(select 1 from public.closed_call_rooms(a)) then raise exception 'Ended fallback room was not available for cleanup'; end if;
 begin perform public.command(b,'owner_invite'); raise exception 'Owner escalation'; exception when others then if SQLERRM='Owner escalation' then raise; end if; end;
 c=public.command(a,'owner_invite');
 perform public.reserve_registration('NewFriend',encode(extensions.digest(c->>'code','sha256'),'hex'));
 begin perform public.reserve_registration('OtherFriend',encode(extensions.digest(c->>'code','sha256'),'hex')); raise exception 'Invitation reused'; exception when others then if SQLERRM='Invitation reused' then raise; end if; end;
 perform public.invalidate_sessions(a);
 if public.validate_session(a,floor(extract(epoch from now()))::bigint) then raise exception 'Session issued in the same second survived revocation'; end if;
end $$;

-- Expected authorization and validation failures must be deliberate application errors.
create function pg_temp.expect_rejection(actor uuid, action text, payload jsonb, expected text)
returns void language plpgsql as $$
begin
 begin
  perform public.command(actor,action,payload);
 exception when raise_exception then
  if sqlerrm=expected then return; end if;
  raise;
 end;
 raise exception 'Unexpected success for %',action;
end $$;

-- Isolated accounts keep the permission checks below independent of these fixtures.
insert into auth.users values('00000000-0000-0000-0000-000000000004'),('00000000-0000-0000-0000-000000000005'),('00000000-0000-0000-0000-000000000006');
insert into public.profiles(id,username) values('00000000-0000-0000-0000-000000000004','Writer'),('00000000-0000-0000-0000-000000000005','Reader'),('00000000-0000-0000-0000-000000000006','Unrelated');

do $$
declare
 writer uuid='00000000-0000-0000-0000-000000000004'; reader uuid='00000000-0000-0000-0000-000000000005'; outsider uuid='00000000-0000-0000-0000-000000000006';
 page jsonb; entry jsonb; cursor_time text='2026-01-01T00:00:00Z'; cursor_id text='00000000-0000-0000-0000-000000000000';
 expected_id uuid; count_seen int=0; pages int=0; invalid_body jsonb;
begin
 -- Every group of 20 has the same timestamp; page boundaries bisect ties.
 insert into public.messages(id,sender,recipient,body,created_at,revision)
 select ('20000000-0000-0000-0000-'||lpad(i::text,12,'0'))::uuid,
  case when i%2=0 then reader else writer end,case when i%2=0 then writer else reader end,
  'Catch-up '||i,timestamptz '2026-01-01T00:00:00Z'+((i-1)/20)*interval '1 second',i
 from generate_series(1,125) i;
 insert into public.messages(id,sender,recipient,body,created_at,revision) values('2fffffff-0000-0000-0000-000000000001',outsider,reader,'Other conversation','2026-01-01T00:00:00Z',1);
 loop
  page=public.command(reader,'messages',jsonb_build_object('peer',writer,'after',cursor_time,'after_id',cursor_id));
  exit when jsonb_array_length(page)=0;
  pages=pages+1;
  if pages>3 then raise exception 'Catch-up did not terminate'; end if;
  if jsonb_array_length(page) is distinct from (case when pages<3 then 50 else 25 end) then raise exception 'Incorrect catch-up page length'; end if;
  for entry in select value from jsonb_array_elements(page) loop
   count_seen=count_seen+1;
   expected_id=('20000000-0000-0000-0000-'||lpad(count_seen::text,12,'0'))::uuid;
   if (entry->>'id')::uuid is distinct from expected_id then raise exception 'Catch-up skipped, repeated, reordered or leaked a message'; end if;
  end loop;
  cursor_time=page->-1->>'created_at'; cursor_id=page->-1->>'id';
 end loop;
 if count_seen<>125 then raise exception 'Catch-up missed messages beyond first page'; end if;
 page=public.command(reader,'messages',jsonb_build_object('peer',writer));
 if jsonb_array_length(page)<>50 or page->0->>'id'<>'20000000-0000-0000-0000-000000000076' or page->-1->>'id'<>'20000000-0000-0000-0000-000000000125' then raise exception 'Legacy latest page changed'; end if;
 page=public.command(reader,'messages',jsonb_build_object('peer',writer,'before',page->0->>'created_at','before_id',page->0->>'id'));
 if jsonb_array_length(page)<>50 or page->0->>'id'<>'20000000-0000-0000-0000-000000000026' or page->-1->>'id'<>'20000000-0000-0000-0000-000000000075' then raise exception 'Legacy before page skipped tied timestamps'; end if;
 page=public.command(reader,'messages',jsonb_build_object('peer',writer,'before',page->0->>'created_at','before_id',page->0->>'id'));
 if jsonb_array_length(page)<>25 or page->0->>'id'<>'20000000-0000-0000-0000-000000000001' then raise exception 'Legacy oldest page changed'; end if;
 for invalid_body in select value from jsonb_array_elements(jsonb_build_array(
  jsonb_build_object('after','2026-01-01T00:00:00Z'),jsonb_build_object('after_id',cursor_id),
  jsonb_build_object('after',null,'after_id',cursor_id),jsonb_build_object('after',cursor_time,'after_id',null),
  jsonb_build_object('after',cursor_time,'after_id','bad-id'),jsonb_build_object('after','bad-time','after_id',cursor_id),
  jsonb_build_object('after',cursor_time,'after_id',cursor_id,'before',cursor_time,'before_id',cursor_id)
 )) loop
  begin
   perform public.command(reader,'messages',jsonb_build_object('peer',writer)||invalid_body);
   raise exception 'Invalid cursor accepted';
  exception when others then if SQLERRM='Invalid cursor accepted' then raise; end if; end;
 end loop;
 -- The newest change can be much older than the latest chronological page.
 declare
  original uuid='20000000-0000-0000-0000-000000000001';
  target jsonb=jsonb_build_object('id',original,'peer',reader,'revision',1,'body',repeat('ক',170));
  quote jsonb=jsonb_build_object('id',extensions.gen_random_uuid(),'peer',writer,'body','Reply','reply_to',original);
  edited jsonb; saved jsonb; removed jsonb; message_action text;
 begin
  if has_table_privilege('authenticated','public.messages','UPDATE')
    or has_table_privilege('authenticated','public.messages','DELETE')
    or has_function_privilege('authenticated','private.message_json(public.messages)','EXECUTE')
  then raise exception 'Direct message mutation or preview access granted'; end if;
  perform pg_temp.expect_rejection(writer,'message_edit',target,'Add this person as a friend before messaging');
  insert into public.friendships(requester,recipient,status) values(writer,reader,'accepted'),(writer,outsider,'accepted');
  foreach message_action in array array['message_edit','message_delete'] loop
   perform pg_temp.expect_rejection(reader,message_action,target||jsonb_build_object('peer',writer),'Message changed or unavailable');
   perform pg_temp.expect_rejection(writer,message_action,target||jsonb_build_object('peer',outsider),'Message changed or unavailable');
   perform pg_temp.expect_rejection(writer,message_action,target-'revision','Invalid message revision');
  end loop;
  perform pg_temp.expect_rejection(writer,'message_edit',target||jsonb_build_object('body',E' \n\t'),'Message is empty');
  perform pg_temp.expect_rejection(reader,'send',quote||jsonb_build_object('reply_to','2fffffff-0000-0000-0000-000000000001'),'Reply unavailable');
  perform pg_temp.expect_rejection(reader,'message_sync',jsonb_build_object('peer',writer,'after_revision',-1),'Invalid sync revision');
  if public.command(outsider,'message_sync',jsonb_build_object('peer',writer)) is distinct from '[]'::jsonb
  then raise exception 'Another conversation was exposed'; end if;

  edited=public.command(writer,'message_edit',target);
  if edited->>'edited_at' is null or (edited->>'created_at')::timestamptz is distinct from timestamptz '2026-01-01T00:00:00Z'
    or edited->>'revision' is distinct from '126' or edited->>'body' is distinct from target->>'body'
  then raise exception 'Edit failed to preserve identity and order'; end if;
  foreach message_action in array array['message_edit','message_delete'] loop
   perform pg_temp.expect_rejection(writer,message_action,target,'Message changed or unavailable');
  end loop;
  page=public.command(reader,'message_sync',jsonb_build_object('peer',writer));
  if jsonb_array_length(page) is distinct from 50 or page->0->>'revision' is distinct from '76'
    or page->-1->>'revision' is distinct from '125'
    or exists(select from jsonb_array_elements(page) p where p->>'sync_revision' is distinct from '126')
  then raise exception 'Initial sync lost the high-water mark for an off-page edit'; end if;
  page=public.command(reader,'message_sync',jsonb_build_object('peer',writer,'after_revision',0));
  if jsonb_array_length(page) is distinct from 50 or page->0->>'revision' is distinct from '2'
    or page->-1->>'revision' is distinct from '51'
  then raise exception 'Sync did not start at the oldest outstanding change'; end if;
  page=public.command(reader,'message_sync',jsonb_build_object('peer',writer,'after_revision',page->-1->'revision'));
  if jsonb_array_length(page) is distinct from 50 or page->0->>'revision' is distinct from '52'
    or page->-1->>'revision' is distinct from '101'
  then raise exception 'Sync skipped or repeated changes'; end if;

  saved=public.command(reader,'send',quote);
  if saved->'reply' is distinct from jsonb_build_object('id',original,'sender',writer,'body',repeat('ক',160),'revision',126,'deleted_at',null)
    or saved->>'reply_to' is distinct from original::text or saved->>'revision' is distinct from '127'
  then raise exception 'Incorrect or excessive reply preview'; end if;
  if public.command(writer,'message_sync',jsonb_build_object('peer',reader,'after_revision',125))
     is distinct from jsonb_build_array(edited,saved)
  then raise exception 'Peer sync missed an old edit or the reply'; end if;
  edited=public.command(writer,'message_edit',target||jsonb_build_object('body','Corrected','revision',126));
  page=public.command(reader,'messages',jsonb_build_object('peer',writer));
  if page->-1->'reply'->>'body' is distinct from 'Corrected'
    or page->-1->'reply'->>'revision' is distinct from '128'
  then raise exception 'History retained the original quote after edit'; end if;
  if public.command(reader,'snapshot')->'unread'->>writer::text is distinct from '63'
  then raise exception 'Edit changed unread count'; end if;
  removed=public.command(writer,'message_delete',target||jsonb_build_object('revision',128));
  if removed->>'deleted_at' is null or removed->>'body' is distinct from 'Message deleted'
    or removed->>'revision' is distinct from '129'
    or (select body from public.messages where id=original) is distinct from 'Message deleted'
    or public.command(reader,'snapshot')->'unread'->>writer::text is distinct from '62'
    or public.command(reader,'message_sync',jsonb_build_object('peer',writer,'after_revision',127)) is distinct from jsonb_build_array(removed)
  then raise exception 'Delete failed to remove text, clear unread or sync'; end if;
  perform pg_temp.expect_rejection(writer,'message_edit',target||jsonb_build_object('revision',129),'Message changed or unavailable');
  perform pg_temp.expect_rejection(reader,'send',quote||jsonb_build_object('id',extensions.gen_random_uuid()),'Reply unavailable');
  page=public.command(reader,'messages',jsonb_build_object('peer',writer));
  if page->-1->'reply'->>'body' is distinct from 'Message deleted' or page->-1->'reply'->>'deleted_at' is null
    or public.send_message(reader,quote) is distinct from jsonb_build_object('inserted',false,'message',page->-1)
    or public.send_message(writer,target) is distinct from jsonb_build_object('inserted',false,'message',removed)
    or public.command(reader,'message_sync',jsonb_build_object('peer',writer,'after_revision',129)) is distinct from '[]'::jsonb
  then raise exception 'Retry retained deleted content, repeated delivery or resurrected a message'; end if;
  delete from public.friendships where requester=writer;
 end;
 delete from public.messages where sender in(writer,reader,outsider);
end $$;

-- Reactions share the normal message revision stream. Missed history contains
-- only incoming unanswered calls from current friends, even across reconnects.
do $$
declare
 writer uuid='00000000-0000-0000-0000-000000000004';
 reader uuid='00000000-0000-0000-0000-000000000005';
 outsider uuid='00000000-0000-0000-0000-000000000006';
 original uuid=extensions.gen_random_uuid();
 input jsonb=jsonb_build_object('id',original,'peer',writer,'emoji','❤️','user_id',writer);
 msg jsonb; page jsonb; first_call jsonb; next_call jsonb;
begin
 insert into public.friendships(requester,recipient,status) values(writer,reader,'accepted'),(writer,outsider,'accepted');
 msg=public.command(writer,'send',jsonb_build_object('id',original,'peer',reader,'body','Hi'));
 if msg->'reactions' is distinct from '[]'::jsonb then raise exception 'Unexpected reaction on send'; end if;
 perform pg_temp.expect_rejection(outsider,'message_react',input,'Message changed or unavailable');
 perform pg_temp.expect_rejection(reader,'message_react',input-'emoji','Unsupported reaction');
 perform pg_temp.expect_rejection(reader,'message_react',input||jsonb_build_object('emoji','other'),'Unsupported reaction');
 msg=public.command(reader,'message_react',input);
 if msg->'reactions' is distinct from jsonb_build_array(jsonb_build_object('user_id',reader,'emoji','❤️'))
    or msg->>'revision' is distinct from '2' or msg->>'edited_at' is not null
    or public.command(writer,'message_sync',jsonb_build_object('peer',reader,'after_revision',1))
       is distinct from jsonb_build_array(msg)
 then raise exception 'Reaction attribution or sync failed'; end if;
 perform public.command(writer,'message_react',input||jsonb_build_object('peer',reader));
 msg=public.command(reader,'message_react',input||jsonb_build_object('emoji','🔥'));
 if msg->'reactions' is distinct from jsonb_build_array(
     jsonb_build_object('user_id',writer,'emoji','❤️'),jsonb_build_object('user_id',reader,'emoji','🔥'))
 then raise exception 'Changing a reaction lost the other participant'; end if;
 msg=public.command(reader,'message_react',input||jsonb_build_object('emoji','🔥'));
 if msg->'reactions' is distinct from jsonb_build_array(jsonb_build_object('user_id',writer,'emoji','❤️'))
    or public.command(reader,'snapshot')->'unread'->>writer::text is distinct from '1'
 then raise exception 'Reaction toggle or unread count failed'; end if;
 msg=public.command(writer,'message_edit',jsonb_build_object('peer',reader,'id',original,'revision',5,'body','Edited'));
 if msg->'reactions' is distinct from jsonb_build_array(jsonb_build_object('user_id',writer,'emoji','❤️'))
    or public.command(reader,'messages',jsonb_build_object('peer',writer)) is distinct from jsonb_build_array(msg)
 then raise exception 'Edit or history lost a reaction'; end if;
 msg=public.command(writer,'message_delete',jsonb_build_object('peer',reader,'id',original,'revision',6));
 if msg->'reactions' is distinct from '[]'::jsonb then raise exception 'Deleted message retained reactions'; end if;
 perform pg_temp.expect_rejection(reader,'message_react',input,'Message changed or unavailable');

 first_call=public.command(writer,'call_start',jsonb_build_object('peer',reader,'kind','voice'));
 if public.command(reader,'missed_calls') is distinct from '[]'::jsonb then raise exception 'Live call in missed history'; end if;
 update public.calls set created_at=now()-interval '1 minute' where id=(first_call->>'id')::uuid;
 page=public.command(reader,'missed_calls');
 if jsonb_array_length(page) is distinct from 1 or page->0->>'id' is distinct from first_call->>'id'
    or (select status from public.calls where id=(first_call->>'id')::uuid) is distinct from 'missed'
 then raise exception 'Missing expired call before snapshot'; end if;
 next_call=public.command(writer,'call_start',jsonb_build_object('peer',reader,'kind','voice'));
 perform public.command(reader,'call_decline',next_call);
 next_call=public.command(writer,'call_start',jsonb_build_object('peer',reader,'kind','voice'));
 perform public.command(reader,'call_end',next_call);
 next_call=public.command(writer,'call_start',jsonb_build_object('peer',reader,'kind','voice'));
 perform public.command(reader,'call_accept',next_call);
 perform public.command(writer,'call_end',next_call);
 next_call=public.command(writer,'call_start',jsonb_build_object('peer',reader,'kind','video'));
 perform public.command(writer,'call_end',next_call);
 perform public.command(writer,'call_end',next_call);
 if public.command(reader,'missed_calls') is distinct from
    jsonb_build_array(jsonb_build_object('id',next_call->'id','caller',writer,'username','Writer',
                                       'kind','video','created_at',next_call->'created_at')) || page
    or public.command(writer,'missed_calls') is distinct from '[]'::jsonb
    or public.command(outsider,'missed_calls',jsonb_build_object('peer',reader)) is distinct from '[]'::jsonb
 then raise exception 'Missed call order, outcome or participant isolation failed'; end if;
 perform public.command(reader,'block',jsonb_build_object('peer',writer));
 if public.command(reader,'missed_calls') is distinct from '[]'::jsonb then raise exception 'Blocked caller in history'; end if;
 perform pg_temp.expect_rejection(reader,'message_react',input,'Add this person as a friend before messaging');
 perform public.command(reader,'unblock',jsonb_build_object('peer',writer));
 delete from public.friendships where requester=writer;
 delete from public.messages where id=original;
 delete from public.calls where caller=writer;
end $$;

do $$
declare
 writer uuid='00000000-0000-0000-0000-000000000004'; reader uuid='00000000-0000-0000-0000-000000000005'; outsider uuid='00000000-0000-0000-0000-000000000006';
 saved_read jsonb; invalid_body jsonb; unseen jsonb; base_time timestamptz='2026-01-02T00:00:00Z';
begin
 insert into public.messages(id,sender,recipient,body,created_at,revision) values
  ('30000000-0000-0000-0000-000000000001',writer,reader,'First',base_time,1),
  ('30000000-0000-0000-0000-000000000002',writer,reader,'Second',base_time,2),
  ('30000000-0000-0000-0000-000000000003',reader,writer,'Outgoing',base_time,3),
  ('30000000-0000-0000-0000-000000000004',writer,reader,'Fourth',base_time,4),
  ('30000000-0000-0000-0000-000000000005',writer,reader,'Later',base_time+interval '1 second',5),
  ('30000000-0000-0000-0000-000000000008',outsider,reader,'Another peer',base_time,1),
  ('30000000-0000-0000-0000-000000000009',writer,outsider,'Another recipient',base_time,1);
 if (public.command(reader,'snapshot')->'unread'->>writer::text)::int is distinct from 4 then raise exception 'Initial unread count incorrect'; end if;
 perform public.command(reader,'read',jsonb_build_object('peer',writer,'message_id','30000000-0000-0000-0000-000000000001'));
 if (public.command(reader,'snapshot')->'unread'->>writer::text)::int is distinct from 3 then raise exception 'Timestamp-only receipt consumed tied messages'; end if;
 perform public.command(reader,'read',jsonb_build_object('peer',writer,'message_id','30000000-0000-0000-0000-000000000004'));
 perform public.command(reader,'read',jsonb_build_object('peer',writer,'message_id','30000000-0000-0000-0000-000000000002'));
 if (public.command(reader,'snapshot')->'unread'->>writer::text)::int is distinct from 1 then raise exception 'Delayed receipt moved watermark backwards'; end if;
 -- Simulate the fetch/ack race: a message arrives after fetch, before read.
 unseen=public.command(reader,'messages',jsonb_build_object('peer',writer));
 insert into public.messages(id,sender,recipient,body,created_at,revision) values('30000000-0000-0000-0000-000000000006',writer,reader,'Arrived after fetch',base_time+interval '2 seconds',6);
 perform public.command(reader,'read',jsonb_build_object('peer',writer,'message_id',unseen->-1->>'id'));
 if (public.command(reader,'snapshot')->'unread'->>writer::text)::int is distinct from 1 then raise exception 'Receipt marked unseen arrival as read'; end if;
 insert into public.messages(id,sender,recipient,body,created_at,revision) values('30000000-0000-0000-0000-000000000007',writer,reader,'Arrived at same timestamp',base_time+interval '2 seconds',7);
 perform public.command(reader,'read',jsonb_build_object('peer',writer,'message_id','30000000-0000-0000-0000-000000000006'));
 if (public.command(reader,'snapshot')->'unread'->>writer::text)::int is distinct from 1 then raise exception 'Receipt consumed unseen tied arrival'; end if;
 select to_jsonb(r) into saved_read from public.reads r where user_id=reader and peer_id=writer;
 for invalid_body in select value from jsonb_array_elements(jsonb_build_array(
  jsonb_build_object('peer',writer,'message_id','30000000-0000-0000-0000-000000000003'),
  jsonb_build_object('peer',writer,'message_id','30000000-0000-0000-0000-000000000008'),
  jsonb_build_object('peer',writer,'message_id','30000000-0000-0000-0000-000000000009'),
  jsonb_build_object('peer',outsider,'message_id','30000000-0000-0000-0000-000000000001'),
  jsonb_build_object('peer',writer,'message_id','30000000-0000-0000-0000-000000000099'),
  jsonb_build_object('peer',writer,'message_id',null),jsonb_build_object('peer',writer,'message_id','bad-id')
 )) loop
  begin
   perform public.command(reader,'read',invalid_body);
   raise exception 'Invalid read target accepted';
  exception when others then if SQLERRM='Invalid read target accepted' then raise; end if; end;
 end loop;
 if (select to_jsonb(r) from public.reads r where user_id=reader and peer_id=writer) is distinct from saved_read then raise exception 'Invalid read changed existing receipt'; end if;
 if exists(select 1 from public.reads where user_id=reader and peer_id=outsider) then raise exception 'Invalid read created another peer receipt'; end if;
 perform public.command(reader,'read',jsonb_build_object('peer',writer));
 if public.command(reader,'snapshot')->'unread' ? writer::text then raise exception 'Legacy read did not consume existing messages'; end if;
 if not exists(select 1 from public.reads where user_id=reader and peer_id=writer and read_at=now() and read_id='ffffffff-ffff-ffff-ffff-ffffffffffff') then raise exception 'Legacy read lost timestamp sentinel'; end if;
 -- Even a legacy receipt arriving later cannot regress a newer exact watermark.
 insert into public.messages(id,sender,recipient,body,created_at,revision) values('30000000-0000-0000-0000-000000000010',writer,reader,'Future timestamp',now()+interval '1 day',8);
 perform public.command(reader,'read',jsonb_build_object('peer',writer,'message_id','30000000-0000-0000-0000-000000000010'));
 perform public.command(reader,'read',jsonb_build_object('peer',writer));
 if public.command(reader,'snapshot')->'unread' ? writer::text then raise exception 'Legacy receipt regressed newer watermark'; end if;
end $$;

do $$
declare
 writer uuid='00000000-0000-0000-0000-000000000004'; reader uuid='00000000-0000-0000-0000-000000000005'; outsider uuid='00000000-0000-0000-0000-000000000006'; s jsonb;
begin
 insert into public.friendships(requester,recipient,status) values(reader,writer,'accepted');
 update public.profiles set last_seen=now(),typing_peer=reader,typing_at=now() where id=writer;
 perform public.command(reader,'block',jsonb_build_object('peer',writer));
 perform public.command(outsider,'block',jsonb_build_object('peer',reader));
 s=public.command(reader,'snapshot');
 if s->'blocks' is distinct from jsonb_build_array(writer) then raise exception 'Legacy block IDs changed'; end if;
 if s->'blocked_profiles' is distinct from jsonb_build_array(jsonb_build_object('id',writer,'username','Writer')) then raise exception 'Blocked identity missing or private profile fields leaked'; end if;
 if s->'people' is distinct from '[]'::jsonb then raise exception 'Blocking widened friendship profile visibility'; end if;
 if public.command(writer,'snapshot')->'blocked_profiles' is distinct from '[]'::jsonb then raise exception 'Incoming block revealed blocker identity'; end if;
 perform public.command(reader,'unblock',jsonb_build_object('peer',writer));
 s=public.command(reader,'snapshot');
 if s->'blocks' is distinct from '[]'::jsonb or s->'blocked_profiles' is distinct from '[]'::jsonb or s->'people' is distinct from '[]'::jsonb then raise exception 'Unblock retained identity or restored friendship'; end if;
 perform public.command(reader,'block',jsonb_build_object('peer',writer));
end $$;
set local role authenticated;
select set_config('request.jwt.claim.sub','00000000-0000-0000-0000-000000000005',true);
do $$ begin
 if not exists(select 1 from public.profiles where id=auth.uid()) then raise exception 'Profile privacy fixture is not an active account'; end if;
 if exists(select 1 from public.profiles where id<>auth.uid()) then raise exception 'Blocked identities became visible through profile RLS'; end if;
end $$;
reset role;

set local role authenticated;
select set_config('request.jwt.claim.sub','00000000-0000-0000-0000-000000000003',true);
do $$ begin if exists(select 1 from public.messages) then raise exception 'Stranger can read messages'; end if; end $$;
reset role;
update public.profiles set disabled=true where username='Friend';
set local role authenticated;
select set_config('request.jwt.claim.sub','00000000-0000-0000-0000-000000000002',true);
do $$ begin if exists(select 1 from public.messages) then raise exception 'Disabled user can read'; end if; end $$;
rollback;
