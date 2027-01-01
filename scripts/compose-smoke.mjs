import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { compose, credentials } from './fixture.mjs';

try {
  compose('up','--no-build','-d','--wait','--wait-timeout','150');
  const base = 'http://' + compose('port','app','8080');
  async function call(path, options = {}) {
    const response = await fetch(base + path, { signal: AbortSignal.timeout(40000), ...options });
    return { status: response.status, data: await response.json() };
  }
  assert.equal((await call('/actuator/health')).data.status,'UP');
  const events = await call('/api/v1/events');
  assert.equal(events.status,200);
  assert.equal(events.data.length,2);
  const eventId = events.data[0].id;
  const seats = async () => {
    const result = await call('/api/v1/events/'+eventId+'/seats');
    assert.equal(result.status,200);
    assert.equal(result.data.length,20);
    return result.data;
  };
  const seat = (await seats())[0];
  assert.equal(seat.status,'AVAILABLE');
  const users = Array.from({ length: 50 }, () => randomUUID());
  const requests = users.map(userId => ({
    method: 'POST',
    headers: { Authorization: credentials(userId), 'Content-Type':'application/json' },
    body: JSON.stringify({ eventId, userId, seatIds:[seat.id] })
  }));
  const path = '/api/v1/bookings/hold';
  assert.equal((await call(path,{method:'POST'})).status,401);
  const results = await Promise.all(requests.map(r => call(path,r)));
  const counts = Object.fromEntries(Object.entries(Object.groupBy(results,r=>r.status)).map(([k,v])=>[k,v.length]));
  console.log('Hold responses',counts);
  assert.deepEqual(counts,{'201':1,'409':49});
  const winner = results.findIndex(r => r.status===201);
  const id = results[winner].data.bookingId;
  assert.equal((await seats())[0].status,'HELD');
  assert.equal(compose('exec','-T','redis','redis-cli','GET','hold:'+seat.id),id);
  const confirm = () => call('/api/v1/bookings/'+id+'/confirm', {
    method:'POST', headers:{ Authorization:requests[winner].headers.Authorization, 'Idempotency-Key':id }
  });
  const paid = await confirm();
  assert.equal(paid.status,200);
  assert.equal(paid.data.status,'CONFIRMED');
  assert.deepEqual(await confirm(),paid);
  assert.equal((await seats())[0].status,'CONFIRMED');
  assert.equal(compose('exec','-T','redis','redis-cli','EXISTS','hold:'+seat.id),'0');
  const sql = "select (select count(*) from booking_seats where status in ('HELD','CONFIRMED')), count(*) from payment_transactions";
  assert.equal(compose('exec','-T','postgres','sh','-c','psql -U "$POSTGRES_USER" -d tickets -Atc "$1"','sh',sql),'1|1');
  console.log('PASS: health, catalog, seats, hold, confirm, replay, one allocation, one payment and Redis cleanup');
} finally {
  compose('down','--volumes');
}
