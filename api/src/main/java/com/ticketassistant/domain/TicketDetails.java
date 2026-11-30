package com.ticketassistant.domain;

import java.util.List;

/** What the review screen needs: the ticket, the tickets its draft cites, nearest neighbours and history. */
public record TicketDetails(
        Ticket ticket,
        List<SimilarTicket> citations,
        List<SimilarTicket> similarTickets,
        List<AuditEntry> audit) {
}
