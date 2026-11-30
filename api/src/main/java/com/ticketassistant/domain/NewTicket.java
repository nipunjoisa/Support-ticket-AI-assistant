package com.ticketassistant.domain;

/** Everything needed to insert a ticket: user input plus the ML service's output. */
public record NewTicket(
        String subject,
        String body,
        String customer,
        Priority priority,
        double priorityConfidence,
        float[] embedding) {
}
