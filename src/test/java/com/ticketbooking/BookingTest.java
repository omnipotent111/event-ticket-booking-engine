package com.ticketbooking;

import com.ticketbooking.config.Settings;
import com.ticketbooking.dto.Api.Hold;
import com.ticketbooking.service.*;
import tools.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntFunction;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import org.junit.jupiter.api.AfterAll;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.web.client.RestClient;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, properties="booking.interval=300ms")
class BookingTest {
    static final UUID USER = UUID.randomUUID();
    static RSAKey key;
    static HttpServer issuer;

    static void configureIssuer(DynamicPropertyRegistry registry) throws Exception {
        key = new RSAKeyGenerator(2048).keyID("test").generate();
        issuer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var jwks = new JWKSet(key.toPublicJWK()).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        issuer.createContext("/keys", exchange -> {
            try (exchange) {
                exchange.getResponseHeaders().set("Content-Type","application/json");
                exchange.sendResponseHeaders(200,jwks.length);
                exchange.getResponseBody().write(jwks);
            }
        });
        issuer.start();
        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri",
            () -> "http://127.0.0.1:"+issuer.getAddress().getPort()+"/keys");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", () -> "https://issuer.test");
        registry.add("spring.security.oauth2.resourceserver.jwt.audiences", () -> "ticket-booking");
    }

    @AfterAll static void closeIssuer() { if (issuer != null) issuer.stop(0); }

    HttpHeaders headers(UUID user) {
        var headers = new HttpHeaders();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(), new JWTClaimsSet.Builder()
            .issuer("https://issuer.test").audience("ticket-booking")
            .subject(user.toString()).expirationTime(new Date(System.currentTimeMillis()+120000)).build());
        try { jwt.sign(new RSASSASigner(key)); }
        catch (JOSEException e) { throw new AssertionError(e); }
        headers.setBearerAuth(jwt.serialize());
        return headers;
    }
    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws Exception {
        configureIssuer(registry);
        if (Boolean.getBoolean("nativeTest")) {
            String schema = "test" + System.nanoTime();
            registry.add("spring.datasource.url", () -> "jdbc:postgresql://127.0.0.1:55439/postgres?currentSchema="+schema);
            registry.add("spring.flyway.schemas", () -> schema);
            registry.add("spring.data.redis.port", () -> 56389);
            registry.add("spring.data.redis.host", () -> "127.0.0.1");
            registry.add("spring.datasource.username", () -> "tickets");
            return;
        }
        var pg = new PostgreSQLContainer("postgres:16-alpine");
        var redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
        pg.start();
        redis.start();
        registry.add("spring.datasource.url", pg::getJdbcUrl);
        registry.add("spring.datasource.username", pg::getUsername);
        registry.add("spring.datasource.password", pg::getPassword);
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
    }

    private RestClient http;

    @BeforeEach
    void connect(@LocalServerPort int port) {
        http = RestClient.builder().baseUrl("http://127.0.0.1:" + port)
            // Preserve error responses for explicit HTTP status and problem-body assertions.
            .defaultStatusHandler(HttpStatusCode::isError, (request, response) -> {})
            .build();
    }
    @Autowired JdbcTemplate sql;
    @Autowired StringRedisTemplate redis;
    @Autowired Bookings bookings;
    @Autowired TransactionTemplate tx;
    @Autowired Settings settings;
    @Autowired Holds holds;

    UUID second(int seat) {
        return bookings.hold(new Hold(UUID.fromString("10000000-0000-0000-0000-000000000002"),
            List.of(seat(seat)),USER)).bookingId();
    }

    @Test void managementAccessPolicy() {
        var health = http.get().uri("/actuator/health").retrieve().toEntity(JsonNode.class);
        assertThat(health.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(health.getBody().path("status").asString()).isEqualTo("UP");
        assertThat(health.getBody().has("components")).isFalse();
        assertThat(health.getBody().has("details")).isFalse();
        assertThat(http.get().uri("/actuator").retrieve().toBodilessEntity().getStatusCode())
            .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test void anonymousConfirmationCannotSettle() {
        var id = second(26);
        var headers = new HttpHeaders();
        headers.set("Idempotency-Key", "anonymous-confirm");
        var response = http.post().uri(API+"bookings/"+id+"/confirm").headers(h -> h.addAll(headers))
            .retrieve().toEntity(String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(sql.queryForObject("select status from bookings where id=?", String.class, id)).isEqualTo("HELD");
        assertThat(sql.queryForObject("select count(*) from payment_keys where booking_id=?", Integer.class,id)).isZero();
        assertThat(sql.queryForObject("select count(*) from payment_transactions where booking_id=?", Integer.class,id)).isZero();
    }

    @Test void authenticatedOwnership() {
        var other = UUID.randomUUID();
        var url = API+"bookings/hold";
        var anonymous = http.post().uri(url).body(request(13)).retrieve().toEntity(String.class);
        assertThat(anonymous.getStatusCode().value()).isEqualTo(401);
        assertThat(anonymous.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(anonymous.getHeaders().getFirst("X-Correlation-ID")).isNotBlank();
        assertThat(http.post().uri(url).headers(h -> h.addAll(headers(other))).body(request(13)).retrieve().toEntity(String.class)
            .getStatusCode().value()).isEqualTo(403);
        assertThat(active(13)).isZero();
        var id = second(22);
        assertThat(payAs(id,"private",other).getStatusCode().value()).isEqualTo(404);
        assertThat(sql.queryForObject("select count(*) from payment_keys where booking_id=?",Integer.class,id)).isZero();
        assertThat(pay(id,"private").getStatusCode().value()).isEqualTo(200);
        assertThat(payAs(id,"private",other).getStatusCode().value()).isEqualTo(404);
    }

    @Test void chargeRollsBackWithConfirmation() {
        var id = second(23);
        String count = "select count(*) from payment_transactions where booking_id=?";
        tx.executeWithoutResult(t -> {
            bookings.confirm(id,"rolled-back",USER);
            assertThat(sql.queryForObject(count,Integer.class,id)).isOne();
            t.setRollbackOnly();
        });
        assertThat(sql.queryForObject(count,Integer.class,id)).isZero();
        assertThat(sql.queryForObject("select count(*) from payment_keys where booking_id=?",Integer.class,id)).isZero();
        assertThat(sql.queryForObject("select status from booking_seats where booking_id=?",String.class,id)).isEqualTo("HELD");
        assertThat(redis.opsForValue().get("hold:"+seat(23))).isEqualTo(id.toString());
        assertThat(pay(id,"after-rollback").getStatusCode().value()).isEqualTo(200);
        assertThat(sql.queryForObject(count,Integer.class,id)).isOne();
    }

    @Test void delayedCleanupCannotRemoveReplacement() {
        var owner = second(24);
        tx.executeWithoutResult(t -> holds.cleanup(List.of(seat(24)),UUID.randomUUID(),true));
        assertThat(redis.opsForValue().get("hold:"+seat(24))).isEqualTo(owner.toString());
        assertThat(redis.getExpire("hold:"+seat(24),TimeUnit.MILLISECONDS)).isBetween(1L,600000L);
    }

    @Test void concurrentExpiryWorkersAndConfirmation() throws Exception {
        var id = second(25);
        sql.update("update bookings set expires_at=now()-interval '1 minute' where id=?",id);
        assertThat(race(3,i -> {
            if (i == 0) return pay(id,"expired-race").getStatusCode().value();
            bookings.expire(id);
            return 0;
        })).containsExactlyInAnyOrder(410,0,0);
        assertThat(active(25)).isZero();
        assertThat(sql.queryForObject("select count(*) from payment_transactions where booking_id=?",Integer.class,id)).isZero();
    }

    static final UUID EVENT = UUID.fromString("10000000-0000-0000-0000-000000000001");
    static final String API = "/api/v1/";
    static UUID seat(int i) { return UUID.fromString("20000000-0000-0000-0000-%012d".formatted(i)); }
    Hold request(int... ids) {
        return new Hold(EVENT, Arrays.stream(ids).mapToObj(BookingTest::seat).toList(), USER);
    }
    ResponseEntity<JsonNode> post(Hold hold) {
        return http.post().uri(API+"bookings/hold").headers(h -> h.addAll(headers(hold.userId())))
            .body(hold).retrieve().toEntity(JsonNode.class);
    }
    int hold(int... ids) { return post(request(ids)).getStatusCode().value(); }
    UUID create(int... seats) {
        var response = post(request(seats));
        assertThat(response.getStatusCode().value()).isEqualTo(201);
        return UUID.fromString(response.getBody().get("bookingId").asString());
    }
    ResponseEntity<JsonNode> pay(UUID id, String key) {
        return payAs(id,key,USER);
    }
    ResponseEntity<JsonNode> payAs(UUID id, String key, UUID user) {
        var headers = headers(user);
        if (key != null) headers.set("Idempotency-Key", key);
        return http.post().uri(API+"bookings/"+id+"/confirm").headers(h -> h.addAll(headers))
            .retrieve().toEntity(JsonNode.class);
    }
    int active(int i) {
        return sql.queryForObject("select count(*) from booking_seats where seat_id=? and status in ('HELD','CONFIRMED')",
            Integer.class, seat(i));
    }
    String status(int i) {
        var result = http.get().uri(API+"events/"+EVENT+"/seats").retrieve().toEntity(JsonNode.class);
        assertThat(result.getHeaders().getFirst("X-Correlation-ID")).isNotBlank();
        assertThat(result.getBody().size()).isEqualTo(20);
        return result.getBody().get(i-1).get("status").asString();
    }
    List<Integer> race(int n, IntFunction<Integer> action) throws Exception {
        var pool = Executors.newFixedThreadPool(n);
        var ready = new CountDownLatch(n);
        var start = new CountDownLatch(1);
        try {
            var tasks = IntStream.range(0,n).mapToObj(i -> pool.submit(() -> {
                ready.countDown();
                start.await();
                return action.apply(i);
            })).toList();
            assertThat(ready.await(10,TimeUnit.SECONDS)).isTrue();
            long end = System.nanoTime()+TimeUnit.SECONDS.toNanos(40);
            start.countDown();
            List<Integer> codes = new ArrayList<>();
            for (var task : tasks) codes.add(task.get(end-System.nanoTime(),TimeUnit.NANOSECONDS));
            return codes;
        } finally {
            pool.shutdownNow();
            assertThat(pool.awaitTermination(5,TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test void openApiAndSwagger() {
        var spec = http.get().uri("/v3/api-docs").retrieve().body(JsonNode.class);
        assertThat(spec.at("/components/securitySchemes/bearerAuth/scheme").asString()).isEqualTo("bearer");
        var paths = spec.path("paths");
        assertThat(paths.size()).isEqualTo(5);
        for (var path : List.of("events","events/{id}/seats")) {
            var read = paths.path(API+path).path("get");
            assertThat(read.has("security")).isFalse();
            assertThat(read.at("/responses/200/content/application~1json/example").isArray()).isTrue();
        }
        for (var path : List.of("bookings/hold","bookings/{id}/confirm")) {
            var write = paths.path(API+path).path("post");
            assertThat(write.at("/security/0/bearerAuth").isArray()).isTrue();
            assertThat(write.at("/responses/409/content/application~1problem+json/example/status").asInt()).isEqualTo(409);
        }
        assertThat(paths.path(API+"bookings/hold").at("/post/requestBody/content/application~1json/example/seatIds").size()).isOne();
        assertThat(paths.path(API+"bookings/{id}/confirm").at("/post/responses/410").isObject()).isTrue();
        assertThat(http.get().uri("/swagger-ui/index.html").retrieve().body(String.class)).contains("Swagger UI");
        assertThat(http.get().uri("/v3/api-docs/swagger-config").retrieve().body(JsonNode.class).path("url").asString()).isEqualTo("/v3/api-docs");
    }

    @Test void catalogAndHealth() {
        assertThat(http.get().uri(API+"events").retrieve().body(JsonNode.class).size()).isEqualTo(2);
        assertThat(http.get().uri("/actuator/health").retrieve().body(JsonNode.class).path("status").asString()).isEqualTo("UP");
    }

    @Test void competingKey() throws Exception {
        var ids = List.of(create(19), create(20));
        assertThat(race(2, i -> pay(ids.get(i),"shared").getStatusCode().value()))
            .containsExactlyInAnyOrder(200,409);
    }

    @Test void fiftyUsers() throws Exception {
        var results = race(50, i -> post(new Hold(EVENT,List.of(seat(1)),new UUID(0,i+1))).getStatusCode().value());
        assertThat(Collections.frequency(results,201)).isOne();
        assertThat(Collections.frequency(results,409)).isEqualTo(49);
        assertThat(active(1)).isOne();
    }

    @Test void atomic() {
        create(2);
        assertThat(hold(3,2)).isEqualTo(409);
        assertThat(active(3)).isZero();
        assertThat(status(3)).isEqualTo("AVAILABLE");
    }

    @Test void overlap() throws Exception {
        assertThat(race(2,i -> i==0 ? hold(4,5,6) : hold(7,6,5))).containsExactlyInAnyOrder(201,409);
        assertThat(active(4)+active(7)).isOne();
        assertThat(active(5)).isOne();
        assertThat(active(6)).isOne();
        assertThat(sql.queryForObject("select count(distinct booking_id) from booking_seats where seat_id in (?,?,?,?)",
            Integer.class, seat(4),seat(5),seat(6),seat(7))).isOne();
    }

    @Test void retries() {
        var id = create(8,9);
        assertThat(status(8)).isEqualTo("HELD");
        assertThat(pay(id,null).getStatusCode().value()).isEqualTo(400);
        assertThat(pay(id,"invalid key").getStatusCode().value()).isEqualTo(400);
        var first = pay(id,"first");
        assertThat(first.getStatusCode().value()).isEqualTo(200);
        assertThat(pay(id,"first").getBody()).isEqualTo(first.getBody());
        assertThat(pay(id,"alias").getBody()).isEqualTo(first.getBody());
        assertThat(pay(create(10),"alias").getStatusCode().value()).isEqualTo(409);
        assertThat(status(9)).isEqualTo("CONFIRMED");
        assertThat(redis.hasKey("hold:"+seat(8))).isFalse();
    }

    @Test void concurrentPayment() throws Exception {
        var id = create(11);
        assertThat(race(12,i -> pay(id,"parallel"+i%4).getStatusCode().value())).containsOnly(200);
        assertThat(sql.queryForObject("select count(*) from payment_keys where booking_id=?",Integer.class,id)).isEqualTo(4);
        assertThat(sql.queryForObject("select count(*) from payment_transactions where booking_id=?",Integer.class,id)).isOne();
    }

    @Test void expiresAutomatically() {
        var id = create(12);
        sql.update("update bookings set expires_at=now()-interval '1 minute' where id=?",id);
        assertThat(status(12)).isEqualTo("AVAILABLE");
        assertThat(pay(id,"late").getStatusCode().value()).isEqualTo(410);
        await().atMost(Duration.ofSeconds(8)).untilAsserted(() -> {
            assertThat(active(12)).isZero();
            assertThat(sql.queryForObject("select status from bookings where id=?",String.class,id)).isEqualTo("EXPIRED");
            assertThat(redis.hasKey("hold:"+seat(12))).isFalse();
        });
    }

    @Test void invalid() {
        assertThat(hold(13,13)).isEqualTo(400);
        assertThat(hold(21)).isEqualTo(400);
        assertThat(hold(99)).isEqualTo(400);
        assertThat(hold()).isEqualTo(400);
        assertThat(post(new Hold(UUID.randomUUID(),List.of(seat(13)),USER)).getStatusCode().value()).isEqualTo(404);
    }

    @Test void rollback() {
        tx.executeWithoutResult(t -> {
            bookings.hold(request(14));
            assertThat(redis.hasKey("hold:"+seat(14))).isTrue();
            t.setRollbackOnly();
        });
        assertThat(redis.hasKey("hold:"+seat(14))).isFalse();
        assertThat(active(14)).isZero();
    }

    @Test void uniqueIndex() {
        create(15);
        var other = create(16);
        assertThatThrownBy(() -> sql.update("insert into booking_seats values (gen_random_uuid(),?,?,'CONFIRMED')",
            other,seat(15))).isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("active_seat");
    }

    @Test void declineAndRetry() {
        var id = create(17);
        settings.decline = true;
        try { assertThat(pay(id,"retry").getStatusCode().value()).isEqualTo(503); }
        finally { settings.decline = false; }
        assertThat(status(17)).isEqualTo("HELD");
        assertThat(pay(id,"retry").getStatusCode().value()).isEqualTo(200);
    }

    @Test void staleOwner() {
        String key = "hold:"+seat(18);
        redis.opsForValue().set(key,"orphan",Duration.ofMinutes(2));
        var old = create(18);
        var next = tx.execute(t -> {
            // The scheduler cannot see the changed deadline until replacement commits.
            sql.update("update bookings set expires_at=now()-interval '1 minute' where id=?",old);
            return bookings.hold(request(18)).bookingId();
        });
        bookings.expire(old);
        assertThat(redis.opsForValue().get(key)).isEqualTo(next.toString());
    }
}
