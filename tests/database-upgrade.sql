-- Run after the initial migration and before later migrations. The transaction
-- rolls back the upgrade so CI can then apply the complete migration chain.
begin;
insert into auth.users values('90000000-0000-0000-0000-000000000001'),('90000000-0000-0000-0000-000000000002');
insert into public.profiles(id,username) values('90000000-0000-0000-0000-000000000001','UpgradeWriter'),('90000000-0000-0000-0000-000000000002','UpgradeReader');
insert into public.messages(id,sender,recipient,body,created_at) values
 ('90000000-0000-0000-0000-000000000003','90000000-0000-0000-0000-000000000001','90000000-0000-0000-0000-000000000002','Before receipt','2026-01-01T00:00:00Z'),
 ('ffffffff-ffff-ffff-ffff-ffffffffffff','90000000-0000-0000-0000-000000000001','90000000-0000-0000-0000-000000000002','At receipt with maximum UUID','2026-01-01T00:00:01Z'),
 ('90000000-0000-0000-0000-000000000004','90000000-0000-0000-0000-000000000001','90000000-0000-0000-0000-000000000002','After receipt','2026-01-01T00:00:02Z');
-- Deliberately use the deployed three-column schema and timestamp-only receipt.
insert into public.reads values('90000000-0000-0000-0000-000000000002','90000000-0000-0000-0000-000000000001','2026-01-01T00:00:01Z');
do $$ begin
 if (public.command('90000000-0000-0000-0000-000000000002','snapshot')->'unread'->>'90000000-0000-0000-0000-000000000001')::int is distinct from 1 then raise exception 'Upgrade fixture did not reproduce legacy read behavior'; end if;
end $$;

\ir ../supabase/migrations/202612100001_reliability.sql
\ir ../supabase/migrations/202612280001_message_delivery.sql

do $$
declare reader uuid='90000000-0000-0000-0000-000000000002'; writer uuid='90000000-0000-0000-0000-000000000001';
begin
 if not exists(select 1 from public.reads where user_id=reader and peer_id=writer and read_at='2026-01-01T00:00:01Z' and read_id='ffffffff-ffff-ffff-ffff-ffffffffffff') then raise exception 'Upgrade lost legacy read timestamp or UUID sentinel'; end if;
 if (public.command(reader,'snapshot')->'unread'->>writer::text)::int is distinct from 1 then raise exception 'Upgrade resurrected previously read messages'; end if;
 perform public.command(reader,'read',jsonb_build_object('peer',writer,'message_id','90000000-0000-0000-0000-000000000003'));
 if (public.command(reader,'snapshot')->'unread'->>writer::text)::int is distinct from 1 then raise exception 'Delayed precise read regressed legacy watermark'; end if;
 perform public.command(reader,'read',jsonb_build_object('peer',writer,'message_id','90000000-0000-0000-0000-000000000004'));
 if public.command(reader,'snapshot')->'unread' ? writer::text then raise exception 'Upgraded receipt could not advance'; end if;
 if has_function_privilege('authenticated','public.command(uuid,text,jsonb)','EXECUTE') or has_function_privilege('anon','public.command(uuid,text,jsonb)','EXECUTE') then raise exception 'Upgrade exposed privileged command'; end if;
 if not has_function_privilege('service_role','public.command(uuid,text,jsonb)','EXECUTE') then raise exception 'Upgrade removed server command access'; end if;
 if has_table_privilege('authenticated','public.reads','UPDATE') then raise exception 'Upgrade allowed direct read watermark updates'; end if;
end $$;
rollback;
