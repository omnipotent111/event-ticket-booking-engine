# Two-replica benchmark

Measured January 2, 2027 on one Windows 11 machine. Across 146,249 measured HTTP requests, k6 saw zero unexpected response codes or transport failures. The 500-user burst returned one successful hold and 499 expected conflicts. Its p95 was **2.61 seconds**. Same-seat writes queued behind the database lock even though requests reached two JVMs.

## Reproduce

Start Docker Desktop with Linux containers. Use JDK 21, Maven, Node.js 24 and Docker Compose with support for !reset and !override. Run at the repository root with the default Compose project and no custom environment overrides.

```sh
mvn -B -ntp clean verify
docker compose up --build -d --wait --wait-timeout 180
docker pull grafana/k6:1.3.0
node scripts/benchmark.mjs
```

The runner reads the current app image tag, creates an isolated Compose project and starts two replicas with shared PostgreSQL and Redis. It generates temporary JWTs signed in memory and serves the public key only on the test network. The tokens are written to a temporary subdirectory of target for the k6 container and removed in cleanup. The benchmark project is torn down on exit. The main project stays up. Do not run Maven clean while testing.

The [runner](scripts/benchmark.mjs) executes [k6 scenarios](scripts/load.js) and validates SQL, Redis and application logs. A successful run ends with PASS and writes `target/benchmark.json`. Check the process exit code and final SQL verification before accepting a partial metrics file. [Recorded measurements](benchmarks/2027-01-02.json) preserve this run across clean builds.

## Environment

- Intel Core i5-13420H, 8 physical cores, 12 logical processors, 15.71 GiB usable host RAM. Docker Desktop 4.103.0, Linux Engine 29.10.2, Compose 5.8.1. Docker reported 12 CPUs and 7.61 GiB RAM.
- Two Spring Boot 3.5.7 processes on Java 21, each with a 16-connection Hikari pool. PostgreSQL 16 Alpine with the data directory on tmpfs, Redis 7 Alpine, one-second scheduler intervals, ten-minute holds. Mock payments are transactional PostgreSQL rows.
- Grafana k6 1.3.0 in the same Docker network. Direct container addresses, HTTP without TLS, alternating virtual users between replicas. No external load balancer. Database, generator, JVMs and a local JWKS server shared hardware. The normal Compose stack was also running.

## Observations

Latency columns are milliseconds. Throughput counts every completed response including expected conflicts. The last column is the unexpected response rate.

| Workload | VUs | Requests | Seconds | Req/s | Mean | p95 | p99 | Expected 409 | Unexpected |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Catalog | 12 | 16,373 | 15.003 | 1,091.32 | 10.48 | 25.57 | 40.84 | 0 | 0% |
| Seat availability | 12 | 26,530 | 15.007 | 1,767.84 | 6.34 | 13.82 | 22.07 | 0 | 0% |
| Same seat | 50 | 50 | 1.356 | 36.87 | 1,089.54 | 1,331.50 | 1,351.13 | 49 | 0% |
| Same seat | 100 | 100 | 1.098 | 91.07 | 576.25 | 1,030.05 | 1,062.01 | 99 | 0% |
| Same seat | 500 | 500 | 2.874 | 173.97 | 1,638.75 | 2,608.99 | 2,683.82 | 499 | 0% |
| Confirm one booking | 100 | 100 | 1.209 | 82.71 | 814.61 | 1,141.06 | 1,176.24 | 0 | 0% |
| Mixed | 12 | 102,596 | 60.007 | 1,709.73 | 6.61 | 14.74 | 24.15 | 0 | 0% |

## Method and correctness checks

1. The runner opened Swagger UI, checked five documented paths and primed catalog reads on both replicas. The two closed-loop read runs used two events and a 20-seat event. SQL found zero allocations afterward.
2. Each race used a fresh seat and one signed request per distinct user. Virtual users waited for a common start target. The runner matched correlation IDs in the two application logs, respectively 25/25, 50/50 and 250/250. Each race required exactly one 201 and one HELD row. Only these races allowed 409. All other scenarios treated 409 as unexpected.
3. The payment run created a fourth hold outside the timed window. One owner sent 100 concurrent confirmations with different keys, 50 per replica. All returned 200. PostgreSQL showed 100 key bindings and exactly one payment for the booking.
4. The runner advanced the three outstanding deadlines to one second ahead and locked seats for five seconds. Both schedulers logged three candidates. Three bookings and three allocations expired, all four Redis keys were absent and the paid booking stayed confirmed.
5. The mixed workload added 30,000 seats to the second event. Each ten iterations scheduled five catalog reads, four first-event seat reads and one distinct second-event hold followed by immediate confirmation. The split was 51,316 and 51,280 HTTP requests. There were 9,327 holds and 9,327 successful confirmations. Including the earlier payment, SQL returned **9,328 confirmed bookings, 9,328 active allocations, 9,328 distinct active seats and 9,328 payments**. No booking had a missing allocation, inconsistent status or payment-presence mismatch.

## Interpretation and limitations

k6 http_req_duration includes sending, waiting and receiving. It excludes connection establishment and blocked time. Rate divides requests by the span from first dispatch to last completion, excluding setup, start delay and database assertions. HTTP status checks run per request. Database checks run after workloads. Mixed latency combines reads and writes.

These are single local samples, not capacity guarantees. The first write burst includes cold JWT and write paths. Successive scenarios share warmed JVMs. A common start target cannot guarantee simultaneous arrival at PostgreSQL. Percentiles for small bursts have few tail samples. Contention throughput predominantly measures conflict responses. The mixed run deliberately avoids contention. No disk durability, remote identity provider, live payment processing, multi-host failure, load-balancer behavior or long soak was measured. The expiry test forces overlap and does not establish sustained backlog capacity.
