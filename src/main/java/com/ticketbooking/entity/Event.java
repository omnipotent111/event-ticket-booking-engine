package com.ticketbooking.entity;

import jakarta.persistence.*;
import java.util.UUID;
import java.time.Instant;


@Entity
@Table(name = "events")
public class Event {
    @Id public UUID id;
    public String name;
    public Instant startsAt;
}
