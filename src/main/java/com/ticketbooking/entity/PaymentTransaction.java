package com.ticketbooking.entity;

import jakarta.persistence.*;
import java.util.UUID;
import java.time.Instant;
import java.math.BigDecimal;

@Entity
@Table(name = "payment_transactions")
public class PaymentTransaction {
    @Id public UUID id;
    public UUID bookingId;
    public BigDecimal amount;
    public Instant paidAt;
}
