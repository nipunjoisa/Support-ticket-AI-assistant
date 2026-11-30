package com.ticketassistant.domain;

public class TicketNotFoundException extends RuntimeException {
    public TicketNotFoundException(long id) {
        super("Ticket " + id + " not found");
    }

    public TicketNotFoundException(String message) {
        super(message);
    }
}
