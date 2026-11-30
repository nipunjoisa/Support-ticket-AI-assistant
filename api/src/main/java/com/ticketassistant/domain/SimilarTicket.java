package com.ticketassistant.domain;

/** A solved ticket returned by vector search, with its cosine distance to the query ticket. */
public record SimilarTicket(long id, String subject, String problem, String resolution, double distance) {
    public double similarity() {
        return 1.0 - distance;
    }
}
