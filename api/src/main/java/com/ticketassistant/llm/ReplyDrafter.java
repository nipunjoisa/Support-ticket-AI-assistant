package com.ticketassistant.llm;

import com.ticketassistant.domain.Draft;
import com.ticketassistant.domain.SimilarTicket;
import com.ticketassistant.domain.Ticket;
import java.util.List;

/** Writes a reply to {@code ticket} using only the given solved tickets. */
public interface ReplyDrafter {
    Draft draft(Ticket ticket, List<SimilarTicket> solvedTickets);
}
