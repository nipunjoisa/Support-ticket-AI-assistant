package com.ticketassistant.domain;

import java.time.Duration;

public enum Priority {
    LOW(Duration.ofDays(3)),
    MEDIUM(Duration.ofDays(1)),
    HIGH(Duration.ofHours(4)),
    CRITICAL(Duration.ofHours(1));

    private final Duration responseTarget;

    Priority(Duration responseTarget) {
        this.responseTarget = responseTarget;
    }

    /** How soon support promises the next update, used in holding replies. */
    public Duration responseTarget() {
        return responseTarget;
    }

    public String responseTargetText() {
        long hours = responseTarget.toHours();
        return hours < 24 ? hours + (hours == 1 ? " hour" : " hours") : (hours / 24) + " business day" + (hours / 24 == 1 ? "" : "s");
    }
}
