package com.ticketassistant.domain;

import java.util.List;

/**
 * A suggested reply awaiting human review.
 *
 * @param reply          text shown to the reviewer
 * @param citedTicketIds solved tickets the reply relies on
 * @param answerable     false when the retrieved tickets did not contain a fix
 * @param source         model id that wrote it, "template", or "no-match"
 */
public record Draft(String reply, List<Long> citedTicketIds, boolean answerable, String source) {
    public Draft {
        citedTicketIds = citedTicketIds == null ? List.of() : List.copyOf(citedTicketIds);
    }
}
