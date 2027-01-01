package com.ticketbooking.entity;

import jakarta.persistence.*;
import java.util.UUID;
import java.time.Instant;
import java.math.BigDecimal;

@Entity
@Table(name = "bookings")
public class Booking {
    @Id public UUID id;
    public UUID eventId;
    public UUID userId;
    public BigDecimal amount;
    public Instant expiresAt;
    public String status;
}
