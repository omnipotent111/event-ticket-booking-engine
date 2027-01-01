import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { mkdtempSync, writeFileSync, unlinkSync, rmdirSync, readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { compose, project, credentials } from './fixture.mjs';

const docker = (...args) => execFileSync('docker',args,{encoding:'utf8',maxBuffer:32*1024*1024}).trim();
const sql = query => compose('exec','-T','postgres','sh','-c',
  'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d tickets -Atqc "$1"','sh',query);
const dir = mkdtempSync(resolve('target','run-'));
const users = Array.from({length:500}, () => {
  const id = randomUUID();
  return {id,token:credentials(id)};
});
const results = [];
const seat = i => '20000000-0000-0000-0000-'+String(i).padStart(12,'0');
const event = '10000000-0000-0000-0000-000000000001';
const network = project+'_default';
const image = 'grafana/k6:1.3.0';

try {
  writeFileSync(dir+'/users.json',JSON.stringify(users));
  writeFileSync(dir+'/load.js',readFileSync('scripts/load.js'));
  compose('up','--no-build','-d','--scale','app=2','--wait','--wait-timeout','180');
  const containers = compose('ps','-q','app').split(/\s+/);
  assert.equal(containers.length,2);
  const nodes = containers.map(id => {
    const ip = docker('inspect','-f','{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}',id);
    return 'http://'+ip+':8080';
  });
  assert.notEqual(nodes[0],nodes[1]);
  console.log('Replicas',nodes);
  function run(mode,vus,id='') {
    const raw = docker('run','--rm','--network',network,'-v',dir+':/work:ro',
      '-e','NODES='+nodes.join(','),'-e','MODE='+mode,'-e','VUS='+vus,'-e','ID='+id,
      image,'run','--quiet','--no-usage-report','/work/load.js');
    const row = JSON.parse(raw);
    console.log(row);
    results.push(row);
    writeFileSync('target/benchmark.json',JSON.stringify(results,null,2));
    assert.equal(row.unexpected,0);
    assert.ok(row.nodes.every(n=>n>0));
    if (mode==='race' || mode==='pay') {
      assert.deepEqual(row.nodes,[vus/2,vus/2]);
      for (const container of containers) {
        const logs = docker('logs',container);
        const seen = logs.split('\n').filter(line=>line.includes('"correlationId":"'+mode+vus+'-'));
        assert.equal(seen.length,vus/2);
      }
    }
    return row;
  }
  const base = 'http://'+compose('port','--index','1','app','8080');
  const ui = await fetch(base+'/swagger-ui.html');
  assert.ok(ui.ok && (await ui.text()).includes('Swagger UI'));
  assert.equal(Object.keys((await (await fetch(base+'/v3/api-docs')).json()).paths).length,5);
  for (const url of nodes) {
    docker('run','--rm','--network',network,'node:24-alpine','node','-e',
      'fetch("'+url+'/api/v1/events").then(r=>{if(!r.ok)process.exit(1)})');
  }
  run('catalog',12);
  run('seats',12);
  assert.equal(sql('select count(*) from booking_seats'),'0');
  for (const [index,n] of [50,100,500].entries()) {
    const target = seat(index+1);
    const r = run('race',n,target);
    assert.equal(r.holds,1);
    assert.equal(r.conflicts,n-1);
    assert.equal(sql("select count(*) from booking_seats where status='HELD' and seat_id='"+target+"'"),'1');
  }
  const response = await fetch(base+'/api/v1/bookings/hold',{
    method:'POST',headers:{'Content-Type':'application/json', Authorization:users[0].token},
    body:JSON.stringify({eventId:event,userId:users[0].id,seatIds:[seat(4)]})
  });
  assert.equal(response.status,201);
  const {bookingId} = await response.json();
  const paid = run('pay',100,bookingId);
  assert.equal(paid.receipts,100);
  assert.equal(sql("select count(*) from payment_transactions where booking_id='"+bookingId+"'"),'1');
  assert.equal(sql("select count(*) from payment_keys where booking_id='"+bookingId+"'"),'100');

  // Make all three deadlines visible before they pass. Keep seats locked across
  // multiple poll intervals so both replicas discover the same candidates.
  compose('exec','-T','postgres','sh','-c',
    'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d tickets -c "$1" -c "$2"','sh',
    "update bookings set expires_at=now()+interval '1 second' where status='HELD'",
    "begin; select id from seats order by id for update; select pg_sleep(5); commit");
  await sleep(2500);
  for (const container of containers) assert.match(docker('logs',container),/Expiry candidates 3/);
  assert.equal(sql("select count(*) from bookings where status='EXPIRED'"),'3');
  assert.equal(sql("select count(*) from booking_seats where status='EXPIRED'"),'3');
  for (let i=1;i<=4;i++) assert.equal(compose('exec','-T','redis','redis-cli','EXISTS','hold:'+seat(i)),'0');
  console.log('Both schedulers observed expiry. Three expired, one paid, no stale keys.');
  sql(`insert into seats(id,event_id,label,price)
       select ('30000000-0000-0000-0000-'||lpad(i::text,12,'0'))::uuid,
       '10000000-0000-0000-0000-000000000002','bench-'||i,45.00 from generate_series(0,29999) i;
       analyze seats`);
  const mixed = run('mixed',12);
  assert.equal(mixed.holds,mixed.receipts);
  const totals = sql(`select (select count(*) from bookings where status='CONFIRMED'),
      count(*), count(distinct seat_id), (select count(*) from payment_transactions)
      from booking_seats where status in ('HELD','CONFIRMED')`);
  assert.equal(totals,Array(4).fill(mixed.receipts+1).join('|'));
  assert.equal(sql(`select count(*) from bookings b left join payment_transactions p on p.booking_id=b.id
      left join booking_seats s on s.booking_id=b.id where b.status<>s.status or s.id is null
      or (b.status='CONFIRMED')<>(p.id is not null)`),'0');
  console.log('PASS: confirmed bookings, active allocations, distinct seats, payments',totals);
} finally {
  unlinkSync(dir+'/users.json');
  unlinkSync(dir+'/load.js');
  rmdirSync(dir);
  compose('down','--volumes');
}
