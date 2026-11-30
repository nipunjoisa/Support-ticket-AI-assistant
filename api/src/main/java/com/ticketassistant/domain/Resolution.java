package com.ticketassistant.domain;

import java.time.Instant;

/** The reply a human approved; becomes searchable knowledge for future tickets. */
public record Resolution(String text, String resolvedBy, Instant resolvedAt) {
}
