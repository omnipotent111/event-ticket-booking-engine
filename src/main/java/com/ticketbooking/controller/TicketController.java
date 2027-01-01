package com.ticketbooking.controller;

import com.ticketbooking.dto.Api.*;
import com.ticketbooking.entity.Event;
import com.ticketbooking.service.Bookings;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import com.ticketbooking.exception.BookingException;
import io.swagger.v3.oas.annotations.Parameter;

@RestController
@RequestMapping("/api/v1")
public class TicketController {
    private final Bookings bookings;

    public TicketController(Bookings bookings) { this.bookings = bookings; }

    @GetMapping("/events")
    public List<Event> events() { return bookings.events(); }

    @GetMapping("/events/{id}/seats")
    public List<Availability> seats(@PathVariable UUID id) { return bookings.seats(id); }

    @PostMapping("/bookings/hold")
    @ResponseStatus(HttpStatus.CREATED)
    public Receipt hold(@Valid @RequestBody Hold request, @Parameter(hidden=true) @AuthenticationPrincipal Jwt jwt) {
        if (!subject(jwt).equals(request.userId())) throw new BookingException(403, "User mismatch");
        return bookings.hold(request);
    }

    private UUID subject(Jwt jwt) {
        String sub = jwt.getSubject();
        if (sub == null || !sub.matches("(?i)[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}"))
            throw new BookingException(403, "UUID subject required");
        return UUID.fromString(sub);
    }

    @PostMapping("/bookings/{id}/confirm")
    public Receipt confirm(@PathVariable UUID id, @Parameter(hidden=true) @AuthenticationPrincipal Jwt jwt,
            @RequestHeader("Idempotency-Key") @Pattern(regexp="[!-~]{1,128}") String key) {
        return bookings.confirm(id, key, subject(jwt));
    }
}
