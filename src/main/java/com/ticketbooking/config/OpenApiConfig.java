package com.ticketbooking.config;

import io.swagger.v3.oas.models.*;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.*;
import io.swagger.v3.oas.models.responses.*;
import io.swagger.v3.oas.models.security.*;
import java.util.*;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;

@Configuration
public class OpenApiConfig {
    private static final String EVENT = "10000000-0000-0000-0000-000000000001";
    private static final String SEAT = "20000000-0000-0000-0000-000000000001";
    private static final String BOOKING = "40000000-0000-0000-0000-000000000001";
    private static final String JSON = "application/json";

    @Bean
    OpenAPI tickets() {
        return new OpenAPI().info(new Info().title("Event Ticket Booking").version("v1")
            .description("Prices in USD. Times in UTC. Use the UUID subject of your bearer token as userId."))
            .components(new Components().addSecuritySchemes("bearerAuth",
                new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")
                    .description("RS256 access token from the configured issuer, with the configured audience.")));
    }

    @Bean
    OpenApiCustomizer examples() {
        return api -> {
            var paths = api.getPaths();
            var events = paths.get("/api/v1/events").getGet();
            describe(events, "List events by start time", "200", List.of(Map.of("id", EVENT,
                "name", "Midnight Jazz", "startsAt", "2035-04-01T18:00:00Z")));
            var seats = paths.get("/api/v1/events/{id}/seats").getGet();
            seats.getParameters().getFirst().setExample(EVENT);
            describe(seats, "List seats with live availability", "200", List.of(Map.of(
                "id", SEAT, "label", "A1", "price", 45.00, "status", "AVAILABLE")), 400, 404);
            seats.setDescription("Status is AVAILABLE, HELD or CONFIRMED. Expired holds appear available.");

            var hold = paths.get("/api/v1/bookings/hold").getPost();
            hold.getRequestBody().getContent().get(JSON).setExample(Map.of("eventId", EVENT,
                "seatIds", List.of(SEAT), "userId", "30000000-0000-0000-0000-000000000001"));
            hold.setDescription("Reserve 1 to 100 distinct seats atomically. Replace userId with your token subject.");
            var receipt = new LinkedHashMap<String,Object>();
            receipt.put("bookingId", BOOKING);
            receipt.put("amount", 45.00);
            receipt.put("status", "HELD");
            receipt.put("expiresAt", "2035-03-01T12:10:00Z");
            receipt.put("paymentId", null);
            describe(hold, "Hold seats", "201", receipt, 400, 401, 403, 404, 409);

            var confirm = paths.get("/api/v1/bookings/{id}/confirm").getPost();
            confirm.getParameters().forEach(p -> p.setExample("id".equals(p.getName()) ? BOOKING : "checkout-001"));
            confirm.setDescription("Use the bookingId from hold. No body. Replay with the same key returns the original receipt.");
            var paid = new LinkedHashMap<>(receipt);
            paid.put("status", "CONFIRMED");
            paid.put("expiresAt", null);
            paid.put("paymentId", BOOKING);
            describe(confirm, "Confirm and simulate payment", "200", paid, 400, 401, 403, 404, 409, 410);
            for (var op : List.of(hold, confirm)) op.addSecurityItem(new SecurityRequirement().addList("bearerAuth"));

            var health = new Operation().responses(new ApiResponses()).operationId("health").summary("Check application and dependency health");
            for (int code : List.of(200,503)) {
                String state = code == 200 ? "UP" : "DOWN";
                health.getResponses().addApiResponse(String.valueOf(code), new ApiResponse().description(state).content(new Content()
                    .addMediaType("application/vnd.spring-boot.actuator.v3+json",
                        new MediaType().schema(new ObjectSchema()).example(Map.of("status", state)))));
            }
            paths.addPathItem("/actuator/health", new PathItem().get(health));
        };
    }

    private void describe(Operation op, String summary, String code, Object example, int... errors) {
        op.setSummary(summary);
        var response = op.getResponses().get(code);
        response.setDescription(summary);
        var media = response.getContent().values().iterator().next();
        response.setContent(new Content().addMediaType(JSON, media.example(example)));
        for (int status : errors) error(op, status);
        error(op, 500);
        error(op, 503);
    }

    private void error(Operation op, int status) {
        String detail = switch (status) {
            case 400 -> "Invalid path, request fields or header";
            case 401 -> "Valid bearer token required";
            case 403 -> "UUID subject required or user mismatch";
            case 404 -> "Resource not found for this caller";
            case 409 -> "Seat unavailable or payment key already assigned";
            case 410 -> "Hold expired";
            case 503 -> "Dependency unavailable or simulated payment declined";
            default -> "Request failed";
        };
        op.getResponses().addApiResponse(String.valueOf(status), new ApiResponse().description(detail).content(new Content()
            .addMediaType("application/problem+json", new MediaType().schema(new ObjectSchema())
                .example(Map.of("type","about:blank", "title",HttpStatus.valueOf(status).getReasonPhrase(),
                    "status",status,"detail",detail)))));
    }
}
