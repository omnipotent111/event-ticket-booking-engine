package com.ticketbooking.entity;

import jakarta.persistence.*;
import java.util.UUID;

import java.math.BigDecimal;

@Entity
@Table(name = "seats")
public class Seat {
    @Id public UUID id;
    public UUID eventId;
    public String label;
    public BigDecimal price;
}
