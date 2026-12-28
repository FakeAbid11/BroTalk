#!/usr/bin/env bash
# Disposable PostgreSQL service in GitHub Actions, after tests/database.sql.
set -euo pipefail
db=(psql -X -h localhost -U postgres -d postgres -qAt -v ON_ERROR_STOP=1)
export PGOPTIONS='-c statement_timeout=15000 -c idle_in_transaction_session_timeout=20000'
"${db[@]}" <<'SQL'
insert into auth.users values
 ('80000000-0000-0000-0000-000000000001'),('80000000-0000-0000-0000-000000000002');
insert into public.profiles(id,username) values
 ('80000000-0000-0000-0000-000000000001','ConcurrentOne'),
 ('80000000-0000-0000-0000-000000000002','ConcurrentTwo');
insert into public.friendships(requester,recipient,status)
 values('80000000-0000-0000-0000-000000000001','80000000-0000-0000-0000-000000000002','accepted');
SQL

# Hold the first transaction open until the other writer is demonstrably
# waiting. Start the second transaction in the opposite direction.
coproc WRITER { "${db[@]}"; }
writer_pid=$WRITER_PID
read -r -d '' first_sql <<'SQL' || true
begin;
select public.command('80000000-0000-0000-0000-000000000001','send',
 '{"peer":"80000000-0000-0000-0000-000000000002","id":"80000000-0000-0000-0000-000000000004","body":"First"}')->>'body';
SQL
printf '%s\n' "$first_sql" >&"${WRITER[1]}"
read -r -t 10 first <&"${WRITER[0]}"
[[ $first == First ]]
PGAPPNAME=brotalk-second-sender "${db[@]}" <<'SQL' &
select public.send_message('80000000-0000-0000-0000-000000000002',
 '{"peer":"80000000-0000-0000-0000-000000000001","id":"80000000-0000-0000-0000-000000000003","body":"Second"}');
SQL
second_pid=$!
"${db[@]}" <<'SQL'
do $$
begin
 for i in 1..100 loop
  perform pg_stat_clear_snapshot();
  if exists(select 1 from pg_stat_activity where application_name='brotalk-second-sender'
    and wait_event_type='Lock') then
   if exists(select 1 from public.messages where sender='80000000-0000-0000-0000-000000000002')
     then raise exception 'The second writer committed ahead of the first'; end if;
   return;
  end if;
  perform pg_sleep(0.05);
 end loop;
 raise exception 'The second writer did not wait for the first writer';
end $$;
SQL
printf '%s\n' 'commit;' '\q' >&"${WRITER[1]}"
wait "$writer_pid"
wait "$second_pid"
"${db[@]}" <<'SQL'
do $$
declare
 a uuid='80000000-0000-0000-0000-000000000001';
 b uuid='80000000-0000-0000-0000-000000000002';
 first_row public.messages;
 page jsonb;
begin
 select * into strict first_row from public.messages where sender=a and recipient=b;
 page := public.command(a,'messages',jsonb_build_object('peer',b,'after',first_row.created_at,'after_id',first_row.id));
 if jsonb_array_length(page) is distinct from 1 or page->0->>'body' is distinct from 'Second'
 then raise exception 'The committed reply was absent from catch-up'; end if;
end $$;
SQL
