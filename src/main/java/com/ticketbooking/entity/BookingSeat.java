package com.ticketbooking.entity;

import jakarta.persistence.*;
import java.util.UUID;



@Entity
@Table(name = "booking_seats")
public class BookingSeat {
    @Id public UUID id;
    public UUID bookingId;
    public UUID seatId;
    public String status;
}
