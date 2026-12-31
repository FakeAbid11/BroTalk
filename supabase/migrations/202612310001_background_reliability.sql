-- An End can reach the service before Start, including after the caller's
-- process has exited. Only the originating account can cancel its future ID.
create table private.cancelled_starts (
  actor uuid not null references public.profiles(id) on delete cascade,
  call_id uuid not null,
  expires_at timestamptz not null default now() + interval '1 day',
  primary key(actor, call_id)
);
create index cancelled_starts_expiry on private.cancelled_starts(expires_at);
create index messages_inbox on public.messages(recipient,sender,created_at desc,id desc)
  where deleted_at is null;

-- Keep the existing command implementation private. Old clients continue to
-- use exactly the same RPC, arguments, response shape and permission checks.
alter function public.command(uuid,text,jsonb) set schema private;
alter function private.command(uuid,text,jsonb) rename to command_v17;
revoke all on function private.command_v17(uuid,text,jsonb) from public,anon,authenticated,service_role;

create function public.command(p_actor uuid,p_action text,p_body jsonb default '{}')
returns jsonb language plpgsql security definer set search_path='' as $$
declare
  item uuid;
  result jsonb;
  latest jsonb;
begin
  if p_action in ('call_start','call_end') and p_body->>'id' is not null then
    item := (p_body->>'id')::uuid;
    -- Share the existing start lock. A concurrent End either finds the
    -- committed call or records the cancellation before Start can proceed.
    perform pg_advisory_xact_lock(hashtext('brotalk-calls'));
    delete from private.cancelled_starts where expires_at <= now();
    if p_action='call_start' and exists (
      select 1 from private.cancelled_starts where actor=p_actor and call_id=item
    ) then raise exception 'Call cancelled'; end if;
  end if;

  result := private.command_v17(p_actor,p_action,p_body);
  if p_action='call_end' and item is not null and result='{}'::jsonb then
    insert into private.cancelled_starts(actor,call_id) values(p_actor,item)
      on conflict(actor,call_id) do nothing;
  elsif p_action='snapshot' and p_body->'alerts'='true'::jsonb then
    -- Return one position per sender, never chat bodies. send_message enforces
    -- strictly increasing timestamps per conversation even across clock skew.
    select jsonb_object_agg(sender,jsonb_build_object('id',id,'created_at',created_at)) into latest
    from (
      select distinct on (m.sender) m.sender,m.id,m.created_at
      from public.messages m left join public.reads r on r.user_id=p_actor and r.peer_id=m.sender
      where m.recipient=p_actor and m.deleted_at is null
        and (r.user_id is null or (m.created_at,m.id)>(r.read_at,r.read_id))
      order by m.sender,m.created_at desc,m.id desc
    ) as newest;
    result := result || jsonb_build_object('unread_latest',coalesce(latest,'{}'::jsonb));
  end if;
  return result;
end $$;
revoke all on function public.command(uuid,text,jsonb) from public,anon,authenticated;
grant execute on function public.command(uuid,text,jsonb) to service_role;
