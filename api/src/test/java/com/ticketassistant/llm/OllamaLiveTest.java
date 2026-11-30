package com.ticketassistant.llm;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketassistant.config.AssistantProperties;
import com.ticketassistant.domain.Draft;
import com.ticketassistant.domain.Priority;
import com.ticketassistant.domain.SimilarTicket;
import com.ticketassistant.domain.Ticket;
import com.ticketassistant.domain.TicketStatus;
import com.ticketassistant.service.TicketService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.web.client.RestClient;

/**
 * Calls a real local model. Opt-in, because it needs Ollama running with the model pulled:
 *
 *   OLLAMA_LIVE=true mvn test -Dtest=OllamaLiveTest
 */
@EnabledIfEnvironmentVariable(named = "OLLAMA_LIVE", matches = "true")
class OllamaLiveTest {

    static OllamaReplyDrafter drafter;

    @BeforeAll
    static void setUp() {
        String model = System.getenv().getOrDefault("OLLAMA_MODEL", "gpt-oss:20b");
        drafter = OllamaReplyDrafter.create(RestClient.builder(), new AssistantProperties.Ollama(
                "http://localhost:11434", model, Duration.ofSeconds(300), "low", 8192));
    }

    private static Ticket ticket(String subject, String body) {
        return new Ticket(9001, subject, body, "Acme", null, Priority.HIGH, 0.8, TicketStatus.NEW, null, null,
                Instant.now(), Instant.now());
    }

    private static final SimilarTicket APPROVAL_FIX = new SimilarTicket(412,
            "Invoice approval fails after go-live",
            "Since go-live, invoices above $50,000 never reach the approver. The workflow log shows 'No approver found for rule AP-INV-HIGH'.",
            "The approval rule referenced a cost-centre hierarchy that was not migrated at go-live. We re-ran the hierarchy "
                    + "sync job, re-assigned the approver group on rule AP-INV-HIGH, and resubmitted the stuck invoices with the "
                    + "'Retry workflow' action. New invoices now route correctly.",
            0.11);

    @Test
    void draftsAGroundedReplyThatCitesTheMatchingTicket() {
        long start = System.nanoTime();
        Draft d = drafter.draft(ticket("Invoice approvals not working since go-live",
                "Our approvers have not received a single invoice since we went live on Monday. The whole finance team is blocked."),
                List.of(APPROVAL_FIX));
        System.out.printf("%n--- answerable=%s cites=%s (%d s)%n%s%n", d.answerable(), d.citedTicketIds(),
                (System.nanoTime() - start) / 1_000_000_000, d.reply());

        assertThat(d.answerable()).isTrue();
        assertThat(d.citedTicketIds()).containsExactly(412L);
        assertThat(TicketService.normalizeCitations(d.reply(), d.citedTicketIds()))
                .contains("[#412]").containsIgnoringCase("hierarchy");
    }

    @Test
    void saysItCannotAnswerWhenTheRetrievedTicketIsIrrelevant() {
        Draft d = drafter.draft(ticket("Mobile app crashes on startup",
                "The iOS app crashes immediately after the splash screen on every phone we have tried."),
                List.of(APPROVAL_FIX));
        System.out.printf("%n--- answerable=%s cites=%s%n%s%n", d.answerable(), d.citedTicketIds(), d.reply());

        assertThat(d.answerable()).isFalse();
        assertThat(d.citedTicketIds()).isEmpty();
    }
}
