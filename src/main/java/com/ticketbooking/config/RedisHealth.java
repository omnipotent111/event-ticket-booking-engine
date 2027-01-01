package com.ticketbooking.config;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.stereotype.Component;

// PING also works with restricted Redis ACLs that disallow server INFO.
@Component("redisHealthIndicator")
public class RedisHealth implements HealthIndicator {
    private final RedisConnectionFactory connections;

    public RedisHealth(RedisConnectionFactory connections) {
        this.connections = connections;
    }

    @Override
    public Health health() {
        try (var connection = connections.getConnection()) {
            return "PONG".equals(connection.ping()) ? Health.up().build() : Health.down().build();
        } catch (RuntimeException unavailable) {
            return Health.down().build();
        }
    }
}
