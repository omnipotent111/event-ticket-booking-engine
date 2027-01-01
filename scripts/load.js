import http from 'k6/http';
import { sleep } from 'k6';
import exec from 'k6/execution';
import { SharedArray } from 'k6/data';
import { Counter, Gauge } from 'k6/metrics';

const users = new SharedArray('users', () => JSON.parse(open('/work/users.json')));
const mode = __ENV.MODE;
const nodes = __ENV.NODES.split(',');
const burst = mode === 'race' || mode === 'pay';
const vus = Number(__ENV.VUS);
const attempts = new Counter('allocations');
const paid = new Counter('receipts');
const conflicts = new Counter('conflicts');
const bad = new Counter('unexpected');
const clock = new Gauge('window_ms');
const first = new Counter('node_one');
const event = '10000000-0000-0000-0000-000000000001';
const catalog = '/events';
const seats = catalog + '/' + event + '/seats';
export const options = {
  scenarios: { test: burst
    ? {executor:'per-vu-iterations', vus, iterations:1, maxDuration:'90s'}
    : {executor:'constant-vus', vus, duration:mode === 'mixed' ? '60s' : '15s'} },
  summaryTrendStats: ['avg','p(95)','p(99)'],
  systemTags: ['method','status','name','scenario','expected_response'],
  thresholds: { unexpected: ['count==0'] }
};

export function setup() { return Date.now()+1500; }

export default function (start) {
  const i = exec.scenario.iterationInTest;
  const vu = exec.vu.idInTest - 1;
  const node = vu % 2;
  const user = users[mode === 'pay' ? 0 : vu];
  const url = nodes[node] + '/api/v1';
  function send(path, body, key) {
    const isHold = path === '/bookings/hold';
    const race = isHold && mode === 'race';
    const headers = body === undefined ? {} : {Authorization:user.token, 'Content-Type':'application/json'};
    if (key) headers['Idempotency-Key'] = key;
    const expected = race ? [201,409] : [isHold ? 201 : 200];
    const params = { headers, tags:{name:key ? 'confirm' : path}, responseCallback:http.expectedStatuses(...expected) };
    if (burst) params.headers['X-Correlation-ID'] = mode + vus + '-' + vu;
    clock.add(Date.now());
    const r = http.request(body === undefined ? 'GET' : 'POST', url + path, body, params);
    clock.add(Date.now());
    first.add(node === 0 ? 1 : 0);
    attempts.add(isHold && r.status === 201 ? 1 : 0);
    paid.add(key && r.status === 200 ? 1 : 0);
    conflicts.add(race && r.status === 409 ? 1 : 0);
    bad.add(expected.includes(r.status) ? 0 : 1);
    return r;
  }
  if (burst) sleep(Math.max(0,(start-Date.now())/1000));
  if (mode === 'catalog') return send(catalog);
  if (mode === 'seats') return send(seats);
  if (mode === 'pay') return send('/bookings/'+__ENV.ID+'/confirm',null,'retry-'+vu);
  if (mode === 'mixed' && i%10 !== 0) return send(i%2 ? catalog : seats);
  const mixed = mode === 'mixed';
  const seat = mixed ? '30000000-0000-0000-0000-'+String(i/10).padStart(12,'0') : __ENV.ID;
  const hold = send('/bookings/hold',JSON.stringify({
    eventId:mixed ? '10000000-0000-0000-0000-000000000002' : event,
    seatIds:[seat], userId:user.id
  }));
  if (mixed && hold.status === 201) send('/bookings/'+hold.json('bookingId')+'/confirm',null,'mixed-'+i);
}

export function handleSummary(data) {
  const values = name => data.metrics[name].values;
  const count = name => values(name).count;
  const n = count('http_reqs');
  const seconds = (values('window_ms').max-values('window_ms').min)/1000;
  return {stdout:JSON.stringify({mode,vus,n,seconds,rps:n/seconds,...values('http_req_duration'),
    unexpected:count('unexpected'),conflicts:count('conflicts'),holds:count('allocations'),
    receipts:count('receipts'),nodes:[count('node_one'),n-count('node_one')]})+'\n'};
}
