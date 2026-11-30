package com.ticketassistant.domain;

import java.time.Instant;

public record TicketSummary(long id, String subject, String customer, Priority priority, TicketStatus status, Instant createdAt) {
}
