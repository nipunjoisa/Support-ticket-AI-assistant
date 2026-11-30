package com.ticketassistant.domain;

import java.time.Instant;

public record Ticket(
        long id,
        String subject,
        String body,
        String customer,
        String category,
        Priority priority,
        Double priorityConfidence,
        TicketStatus status,
        Draft draft,
        Resolution resolution,
        Instant createdAt,
        Instant updatedAt) {
}
