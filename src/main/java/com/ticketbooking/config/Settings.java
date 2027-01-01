package com.ticketbooking.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;
import jakarta.validation.constraints.*;

@Component
@Validated
@ConfigurationProperties("booking")
public class Settings {
    @Min(1) @Max(1000) public int batch;
    public Duration ttl;
    public boolean decline;
    public void setBatch(int value) { batch = value; }
    public void setTtl(Duration value) {
        if (value.toMillis() < 1) throw new IllegalArgumentException("Positive TTL required");
        ttl = value;
    }
    public void setDecline(boolean value) { decline = value; }
}
