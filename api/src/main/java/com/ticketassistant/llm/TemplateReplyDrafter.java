package com.ticketassistant.llm;

import com.ticketassistant.domain.Draft;
import com.ticketassistant.domain.SimilarTicket;
import com.ticketassistant.domain.Ticket;
import java.util.List;

/**
 * No-LLM drafter: quotes the resolution of the closest solved ticket. Used when no API key is
 * configured, and as the fallback when the LLM call fails, so a reviewer always has a starting point.
 */
public class TemplateReplyDrafter implements ReplyDrafter {
    public static final String SOURCE = "template";

    @Override
    public Draft draft(Ticket ticket, List<SimilarTicket> solvedTickets) {
        if (solvedTickets.isEmpty()) {
            return noMatch(ticket, SOURCE);
        }
        SimilarTicket best = solvedTickets.get(0);
        String reply = """
                Hello,

                Thanks for reporting "%s". We have resolved a very similar issue before [#%d]. \
                In that case the fix was:

                %s

                Please let us know if this does not solve the problem and we will investigate further.

                Kind regards,
                Support team""".formatted(ticket.subject(), best.id(), best.resolution());
        return new Draft(reply, List.of(best.id()), true, SOURCE);
    }

    /** Holding reply used when retrieval finds nothing close enough to cite. */
    public static Draft noMatch(Ticket ticket, String source) {
        String reply = """
                Hello,

                Thanks for reporting "%s". We have not seen this exact issue before, so an engineer \
                is looking into it now. We will send you an update within %s.

                Kind regards,
                Support team""".formatted(ticket.subject(), ticket.priority().responseTargetText());
        return new Draft(reply, List.of(), false, source);
    }
}
