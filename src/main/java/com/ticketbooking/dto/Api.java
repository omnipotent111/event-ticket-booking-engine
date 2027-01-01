package com.ticketbooking.dto;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

public class Api {
    public record Hold(@NotNull UUID eventId, @NotEmpty @Size(max=100) List<@NotNull UUID> seatIds,
                       @NotNull UUID userId) {}
    public record Availability(UUID id, String label, BigDecimal price, String status) {}
    public record Receipt(UUID bookingId, String status, BigDecimal amount, Instant expiresAt, UUID paymentId) {}
}
