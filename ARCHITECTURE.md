# Booking architecture

Spring MVC validates requests at the boundary. Bookings owns transaction boundaries. Inventory issues explicit SQL for row locks and payment-key registration alongside JPA queries. EventRepository exposes catalog reads through Spring Data. Flyway owns schema evolution.

## Release architecture

| Boundary | Runtime components | Verification |
|---|---|---|
| HTTP | Java 21, Spring Boot 4.2.1, Spring Framework 7.1.1, Tomcat 11.0.30, Jackson Databind 3.1.9, Springdoc 3.3.1 | Swagger UI, OpenAPI and Actuator each returned HTTP 200 in Compose |
| Identity | Spring Security 7.2.1, stateless JWT authentication | Signed test tokens, ownership checks, anonymous confirmation rejection and restricted management access |
| Storage | PostgreSQL 16, JDBC 42.7.15, Spring Data 4.2.1, Hibernate 7.4.18.Final, Flyway 12.11.0 | Two schema migrations, transactional rollback and unique active allocation tests |
| Leases | Redis 7, Lettuce 7.8.0.RELEASE, Netty 4.2.22.Final | TTL bounds, ownership-safe cleanup and competing expiry workers |

The application runs on Distroless Java 21, Debian 13, as UID/GID 65532. A compiled Java probe checks Actuator on loopback. The deployment retains 11 reported high-severity operating-system findings under review. See [the security record](SECURITY.md) for the scope of that assessment.

## Persistent model

```mermaid
erDiagram
    EVENTS ||--o{ SEATS : offers
    EVENTS ||--o{ BOOKINGS : receives
    BOOKINGS ||--|{ BOOKING_SEATS : includes
    SEATS ||--o{ BOOKING_SEATS : history
    BOOKINGS ||--o| PAYMENT_TRANSACTIONS : settles
    BOOKINGS ||--o{ PAYMENT_KEYS : accepts
    BOOKINGS {
      uuid id PK
      uuid user_id
      decimal amount
      timestamptz expires_at
      string status
    }
    BOOKING_SEATS {
      uuid id PK
      uuid booking_id FK
      uuid seat_id FK
      string status
    }
    PAYMENT_KEYS {
      string request_key PK
      uuid booking_id FK
    }
    PAYMENT_TRANSACTIONS {
      uuid id PK
      uuid booking_id UK
      decimal amount
      timestamptz paid_at
    }
```

One currency (USD) and immutable seat membership simplify settlement. The booking snapshots the sum of catalog prices using BigDecimal. Instants map to timestamptz. The database clock defines eligibility.

```mermaid
stateDiagram-v2
    [*] --> HELD : all seats acquired
    HELD --> CONFIRMED : eligible and payment succeeds
    HELD --> HELD : payment rolls back
    HELD --> EXPIRED : deadline reached and swept
    CONFIRMED --> CONFIRMED : replay
    EXPIRED --> [*]
```

## Allocation

```mermaid
sequenceDiagram
    participant C as Client
    participant S as Service
    participant P as PostgreSQL
    participant R as Redis
    C->>S: Hold group
    S->>P: BEGIN and lock sorted seat rows
    S->>P: Retire expired allocations and check conflicts
    alt Any unavailable
        S->>P: ROLLBACK
        S-->>C: 409
    else Available
        S->>R: SET each owner NX PX with TTL
        S->>P: Insert booking and allocations, commit
        S-->>C: 201 with deadline
    end
```

At PostgreSQL READ COMMITTED, each writer locks all affected seat rows using ORDER BY id FOR UPDATE. UUID comparison happens in PostgreSQL. Confirm and expiry read immutable membership first, then take the same seat locks and finally lock the booking. No workflow locks an existing booking before its seats. Overlapping groups queue in a consistent order. Unrelated groups proceed independently.

After waiting, the holder checks clock_timestamp() and retires expired HELD allocations for the requested seats only. The scheduler completes the old booking and any remaining allocations later. Availability reads ignore overdue holds immediately. The active_seat partial unique index includes HELD and CONFIRMED rows. Expired history stays queryable. A timestamp crossing its deadline does not change index membership, so retiring stale rows before insertion is essential. A conflicting insert rolls back the entire group.

Spring Data Redis uses `SetCondition.ifAbsent()` and millisecond expiration for `SET NX PX`. The default ten-minute lease uses the remaining time to the database deadline. Under the seat lock and after the database proves availability, a leftover owner can be removed by comparing its observed value in Lua before deleting. Acquisition retries are bounded. The booking UUID identifies ownership. A transaction callback registered before the first write removes matching keys on rollback. Confirmation and expiry register cleanup for commit only. A delayed callback cannot delete a replacement owner's key. Redis expiration and database deadlines can differ slightly. PostgreSQL decides all reads and writes.

