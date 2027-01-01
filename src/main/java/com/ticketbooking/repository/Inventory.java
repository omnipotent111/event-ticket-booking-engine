package com.ticketbooking.repository;

import com.ticketbooking.entity.*;
import com.ticketbooking.dto.Api.Availability;
import jakarta.persistence.*;
import java.util.*;
import java.time.Instant;
import java.time.OffsetDateTime;
import org.springframework.stereotype.Repository;

@Repository
public class Inventory {
    @PersistenceContext private EntityManager em;

    public Instant now() {
        return em.unwrap(org.hibernate.Session.class).doReturningWork(connection -> {
            try (var statement = connection.prepareStatement("select clock_timestamp()");
                 var rs = statement.executeQuery()) {
                rs.next();
                return rs.getObject(1, OffsetDateTime.class).toInstant();
            }
        });
    }

    public void add(Object row) { em.persist(row); }
    public void flush() { em.flush(); }

    public List<Availability> seats(UUID event) {
        return em.createQuery("""
            select new com.ticketbooking.dto.Api$Availability(s.id,s.label,s.price,
              case when a.status='CONFIRMED' then 'CONFIRMED'
                   when b.expiresAt > current_timestamp then 'HELD' else 'AVAILABLE' end)
            from Seat s left join BookingSeat a on s.id=a.seatId and a.status in ('HELD','CONFIRMED')
            left join Booking b on b.id=a.bookingId where s.eventId=:event order by s.id
            """, Availability.class).setParameter("event", event).getResultList();
    }

    @SuppressWarnings("unchecked")
    public List<Seat> lock(List<UUID> ids) {
        return em.createNativeQuery("select * from seats where id in (:ids) order by id for update", Seat.class)
            .setParameter("ids", ids).getResultList();
    }

    public List<UUID> members(UUID booking) {
        return em.createQuery("select seatId from BookingSeat where bookingId=:id", UUID.class)
            .setParameter("id", booking).getResultList();
    }

    public Booking booking(UUID id) { return em.find(Booking.class, id, LockModeType.PESSIMISTIC_WRITE); }

    public List<UUID> due(int limit) {
        return em.createQuery("""
            select id from Booking where status='HELD' and expiresAt<=current_timestamp order by expiresAt,id
            """, UUID.class).setMaxResults(limit).getResultList();
    }

    public boolean occupied(List<UUID> ids, Instant now) {
        em.createQuery("""
            update BookingSeat set status='EXPIRED' where seatId in :ids and status='HELD'
            and bookingId in (select id from Booking where expiresAt<=:now and status='HELD')
            """).setParameter("ids", ids).setParameter("now", now).executeUpdate();
        return !em.createQuery("""
            select id from BookingSeat where seatId in :ids and status in ('HELD','CONFIRMED')
            """, UUID.class).setParameter("ids",ids).setMaxResults(1).getResultList().isEmpty();
    }

    public int transition(Booking b, String state) {
        b.status = state;
        return em.createQuery("update BookingSeat set status=:state where bookingId=:id and status='HELD'")
            .setParameter("state",state).setParameter("id",b.id).executeUpdate();
    }

    public boolean bind(String key, UUID id) {
        em.createNativeQuery("""
            insert into payment_keys(request_key,booking_id) values (:key,:id) on conflict do nothing
            """).setParameter("key",key).setParameter("id",id).executeUpdate();
        return id.equals(em.createNativeQuery("select booking_id from payment_keys where request_key=:key")
            .setParameter("key",key).getSingleResult());
    }
}
