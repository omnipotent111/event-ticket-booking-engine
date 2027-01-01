package com.ticketbooking.repository;

import com.ticketbooking.entity.Event;
import java.util.List;
import java.util.UUID;
import org.springframework.data.repository.Repository;

public interface EventRepository extends Repository<Event, UUID> {
    List<Event> findAllByOrderByStartsAtAsc();
    boolean existsById(UUID id);
}
