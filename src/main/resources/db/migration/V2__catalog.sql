insert into events values
 ('10000000-0000-0000-0000-000000000001','Midnight Jazz','2035-04-01 18:00Z'),
 ('10000000-0000-0000-0000-000000000002','Chamber Strings','2035-05-02 17:00Z');
insert into seats
select ('20000000-0000-0000-0000-' || lpad(i::text,12,'0'))::uuid,
 ('10000000-0000-0000-0000-00000000000'||case when i<=20 then 1 else 2 end)::uuid,
 'A'||(1+(i-1)%20), 45.00
from generate_series(1,40) i;