## Settlement and expiry

```mermaid
sequenceDiagram
    participant C as Client
    participant S as Service
    participant P as PostgreSQL
    participant G as Mock gateway
    participant R as Redis
    C->>S: Confirm with request key
    S->>P: Lock seats then booking, bind request key
    alt Key belongs elsewhere
        S-->>C: 409 after rollback
    else Already paid
        S-->>C: Commit alias and replay receipt
    else Expired
        S-->>C: 410 after rollback
    else Eligible
        S->>P: Stage CONFIRMED transitions
        S->>G: Charge once using booking UUID
        G-->>S: Stable payment UUID
        S->>P: Insert payment and commit
        S->>R: Compare and delete
        S-->>C: 200
    end
```

A unique request key serializes competing inserts even across bookings. INSERT ON CONFLICT DO NOTHING followed by a fresh read checks ownership. Successful aliases persist. Failed attempts roll back their key. A unique booking reference permits one payment row. The mock uses the booking UUID as its payment ID and gateway key. Changing the client key cannot create a second charge on a committed booking.

Confirmation eligibility is decided after acquiring locks and binding the key. A confirmation admitted before the deadline can finish after it. Expiry waits and rechecks state. Each scheduler reads a bounded ordered candidate list and calls a separate transactional method per booking. Multiple instances can select the same candidates safely. This can waste work under heavy backlog. Monitor oldest overdue booking age and consider partitioning candidate selection by booking ID while retaining seat-first locks.

## Failure handling and deployment

### Running two application instances

`compose.scale.yml` scales the same stateless app service to two JVMs with separate loopback ports. Both resolve the same PostgreSQL and Redis service names. Each JVM owns a connection pool and an expiry scheduler. The default configuration permits 32 database connections across the two pools. There is no in-process payment ledger or session affinity. Use a common token issuer and audience across replicas.

The [benchmark](PERFORMANCE.md) uses a separate Compose project, the same application image and two replicas. k6 assigns virtual users alternately to container IPs and compares the resulting request IDs with both application logs. Direct routing avoids dependence on DNS caching. A deployed load balancer would need its own readiness checks, draining and capacity tests.

For the scheduler test, a database session locks the seats across the expiry deadline. Both workers must log the same three candidates before the lock is released. They then serialize through the existing transaction boundary and recheck status. The test checks expired rows and Redis keys, and checks that the fourth, paid booking survives. This deliberately exercises overlapping work without introducing a distributed scheduler lock.

The [final local verification](benchmarks/2027-01-02-final.json) confirmed that both workers saw all three candidates, three bookings expired and no stale hold keys remained. The same run sent 250 contenders to each replica. The single-seat race produced one hold, 499 conflicts and one active allocation. The p95 was 3.18 seconds across those 500 requests. The separate confirmation race recorded 100 successful responses and one payment. These observations cover two JVMs on a single Docker host.

### API documentation

Springdoc generates the controller schemas and paths at runtime. OpenApiConfig supplies examples, operation-specific errors, the Bearer scheme and the Actuator health operation. ApiSecurity permits public documentation reads. Booking writes from Swagger UI follow the same JWT and ownership checks as other clients. Restrict documentation at the network boundary if required.

### Failure recovery and deployment limits

- Database rollback undoes all allocations, keys and payment records in that transaction. An outage during Redis acquisition fails the hold. Cleanup failure after commit leaves a key until TTL or stale-key repair. Loss of Redis data cannot release database ownership.
- The mock charge is the unique payment row flushed in the caller's transaction. Rollback removes it. A retry after a lost commit response returns the same receipt. A real external charge cannot participate in this local transaction and introduces an ambiguous crash window.
- For real payments, persist a pending attempt and transactional outbox before calling a provider. Use the booking UUID as a durable provider idempotency key, reconcile unknown outcomes by provider lookup and signed webhooks, and deduplicate webhook IDs. Define how pending attempts block expiry and when late successes are refunded. Avoid holding database locks across slow network calls.
- Each instance uses a bounded pool, five-second connection acquisition timeout and fifteen-second transaction timeout. Size aggregate pools within PostgreSQL capacity. Hot seats serialize by design. Monitor lock waits, pool saturation, Redis latency, expiry backlog and gateway errors. Structured logs carry a validated correlation ID. Graceful shutdown lets in-flight requests complete.
- Booking writes use stateless OAuth2 JWT authentication and UUID subject ownership checks. Configure the trusted issuer, JWKS endpoint and audience. Before public exposure impose quotas and purchase limits, enforce sales windows, protect management access, use TLS and private networks, replace local credentials with rotated secrets and least-privilege roles, and protect logs and backups. Delegate card handling to a compliant hosted payment provider. Test restore and failover before accepting sales.
