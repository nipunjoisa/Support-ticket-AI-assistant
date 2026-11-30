package com.ticketassistant.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ticketassistant.config.AssistantProperties;
import com.ticketassistant.domain.DependencyUnavailableException;
import com.ticketassistant.domain.Draft;
import com.ticketassistant.domain.InvalidTransitionException;
import com.ticketassistant.domain.NewTicket;
import com.ticketassistant.domain.Priority;
import com.ticketassistant.domain.SimilarTicket;
import com.ticketassistant.domain.Ticket;
import com.ticketassistant.domain.TicketNotFoundException;
import com.ticketassistant.domain.TicketStatus;
import com.ticketassistant.llm.ReplyDrafter;
import com.ticketassistant.llm.TemplateReplyDrafter;
import com.ticketassistant.ml.MlClient;
import com.ticketassistant.repository.TicketRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class TicketServiceTest {

    private static final double MAX_DISTANCE = 0.5;

    private TicketRepository repo;
    private MlClient ml;
    private ReplyDrafter drafter;
    private TicketService service;

    private final SimilarTicket close = new SimilarTicket(1, "Invoice approval fails", "problem", "Re-ran hierarchy sync.", 0.12);
    private final SimilarTicket alsoClose = new SimilarTicket(2, "Invoices stuck", "problem", "Retry workflow.", 0.30);
    private final SimilarTicket far = new SimilarTicket(3, "Wrong currency", "problem", "Fix default.", 0.75);

    @BeforeEach
    void setUp() {
        repo = mock(TicketRepository.class);
        ml = mock(MlClient.class);
        drafter = mock(ReplyDrafter.class);
        AssistantProperties props = new AssistantProperties("http://ml", Duration.ofSeconds(1), 5, MAX_DISTANCE,
                new AssistantProperties.Llm(AssistantProperties.Provider.NONE,
                        new AssistantProperties.Ollama("http://ollama", "m", Duration.ofSeconds(5), "low", 8192),
                        new AssistantProperties.Anthropic("", "m", 1000)));
        service = new TicketService(repo, ml, drafter, new TemplateReplyDrafter(), props);
    }

    private static Ticket ticket(long id, TicketStatus status) {
        return new Ticket(id, "Invoice approval fails after go-live", "Approvers see nothing.", "Acme", null,
                Priority.HIGH, 0.81, status, null, null, Instant.now(), Instant.now());
    }

    private Draft savedDraft(long id) {
        ArgumentCaptor<Draft> captor = ArgumentCaptor.forClass(Draft.class);
        verify(repo).saveDraft(eq(id), captor.capture(), anyString());
        return captor.getValue();
    }

    @Test
    void createPredictsStoresAndDraftsFromCloseMatchesOnly() {
        when(ml.analyze(anyString(), anyString())).thenReturn(
                new MlClient.Analysis(Priority.HIGH, 0.81, Map.of(), "tfidf", new float[] {0.1f, 0.2f}));
        when(repo.create(any(), anyString())).thenReturn(7L);
        when(repo.findById(7L)).thenReturn(Optional.of(ticket(7, TicketStatus.NEW)));
        when(repo.findSimilar(7L, 5)).thenReturn(List.of(close, alsoClose, far));
        // The model cites one real ticket and one it was never shown.
        when(drafter.draft(any(), anyList())).thenReturn(new Draft("Fixed by [#1]", List.of(1L, 99L), true, "test-model"));

        service.create("  Invoice approval fails after go-live ", "Approvers see nothing.", " ", "api");

        ArgumentCaptor<NewTicket> created = ArgumentCaptor.forClass(NewTicket.class);
        verify(repo).create(created.capture(), eq("api"));
        assertThat(created.getValue().subject()).isEqualTo("Invoice approval fails after go-live");
        assertThat(created.getValue().customer()).isNull();
        assertThat(created.getValue().priority()).isEqualTo(Priority.HIGH);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SimilarTicket>> context = ArgumentCaptor.forClass(List.class);
        verify(drafter).draft(any(), context.capture());
        assertThat(context.getValue()).extracting(SimilarTicket::id).containsExactly(1L, 2L);

        Draft draft = savedDraft(7);
        assertThat(draft.citedTicketIds()).containsExactly(1L);
        assertThat(draft.answerable()).isTrue();
        assertThat(draft.source()).isEqualTo("test-model");
    }

    @Test
    void noCloseMatchSkipsTheLlmAndSendsAHoldingReply() {
        when(repo.findById(7L)).thenReturn(Optional.of(ticket(7, TicketStatus.NEW)));
        when(repo.findSimilar(7L, 5)).thenReturn(List.of(far));

        service.generateDraft(7);

        verify(drafter, never()).draft(any(), anyList());
        Draft draft = savedDraft(7);
        assertThat(draft.answerable()).isFalse();
        assertThat(draft.citedTicketIds()).isEmpty();
        assertThat(draft.source()).isEqualTo(TicketService.NO_MATCH_SOURCE);
        assertThat(draft.reply()).contains("4 hours"); // HIGH priority response target
    }

    @Test
    void llmFailureFallsBackToTemplateDraft() {
        when(repo.findById(7L)).thenReturn(Optional.of(ticket(7, TicketStatus.NEW)));
        when(repo.findSimilar(7L, 5)).thenReturn(List.of(close));
        when(drafter.draft(any(), anyList())).thenThrow(new DependencyUnavailableException("llm", "timeout", null));

        service.generateDraft(7);

        Draft draft = savedDraft(7);
        assertThat(draft.source()).isEqualTo(TemplateReplyDrafter.SOURCE);
        assertThat(draft.citedTicketIds()).containsExactly(1L);
        assertThat(draft.reply()).contains("Re-ran hierarchy sync.");
    }

    @Test
    void solvedTicketCannotBeRedrafted() {
        when(repo.findById(7L)).thenReturn(Optional.of(ticket(7, TicketStatus.SOLVED)));

        assertThatThrownBy(() -> service.generateDraft(7)).isInstanceOf(InvalidTransitionException.class);
        verify(repo, never()).saveDraft(anyLong(), any(), anyString());
    }

    @Test
    void mlOutageFailsBeforeAnythingIsStored() {
        when(ml.analyze(anyString(), anyString())).thenThrow(new DependencyUnavailableException("ml-service", "down", null));

        assertThatThrownBy(() -> service.create("s", "b", null, "api")).isInstanceOf(DependencyUnavailableException.class);
        verify(repo, never()).create(any(), anyString());
    }

    @Test
    void unknownTicketIsNotFound() {
        when(repo.findById(anyLong())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.details(42)).isInstanceOf(TicketNotFoundException.class);
    }

    @Test
    void approveStoresTrimmedReplyAsResolution() {
        when(repo.findById(7L)).thenReturn(Optional.of(ticket(7, TicketStatus.SOLVED)));
        service.approve(7, "  Final reply  ", " Priya ");
        verify(repo).resolve(7, "Final reply", "Priya");
    }

    @Test
    void citationStylesAreNormalisedOnlyForCitedIds() {
        assertThat(TicketService.normalizeCitations(
                "In a similar case (ticket 412) the fix was X. See ticket 412, also #412 and [#412]. Ticket 7 is unrelated.",
                List.of(412L)))
                .isEqualTo("In a similar case [#412] the fix was X. See ticket [#412], also [#412] and [#412]. Ticket 7 is unrelated.");
        assertThat(TicketService.normalizeCitations("Order #4120 and ticket 4120 [#412]", List.of(412L)))
                .isEqualTo("Order #4120 and ticket 4120 [#412]");
    }

    @Test
    void citedTicketsMissingFromTheTextGetAReferenceLineBeforeTheSignOff() {
        assertThat(TicketService.normalizeCitations("Hello,\n\nRe-run the sync job.\n\nKind regards,\nSupport team", List.of(412L, 7L)))
                .isEqualTo("Hello,\n\nRe-run the sync job.\n\nRelated solved tickets: [#412], [#7]\n\nKind regards,\nSupport team");
        assertThat(TicketService.normalizeCitations("No sign-off.", List.of(412L)))
                .isEqualTo("No sign-off.\n\nRelated solved ticket: [#412]");
        assertThat(TicketService.normalizeCitations("Holding reply.", List.of())).isEqualTo("Holding reply.");
    }

    @Test
    void groundingDropsUnknownCitationsAndDowngradesUncitedAnswers() {
        Draft uncited = TicketService.ground(new Draft("x", List.of(42L), true, "m"), List.of(close));
        assertThat(uncited.citedTicketIds()).isEmpty();
        assertThat(uncited.answerable()).isFalse();

        Draft deduped = TicketService.ground(new Draft("x", List.of(2L, 1L, 2L), true, "m"), List.of(close, alsoClose));
        assertThat(deduped.citedTicketIds()).containsExactly(2L, 1L);
        assertThat(deduped.answerable()).isTrue();
    }
}
