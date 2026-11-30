package com.ticketassistant.domain;

import java.time.Instant;

public record AuditEntry(String oldStatus, String newStatus, String changedBy, String note, Instant changedAt) {
}
