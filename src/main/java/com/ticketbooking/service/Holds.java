package com.ticketbooking.service;

import java.util.*;
import java.time.Duration;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.types.Expiration;
import org.springframework.data.redis.connection.RedisStringCommands.SetOption;
import static java.nio.charset.StandardCharsets.UTF_8;
import org.slf4j.*;
import org.springframework.stereotype.Component;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.transaction.support.*;
import com.ticketbooking.exception.BookingException;

@Component
public class Holds {
    private static final Logger log = LoggerFactory.getLogger(Holds.class);
    private static final DefaultRedisScript<Long> DELETE = new DefaultRedisScript<>("""
        if redis.call('get',KEYS[1]) == ARGV[1] then return redis.call('del',KEYS[1]) end
        return 0
        """, Long.class);
    private final StringRedisTemplate redis;

    public Holds(StringRedisTemplate redis) { this.redis = redis; }

    private void remove(String key, String owner) {
        redis.execute(DELETE, List.of(key), owner);
    }

    // Called only after locking and proving availability in PostgreSQL.
    public void reserve(List<UUID> seats, UUID booking, Duration ttl) {
        cleanup(seats, booking, false);
        String owner = booking.toString();
        long start = System.nanoTime();
        for (var seat : seats) {
            String key = "hold:" + seat;
            for (int attempt = 0; ; attempt++) {
                long remaining = ttl.minusNanos(System.nanoTime() - start).toMillis();
                if (remaining <= 0) throw new BookingException(503, "Hold window elapsed");
                Boolean acquired = redis.execute((RedisCallback<Boolean>) connection ->
                    connection.stringCommands().set(key.getBytes(UTF_8), owner.getBytes(UTF_8),
                        Expiration.milliseconds(remaining), SetOption.SET_IF_ABSENT));
                if (Boolean.TRUE.equals(acquired)) break;
                if (attempt == 2) throw new BookingException(503, "Hold storage busy");
                String stale = redis.opsForValue().get(key);
                if (stale != null) remove(key, stale);
            }
        }
    }

    public void cleanup(List<UUID> seats, UUID booking, boolean onCommit) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            public void afterCompletion(int status) {
                if (status != (onCommit ? STATUS_COMMITTED : STATUS_ROLLED_BACK)) return;
                for (var seat : seats) {
                    try { remove("hold:" + seat, booking.toString()); }
                    catch (RuntimeException failure) {
                        log.warn("Redis cleanup deferred to TTL for seat {}", seat);
                        break;
                    }
                }
            }
        });
    }
}
