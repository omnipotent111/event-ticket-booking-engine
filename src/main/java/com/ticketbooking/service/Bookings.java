package com.ticketbooking.service;

import com.ticketbooking.config.Settings;
import com.ticketbooking.dto.Api.*;
import com.ticketbooking.entity.*;
import com.ticketbooking.exception.BookingException;
import com.ticketbooking.repository.Inventory;
import com.ticketbooking.repository.EventRepository;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class Bookings {
    private final Inventory db;
    private final EventRepository catalog;
    private final Holds holds;
    private final Settings settings;
    private final MockGateway gateway;

    public Bookings(Inventory db, Holds holds, Settings settings, MockGateway gateway, EventRepository catalog) {
        this.catalog = catalog;
        this.db = db;
        this.holds = holds;
        this.settings = settings;
        this.gateway = gateway;
    }

    @Transactional(readOnly=true)
    public List<Event> events() { return catalog.findAllByOrderByStartsAtAsc(); }

    private void checkEvent(UUID id) {
        if (!catalog.existsById(id)) throw new BookingException(404, "Event not found");
    }

    @Transactional(readOnly=true)
    public List<Availability> seats(UUID id) {
        checkEvent(id);
        return db.seats(id);
    }

    public Receipt hold(Hold request) {
        var ids = request.seatIds();
        if (new HashSet<>(ids).size() != ids.size()) throw new BookingException(400, "Duplicate seats");
        checkEvent(request.eventId());
        var seats = db.lock(ids);
        if (seats.size() != ids.size() || seats.stream().anyMatch(s -> !request.eventId().equals(s.eventId)))
            throw new BookingException(400, "Invalid seats for event");
        var now = db.now();
        if (db.occupied(ids, now)) throw new BookingException(409, "Seat unavailable");

        var b = new Booking();
        b.id = UUID.randomUUID();
        b.eventId = request.eventId();
        b.userId = request.userId();
        b.status = "HELD";
        b.amount = seats.stream().map(s -> s.price).reduce(BigDecimal.ZERO, BigDecimal::add);
        b.expiresAt = now.plus(settings.ttl);
        holds.reserve(ids, b.id, java.time.Duration.between(db.now(), b.expiresAt));
        db.add(b);
        for (var id : ids) {
            var a = new BookingSeat();
            a.id = UUID.randomUUID();
            a.bookingId = b.id;
            a.seatId = id;
            a.status = "HELD";
            db.add(a);
        }
        db.flush();
        if (!db.now().isBefore(b.expiresAt)) throw new BookingException(503, "Hold window elapsed");
        return receipt(b);
    }

    private Receipt receipt(Booking b) {
        boolean paid = b.status.equals("CONFIRMED");
        return new Receipt(b.id, b.status, b.amount, paid ? null : b.expiresAt, paid ? b.id : null);
    }

    public Receipt confirm(UUID id, String key, UUID user) {
        var ids = db.members(id);
        if (ids.isEmpty()) throw new BookingException(404, "Booking not found");
        db.lock(ids);
        var b = db.booking(id);
        if (!user.equals(b.userId)) throw new BookingException(404, "Booking not found");
        if (!db.bind(key, id)) throw new BookingException(409, "Payment key already assigned");
        if (b.status.equals("CONFIRMED")) return receipt(b);
        var now = db.now();
        if (!b.status.equals("HELD") || !now.isBefore(b.expiresAt))
            throw new BookingException(410, "Hold expired");

        if (db.transition(b, "CONFIRMED") != ids.size()) throw new BookingException(409, "Allocation changed");
        gateway.charge(b, now);
        holds.cleanup(ids, id, true);
        return receipt(b);
    }

    public void expire(UUID id) {
        var ids = db.members(id);
        db.lock(ids);
        var b = db.booking(id);
        if (b.status.equals("HELD") && !db.now().isBefore(b.expiresAt)) {
            db.transition(b, "EXPIRED");
            holds.cleanup(ids, id, true);
        }
    }
}
