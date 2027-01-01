package com.ticketbooking.service;

import com.ticketbooking.config.Settings;
import com.ticketbooking.entity.Booking;
import com.ticketbooking.entity.PaymentTransaction;
import com.ticketbooking.exception.BookingException;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class MockGateway {
    private final Settings settings;
    private final EntityManager em;

    public MockGateway(Settings settings, EntityManager em) {
        this.settings = settings;
        this.em = em;
    }

    // The payment row IS the simulated charge. It shares the caller's commit outcome.
    @Transactional(propagation = Propagation.MANDATORY)
    public void charge(Booking booking, Instant now) {
        if (settings.decline) throw new BookingException(503, "Mock payment declined");
        var payment = new PaymentTransaction();
        payment.id = booking.id;
        payment.amount = booking.amount;
        payment.bookingId = booking.id;
        payment.paidAt = now;
        em.persist(payment);
        em.flush();
    }
}
