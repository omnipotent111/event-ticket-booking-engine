package com.ticketbooking.service;

import com.ticketbooking.config.Settings;
import com.ticketbooking.repository.Inventory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.slf4j.*;

@Component
public class Expiry {
    private static final Logger log = LoggerFactory.getLogger(Expiry.class);
    private final Inventory db;
    private final Bookings bookings;
    private final Settings settings;

    public Expiry(Inventory db, Bookings bookings, Settings settings) {
        this.db = db;
        this.bookings = bookings;
        this.settings = settings;
    }

    @Scheduled(fixedDelayString="${booking.interval}")
    public void sweep() {
        var due = db.due(settings.batch);
        if (!due.isEmpty()) log.info("Expiry candidates {}", due.size());
        for (var id : due) {
            try { bookings.expire(id); }
            catch (RuntimeException failure) { log.error("Expiry failed for {}", id, failure); }
        }
    }
}
