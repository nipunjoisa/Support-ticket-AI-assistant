package com.ticketassistant.service;

import com.ticketassistant.config.AssistantProperties;
import com.ticketassistant.domain.DependencyUnavailableException;
import com.ticketassistant.domain.Draft;
import com.ticketassistant.domain.InvalidTransitionException;
import com.ticketassistant.domain.NewTicket;
import com.ticketassistant.domain.SimilarTicket;
import com.ticketassistant.domain.Ticket;
import com.ticketassistant.domain.TicketDetails;
import com.ticketassistant.domain.TicketNotFoundException;
import com.ticketassistant.domain.TicketStatus;
import com.ticketassistant.domain.TicketSummary;
import com.ticketassistant.llm.ReplyDrafter;
import com.ticketassistant.llm.TemplateReplyDrafter;
import com.ticketassistant.ml.MlClient;
import com.ticketassistant.repository.TicketRepository;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * The ticket flow: predict priority + embed (ML service) -> store (PL/SQL) -> find similar
 * solved tickets (vector search) -> draft a grounded reply (LLM) -> human approves.
 */
@Service
public class TicketService {
    private static final Logger log = LoggerFactory.getLogger(TicketService.class);
    public static final String NO_MATCH_SOURCE = "no-match";

    private final TicketRepository repository;
    private final MlClient ml;
    private final ReplyDrafter drafter;
    private final TemplateReplyDrafter fallbackDrafter;
    private final AssistantProperties props;

    public TicketService(TicketRepository repository, MlClient ml, ReplyDrafter drafter,
                         TemplateReplyDrafter fallbackDrafter, AssistantProperties props) {
        this.repository = repository;
        this.ml = ml;
        this.drafter = drafter;
        this.fallbackDrafter = fallbackDrafter;
        this.props = props;
    }

    /** Creates the ticket and immediately drafts a reply. Fails with 503 only if the ML service is down. */
    public TicketDetails create(String subject, String body, String customer, String actor) {
        MlClient.Analysis analysis = ml.analyze(subject, body);
        long id = repository.create(new NewTicket(subject.strip(), body.strip(), blankToNull(customer),
                analysis.priority(), analysis.confidence(), analysis.embedding()), actor);
        log.info("ticket {} created, priority {} ({})", id, analysis.priority(), analysis.confidence());
        generateDraft(id);
        return details(id);
    }

    /** (Re)generates the draft for a ticket that is not yet solved. */
    public TicketDetails generateDraft(long id) {
        Ticket ticket = get(id);
        if (ticket.status() == TicketStatus.SOLVED) {
            throw new InvalidTransitionException("Ticket " + id + " is already solved");
        }
        repository.saveDraft(id, draftFor(ticket, repository.findSimilar(id, props.topK())), "assistant");
        return details(id);
    }

    /**
     * The drafting decision, free of storage so the offline evaluation runs exactly this code:
     * drop candidates beyond the distance cut-off, skip the LLM if none remain, fall back to the
     * template if the LLM fails, then ground the citations.
     */
    public Draft draftFor(Ticket ticket, List<SimilarTicket> candidates) {
        List<SimilarTicket> context = candidates.stream()
                .filter(s -> s.distance() <= props.maxDistance())
                .toList();
        if (context.isEmpty()) {
            // Nothing close enough: don't ask the LLM to improvise.
            return TemplateReplyDrafter.noMatch(ticket, NO_MATCH_SOURCE);
        }
        Draft draft;
        try {
            draft = drafter.draft(ticket, context);
        } catch (DependencyUnavailableException e) {
            log.warn("LLM draft failed for ticket {}, using template: {}", ticket.id(), e.getMessage());
            draft = fallbackDrafter.draft(ticket, context);
        }
        return ground(draft, context);
    }

    /** Stores the reviewer's (possibly edited) reply as the resolution and marks the ticket solved. */
    public TicketDetails approve(long id, String reply, String approvedBy) {
        repository.resolve(id, reply.strip(), approvedBy.strip());
        log.info("ticket {} approved by {}", id, approvedBy);
        return details(id);
    }

    public TicketDetails details(long id) {
        Ticket ticket = get(id);
        List<Long> cited = ticket.draft() == null ? List.of() : ticket.draft().citedTicketIds();
        return new TicketDetails(
                ticket,
                repository.findCited(id, cited),
                repository.findSimilar(id, props.topK()),
                repository.auditTrail(id));
    }

    public List<TicketSummary> list(TicketStatus status, int limit) {
        return repository.list(status, limit);
    }

    // ------------------------------------------------------------------

    private Ticket get(long id) {
        return repository.findById(id).orElseThrow(() -> new TicketNotFoundException(id));
    }


    /**
     * Keeps only citations that point at tickets we actually supplied, and refuses to mark a
     * draft answerable if it cites nothing. This is the guard against hallucinated sources.
     */
    static Draft ground(Draft draft, List<SimilarTicket> context) {
        Set<Long> allowed = context.stream().map(SimilarTicket::id).collect(Collectors.toSet());
        List<Long> valid = new LinkedHashSet<>(draft.citedTicketIds()).stream().filter(allowed::contains).toList();
        if (valid.size() < draft.citedTicketIds().size()) {
            log.warn("dropped citations not in retrieved set: {}", draft.citedTicketIds());
        }
        boolean answerable = draft.answerable() && !valid.isEmpty();
        return new Draft(normalizeCitations(draft.reply(), valid), valid, answerable, draft.source());
    }

    /**
     * Rewrites "(ticket 412)", "ticket 412" and "#412" as "[#412]" for the cited ids only, so the
     * UI can highlight citations whatever style the model used. Ids that weren't cited are left alone.
     */
    public static String normalizeCitations(String reply, List<Long> citedIds) {
        String out = reply;
        for (Long id : citedIds) {
            String tag = "[#" + id + "]";
            out = out.replaceAll("\\(\\s*(?:[Tt]ickets?\\s*)?#?" + id + "\\s*\\)", java.util.regex.Matcher.quoteReplacement(tag))
                     .replaceAll("(?<![\\[#\\w])([Tt]icket)\\s*#?" + id + "\\b", "$1 " + java.util.regex.Matcher.quoteReplacement(tag))
                     .replaceAll("(?<![\\[\\w])#" + id + "\\b(?!\\])", java.util.regex.Matcher.quoteReplacement(tag));
        }
        // Cited in the JSON but not in the text (local models do this): add a reference line.
        final String text = out;
        List<String> missing = citedIds.stream().map(id -> "[#" + id + "]").filter(tag -> !text.contains(tag)).toList();
        if (missing.isEmpty()) {
            return out;
        }
        String refs = (missing.size() == 1 ? "Related solved ticket: " : "Related solved tickets: ") + String.join(", ", missing);
        int signOff = out.lastIndexOf("Kind regards");
        return signOff < 0 ? out.stripTrailing() + "\n\n" + refs
                : out.substring(0, signOff).stripTrailing() + "\n\n" + refs + "\n\n" + out.substring(signOff);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
