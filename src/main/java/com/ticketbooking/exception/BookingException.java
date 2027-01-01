package com.ticketbooking.exception;

public class BookingException extends RuntimeException {
    public final int status;

    public BookingException(int status, String message) {
        super(message);
        this.status = status;
    }
}
