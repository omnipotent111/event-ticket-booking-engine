# Event Ticket & Seat Booking Engine

[![Verify booking engine](https://github.com/omnipotent111/event-ticket-booking-engine/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/omnipotent111/event-ticket-booking-engine/actions/workflows/ci.yml)

What happens when 500 customers try to reserve the last seat? In a [two-instance k6 run](PERFORMANCE.md), one customer received a hold, 499 received a conflict and PostgreSQL contained exactly one active allocation.

This Java 21 service lets a customer hold a group of seats atomically, confirm the booking with a simulated payment and safely retry confirmation after a lost response. Expired seats become available to readers before the scheduler finishes cleanup.

[Architecture](ARCHITECTURE.md) · [Performance report](PERFORMANCE.md) · [Recorded metrics](benchmarks/2027-01-02.json) · [Integration tests](src/test/java/com/ticketbooking/BookingTest.java)

## Architecture

```mermaid
flowchart LR
  Client --> Auth[Spring Security]
  Auth --> MVC[Spring MVC + validation]
  MVC --> Service[Transactional booking service]
  Timer[Expiry worker] --> Service
  Service --> PG[(PostgreSQL 16)]
  Service --> Redis[(Redis 7)]
  Service --> Mock[Mock payment gateway]
  Mock --> PG
```

| Layer | Technology |
|---|---|
| API | Java 21, Spring Boot 4.2.1, MVC, Bean Validation, Spring Security OAuth2, Springdoc OpenAPI 3.3.1 |
| Persistence | PostgreSQL 16, Spring Data JPA, Hibernate, Flyway, Redis 7 with Lettuce |
| Operations | Docker Compose, Actuator, SLF4J JSON logs with correlation IDs |
| Verification | Maven, JUnit Jupiter 6.1.3, Testcontainers 2.0.5, real HTTP requests, k6, GitHub Actions |

### Concurrency control

1. **Lock the group.** PostgreSQL locks seat rows in ascending UUID order with `SELECT … FOR UPDATE`. Overlapping requests wait in a consistent order. Any unavailable seat aborts the entire group.
2. **Enforce ownership.** A partial unique index permits only one HELD or CONFIRMED allocation per seat. The hold transaction retires expired rows before inserting replacements. Redis tracks temporary leases with `SET NX PX`. Lua compares the booking ID before deleting a lease.
3. **Settle once.** Confirmation and expiry lock the seats first, then the booking. They recheck eligibility under lock using database time. Confirmation records the payment key, allocation changes and simulated charge in one transaction. Even a different retry key cannot create a second payment for a confirmed booking.

### Database schema

```mermaid
erDiagram
    EVENTS ||--o{ SEATS : contains
    EVENTS ||--o{ BOOKINGS : receives
    BOOKINGS ||--|{ BOOKING_SEATS : reserves
    SEATS ||--o{ BOOKING_SEATS : history
    BOOKINGS ||--o| PAYMENT_TRANSACTIONS : settles
    BOOKINGS ||--o{ PAYMENT_KEYS : recognizes
```

The [Flyway schema](src/main/resources/db/migration/V1__schema.sql) defines the constraints. A seat can have many historical allocations and only one active allocation.

## Quick start

Use Docker with Linux containers and recent Compose. The image build supplies Java and Maven. From the repository root, copy `.env.example` to `.env` only if you do not already have one. Set **DB_PASSWORD** to a unique local value before running Compose. The example deliberately leaves it empty. Never commit the populated file.

For an existing PostgreSQL volume use its current password. Changing the environment file alone does not update a stored database role. No identity provider is required to read the catalog or run the automated tests.

```sh
docker version
docker compose version
docker compose config --quiet
docker compose up --build -d --wait --wait-timeout 150
docker compose ps
docker compose exec -T postgres pg_isready -U tickets -d tickets
docker compose exec -T redis redis-cli ping
curl -fsS http://127.0.0.1:8080/actuator/health
```

In Windows PowerShell use `curl.exe` for the curl examples. Expect three healthy containers, PostgreSQL accepting connections, Redis PONG and Actuator reporting UP. If startup fails, inspect `docker compose logs --tail 100 app`. Substitute your DB_USER for tickets in pg_isready if customized.

The app listens on localhost port 8080. PostgreSQL and Redis bind to localhost ports 5432 and 6379. Flyway creates the tables and two events with 20 seats each on first startup. Hibernate validates the schema. Use `docker compose down` to stop. The database volume preserves bookings.

For development with JDK 21 and Maven 3.9+, run just the dependencies and start the app separately.

```sh
docker compose up -d --wait postgres redis
mvn spring-boot:run
```

For Maven, export the same variables in your shell first, including DB_PASSWORD. Maven does not read Compose's `.env`. Set DB_URL, REDIS_HOST and REDIS_PORT for external services. HOLD_TTL defaults to 10m, EXPIRY_INTERVAL to 5s and EXPIRY_BATCH to 50. MOCK_DECLINE=true simulates payment failure.

## Interactive API reference

Open [Swagger UI](http://127.0.0.1:8080/swagger-ui.html) or download the [OpenAPI JSON](http://127.0.0.1:8080/v3/api-docs) or [YAML](http://127.0.0.1:8080/v3/api-docs.yaml). Documentation and catalog reads are public. Expand an operation for examples and error responses. To book, select **Authorize**, paste the raw JWT without the Bearer prefix, replace the example userId with its subject and choose an available seat. Copy the returned bookingId to the confirmation path and provide a unique Idempotency-Key. Swagger sends real requests to the current environment.

## Security model

The latest maintainer-reported Trivy scan recorded zero critical findings and zero high or critical Java dependency findings. **11 high Debian findings remain open.** Trivy listed no fixed versions for those rows. The high and critical count fell from 59 to 11 (81.36%). See [SECURITY.md](SECURITY.md) for scope, limits and reporting instructions.

The non-root Java 21 runtime includes its own Actuator health check. Compose inherits the check from the image.

Spring Security uses stateless bearer authentication. The service validates the JWT signature, issuer, audience and token timestamps. It checks ownership again on payment replay. The application stores no signing key. Test fixtures generate temporary RSA keys and publish only the public key to the test verifier.

Catalog and health reads are public. Booking requests require an RS256 bearer access token from your identity provider. Set JWT_ISSUER, JWT_JWKS (the provider's public key set URL reachable from the app) and JWT_AUDIENCE before startup. The default localhost URLs do not provision an issuer. Set TOKEN in the client shell to a valid access token and USER_ID to its UUID subject. The service checks that subject on both hold and confirmation, including payment retries. Missing credentials return 401, a mismatched hold user returns 403 and another user's booking returns 404.

## HTTP contract

| Method and path | Result |
|---|---|
| GET /actuator/health | Service and dependency health |
| GET /api/v1/events | Events in start order, UTC timestamps |
| GET /api/v1/events/{eventId}/seats | Seat UUID, label, price in USD and AVAILABLE, HELD or CONFIRMED |
| POST /api/v1/bookings/hold | 201 with bookingId, status, amount, expiresAt and null paymentId |
| POST /api/v1/bookings/{bookingId}/confirm | 200 with CONFIRMED, paymentId and null expiresAt, including retries |

Hold requires eventId, userId and 1–100 distinct seat UUIDs from that event. Confirmation requires an Idempotency-Key of 1–128 visible ASCII characters without spaces. Send X-Correlation-ID to trace a request or read the generated value in the response headers.

### Try a fresh seat

These examples use Bash, curl and jq. Reuse the same booking ID for retries. For a second purchase choose another seat and key.

```bash
api=http://localhost:8080/api/v1
curl -fsS http://localhost:8080/actuator/health
curl -fsS "$api/events"
curl -fsS "$api/events/10000000-0000-0000-0000-000000000001/seats"
receipt=$(curl -fsS "$api/bookings/hold" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d '{
  "eventId":"10000000-0000-0000-0000-000000000001",
  "seatIds":["20000000-0000-0000-0000-000000000001"],
  "userId":"'"$USER_ID"'"
}')
echo "$receipt"
id=$(echo "$receipt" | jq -er .bookingId)
curl -fsS -X POST "$api/bookings/$id/confirm" -H "Authorization: Bearer $TOKEN" -H "Idempotency-Key: checkout-$id"
```

Errors use application/problem+json. Expect 400 for invalid inputs or wrong-event seats, 404 for unknown events or bookings, 409 for allocation or payment-key conflicts, 410 for expired holds, 503 for storage or simulated gateway failure and 500 for unexpected errors. After uncertain payment outcomes retry the same booking and key.

## Spring Boot 4 verification

The [final local run](benchmarks/2027-01-02-final.json) completed **158,896 requests with zero unexpected HTTP results** across two replicas. Each replica handled 250 of the 500 customers contending for one seat. One hold succeeded and 499 requests returned HTTP 409. PostgreSQL recorded one active allocation. In a separate race, 100 confirmation requests for the same booking produced one simulated payment. Both schedulers saw the same three expired bookings. The final database counts matched at 9,597 confirmed bookings, distinct active seats, active allocations and payments.

### Earlier candidate

The [4.2.1 candidate benchmark](benchmarks/2027-01-02-boot-4.2.1.json) recorded 157,910 requests and no unexpected HTTP results. Two replicas each handled 250 contenders for one seat. One hold succeeded, 499 requests received 409 and SQL confirmed one active allocation. The 500-user p95 was 3.13 seconds versus 2.48 seconds in the [3.5.16 run](benchmarks/2027-01-02-boot-3.5.16.json). These single runs do not establish the cause of the difference. The mixed workload completed 9,856 bookings and confirmations.

## Historical performance on Spring Boot 3

Two independent runs recorded **287,482 HTTP requests** with zero unexpected errors. The [first run](benchmarks/2027-01-02.json) recorded 146,249 requests and the [repeat run](benchmarks/2027-01-02-rerun.json) recorded 141,233. Each 500-user race produced one successful hold and 499 conflicts. The table below describes the first run.

The [recorded local benchmark](PERFORMANCE.md) used two application instances, PostgreSQL on tmpfs and a shared Redis service. Across **146,249 requests** the run observed **zero unexpected errors**. Expected 409 responses count toward throughput only in the contention scenarios.

| Workload | Requests | Requests/s | p95 | Outcome |
|---|---:|---:|---:|---|
| Catalog reads | 16,373 | 1,091 | 25.57 ms | Two events |
| Seat availability | 26,530 | 1,768 | 13.82 ms | 20 seats |
| Same seat, 50 users | 50 | 37 | 1,331.50 ms | 1 hold, 49 conflicts |
| Same seat, 100 users | 100 | 91 | 1,030.05 ms | 1 hold, 99 conflicts |
| Same seat, 500 users | 500 | 174 | 2,608.99 ms | 1 hold, 499 conflicts |
| Confirmation retries | 100 | 83 | 1,141.06 ms | 1 simulated payment |
| Mixed reads and writes | 102,596 | 1,710 | 14.74 ms | 9,327 confirmed bookings |

The highest throughput was the seat read workload. A hot seat serializes writers, which explains why its latency is much higher. These single-host measurements do not establish production capacity.

## Testing and CI

With Java 21, Maven and Docker running, execute `mvn clean verify`. Testcontainers provides its own databases and credentials. The [CI workflow](.github/workflows/ci.yml) is configured to check Git history for exposed secrets, cache Maven dependencies, upload Surefire reports for seven days, build the Docker image and check health and OpenAPI on pushes and pull requests. Hosted CI results are pending publication.

### Two instances and performance tests

For two local replicas sharing the usual database and Redis, use the following commands instead of the single-instance startup. This recreates the app with two dynamic loopback ports. It retains the database. Compose 2.24.4+ or newer supports the port override.

```sh
docker compose -f docker-compose.yml -f compose.scale.yml up --build -d --wait
docker compose -f docker-compose.yml -f compose.scale.yml port --index 1 app 8080
docker compose -f docker-compose.yml -f compose.scale.yml port --index 2 app 8080
```

For the isolated benchmark, keep the ordinary single-instance stack running, then run `node scripts/benchmark.mjs` with Node 24 after Maven verification. The runner starts its own two replicas and uses the grafana/k6 container. See [PERFORMANCE.md](PERFORMANCE.md) for methodology, measurements and limitations.

### Verified on January 2, 2027

Windows 11, Java 21 and Docker Engine 29.10.2. A clean Spring Boot 4.2.1 Maven verification started real postgres:16-alpine and redis:7-alpine Testcontainers and built the Spring Boot JAR. Surefire reported **20 passed, 0 failures, 0 errors, 0 skipped** in 25.14 seconds. The original 18 tests remain, with new checks for management access and anonymous confirmation. The 50-user test observed exactly one HTTP 201, 49 HTTP 409 responses and one active allocation.

Spring Boot starts a random-port HTTP server for the tests. No running Compose stack is needed. Reports are in `target/surefire-reports`. The runnable jar is `target/event-ticket-booking-engine-1.0.0.jar`.

The contention test waits for 50 workers, releases them together and collects all HTTP results under a shared deadline. It requires one 201, 49 conflicts and one active database allocation. Worker exceptions fail the test. Other cases cover overlapping groups, rollback, uniqueness, payment replay, competing keys, simulated decline, expiry and stale Redis ownership.

### Repeat the packaged API check

With the main Compose stack running, use Node.js 24 and a recent Compose version supporting `!override` to run the following from the project root. No npm install is required.

```sh
node scripts/compose-smoke.mjs
```

This passed on the same date. It starts a separate Compose project with the built app image, fresh PostgreSQL and Redis containers and a temporary public-key endpoint. The signing key stays in memory. The check verified Actuator, both event reads, anonymous rejection (401), 50 signed hold requests (one 201 and 49 conflicts), confirmation and identical payment replay. It observed AVAILABLE → HELD → CONFIRMED, one active allocation, one simulated payment row and removal of the Redis key. The script tears down its own project and leaves the main database untouched. It does not configure or validate a deployment identity provider.

An optional Windows diagnostic mode, `mvn -DnativeTest=true verify`, expects disposable local PostgreSQL on 55439 (database postgres, role tickets with schema creation rights) and Redis on 56389. It creates a new schema per run and writes fixture keys. Use dedicated test servers only. CI uses Testcontainers.

## Known limitations and next steps

- **Payment simulation.** A real provider needs a durable payment attempt, provider idempotency, reconciliation and an expiry policy for pending charges.
- **Recovery.** Hold creation has no replay key. Add a recovery path for a committed hold whose HTTP response was lost.
- **Scaling.** Multiple workers may select the same expiry batch. Monitor backlog age and test retry backoff for repeatedly failing rows.
- **Operations.** Verify the real identity provider, private data-service networking, TLS, secret rotation, least-privilege roles, rate limits and database restore procedures before deployment.
- **Capacity.** Repeat measurements with persistent disks, a load balancer, separate hosts and a longer workload.

## License

[MIT](LICENSE) © 2027 Rishav Raj
