package com.ticketbooking.exception;

import org.slf4j.*;
import org.springframework.dao.*;
import org.springframework.http.*;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.context.request.WebRequest;

@RestControllerAdvice
public class Errors extends ResponseEntityExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(Errors.class);

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception e, Object body, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        return new ResponseEntity<>(ProblemDetail.forStatusAndDetail(status,
            status.is4xxClientError() ? "Check request path, fields and headers" : "Request failed"), headers, status);
    }

    @ExceptionHandler(BookingException.class)
    ProblemDetail domain(BookingException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(e.status), e.getMessage());
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ProblemDetail conflict(DataIntegrityViolationException e) {
        if (e.getMostSpecificCause() instanceof java.sql.SQLException sql && "23505".equals(sql.getSQLState()))
            return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Data conflict");
        return unknown(e);
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ProblemDetail storage(Exception e) {
        log.error("Storage failure", e);
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "Storage unavailable");
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail unknown(Exception e) {
        log.error("Unhandled failure", e);
        return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "Request failed");
    }
}
