package com.ticketassistant.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketassistant.config.AssistantProperties;
import com.ticketassistant.domain.DependencyUnavailableException;
import com.ticketassistant.domain.Draft;
import com.ticketassistant.domain.Priority;
import com.ticketassistant.domain.SimilarTicket;
import com.ticketassistant.domain.Ticket;
import com.ticketassistant.domain.TicketStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class OllamaReplyDrafterTest {

    private static final AssistantProperties.Ollama CONFIG =
            new AssistantProperties.Ollama("http://ollama", "gpt-oss:20b", Duration.ofSeconds(5), "low", 8192);

    private MockRestServiceServer server;
    private OllamaReplyDrafter drafter;

    private final Ticket ticket = new Ticket(10, "Invoice approval fails", "Nothing routes.", null, null,
            Priority.HIGH, 0.8, TicketStatus.NEW, null, null, Instant.now(), Instant.now());
    private final List<SimilarTicket> context =
            List.of(new SimilarTicket(123, "Invoices stuck", "No approver", "Re-ran the sync job.", 0.2));

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://ollama");
        server = MockRestServiceServer.bindTo(builder).build();
        drafter = new OllamaReplyDrafter(builder.build(), CONFIG);
    }

    /** Wraps the model's message content in an Ollama /api/chat response. */
    private static String chat(String content, String doneReason) throws Exception {
        return new ObjectMapper().writeValueAsString(Map.of(
                "model", "gpt-oss:20b",
                "message", Map.of("role", "assistant", "content", content, "thinking", "Ticket 123 matches."),
                "done", true, "done_reason", doneReason,
                "prompt_eval_count", 900, "eval_count", 180, "total_duration", 4_200_000_000L));
    }

    @Test
    void sendsSchemaConstrainedRequestAndParsesTheDraft() throws Exception {
        server.expect(requestTo("http://ollama/api/chat"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.model").value("gpt-oss:20b"))
                .andExpect(jsonPath("$.stream").value(false))
                .andExpect(jsonPath("$.think").value("low"))
                .andExpect(jsonPath("$.format.required[0]").value("reply"))
                .andExpect(jsonPath("$.options.num_ctx").value(8192))
                .andExpect(jsonPath("$.messages[0].role").value("system"))
                .andExpect(jsonPath("$.messages[1].content").value(org.hamcrest.Matchers.containsString("<ticket id=\"123\"")))
                .andRespond(withSuccess(chat(
                        "{\"reply\":\"Hello,\\nThe fix is to re-run the sync [#123].\",\"cited_ticket_ids\":[123],\"answerable\":true}",
                        "stop"), MediaType.APPLICATION_JSON));

        Draft d = drafter.draft(ticket, context);

        assertThat(d.reply()).contains("[#123]");
        assertThat(d.citedTicketIds()).containsExactly(123L);
        assertThat(d.answerable()).isTrue();
        assertThat(d.source()).isEqualTo("ollama/gpt-oss:20b");
        server.verify();
    }

    @Test
    void parsesJsonWrappedInFencesOrProse() {
        DraftOutput out = OllamaReplyDrafter.parse("Here you go:\n```json\n{\"reply\":\"Hi\",\"answerable\":false}\n```");
        assertThat(out.reply()).isEqualTo("Hi");
        assertThat(out.citedTicketIds()).isEmpty();
        assertThat(out.answerable()).isFalse();
    }

    @Test
    void rejectsNonJsonOrEmptyReplies() {
        assertThatThrownBy(() -> OllamaReplyDrafter.parse("Sorry, I cannot help."))
                .isInstanceOf(DependencyUnavailableException.class);
        assertThatThrownBy(() -> OllamaReplyDrafter.parse("{\"reply\":\"  \",\"answerable\":true}"))
                .isInstanceOf(DependencyUnavailableException.class);
    }

    @Test
    void cutOffOutputIsAFailure() throws Exception {
        server.expect(requestTo("http://ollama/api/chat"))
                .andRespond(withSuccess(chat("{\"reply\":\"Hel", "length"), MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> drafter.draft(ticket, context))
                .isInstanceOf(DependencyUnavailableException.class).hasMessageContaining("cut off");
    }

    @Test
    void missingModelExplainsHowToPullIt() {
        server.expect(requestTo("http://ollama/api/chat"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":\"model 'gpt-oss:20b' not found\"}"));
        assertThatThrownBy(() -> drafter.draft(ticket, context))
                .isInstanceOf(DependencyUnavailableException.class).hasMessageContaining("ollama pull gpt-oss:20b");
    }

    @Test
    void serverErrorIsAFailure() {
        server.expect(requestTo("http://ollama/api/chat")).andRespond(withServerError());
        assertThatThrownBy(() -> drafter.draft(ticket, context)).isInstanceOf(DependencyUnavailableException.class);
    }
}
