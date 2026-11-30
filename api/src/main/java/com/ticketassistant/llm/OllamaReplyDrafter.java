package com.ticketassistant.llm;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketassistant.config.AssistantProperties;
import com.ticketassistant.domain.DependencyUnavailableException;
import com.ticketassistant.domain.Draft;
import com.ticketassistant.domain.SimilarTicket;
import com.ticketassistant.domain.Ticket;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Drafts replies with a local model served by Ollama (default gpt-oss:20b), so ticket text never
 * leaves the machine. Uses Ollama's native /api/chat with a JSON schema in {@code format}; the
 * output is still parsed defensively because small local models occasionally drift from it.
 */
public class OllamaReplyDrafter implements ReplyDrafter {
    private static final Logger log = LoggerFactory.getLogger(OllamaReplyDrafter.class);

    static final String JSON_INSTRUCTION = """

            Respond with only a JSON object with these keys: "reply" (string), \
            "cited_ticket_ids" (array of integers) and "answerable" (boolean).""";

    static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of(
                    "reply", Map.of("type", "string"),
                    "cited_ticket_ids", Map.of("type", "array", "items", Map.of("type", "integer")),
                    "answerable", Map.of("type", "boolean")),
            "required", List.of("reply", "cited_ticket_ids", "answerable"));

    private static final ObjectMapper JSON = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ChatMessage(String role, String content, String thinking) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ChatResponse(
            ChatMessage message,
            @JsonProperty("done_reason") String doneReason,
            @JsonProperty("prompt_eval_count") Integer promptTokens,
            @JsonProperty("eval_count") Integer outputTokens,
            @JsonProperty("total_duration") Long totalDurationNanos) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TagsResponse(List<Model> models) {
        @JsonIgnoreProperties(ignoreUnknown = true)
        record Model(String name) {
        }
    }

    private final RestClient rest;
    private final AssistantProperties.Ollama config;

    public OllamaReplyDrafter(RestClient rest, AssistantProperties.Ollama config) {
        this.rest = rest;
        this.config = config;
    }

    /** Production wiring: base URL plus timeouts sized for a local model's first (cold) load. */
    public static OllamaReplyDrafter create(RestClient.Builder builder, AssistantProperties.Ollama config) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(config.timeout());
        return new OllamaReplyDrafter(builder.baseUrl(config.baseUrl()).requestFactory(factory).build(), config);
    }

    public String source() {
        return "ollama/" + config.model();
    }

    @Override
    public Draft draft(Ticket ticket, List<SimilarTicket> solvedTickets) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("model", config.model());
        request.put("stream", false);
        if (config.think() != null && !config.think().isBlank()) {
            request.put("think", config.think());   // gpt-oss: low | medium | high
        }
        request.put("format", SCHEMA);
        request.put("keep_alive", "30m");
        request.put("options", Map.of("temperature", 0.2, "num_ctx", config.numCtx()));
        request.put("messages", List.of(
                Map.of("role", "system", "content", PromptBuilder.SYSTEM_PROMPT + JSON_INSTRUCTION),
                Map.of("role", "user", "content", PromptBuilder.userMessage(ticket, solvedTickets))));

        ChatResponse response;
        try {
            response = rest.post().uri("/api/chat").body(request).retrieve().body(ChatResponse.class);
        } catch (RestClientResponseException e) {
            String hint = e.getStatusCode().isSameCodeAs(HttpStatus.NOT_FOUND)
                    ? "model " + config.model() + " not found; run: ollama pull " + config.model()
                    : "HTTP " + e.getStatusCode().value() + " " + e.getResponseBodyAsString();
            throw new DependencyUnavailableException("llm", hint, e);
        } catch (RestClientException e) {
            throw new DependencyUnavailableException("llm", "Ollama not reachable at " + config.baseUrl() + ": " + e.getMessage(), e);
        }

        if (response == null || response.message() == null) {
            throw new DependencyUnavailableException("llm", "empty response from Ollama", null);
        }
        if ("length".equals(response.doneReason())) {
            throw new DependencyUnavailableException("llm", "reply was cut off (num_ctx or output limit reached)", null);
        }

        DraftOutput out = parse(response.message().content());
        log.info("ticket {} drafted by {}: answerable={} cites={} (in={} out={} tokens, {} ms)", ticket.id(), source(),
                out.answerable(), out.citedTicketIds(), response.promptTokens(), response.outputTokens(),
                response.totalDurationNanos() == null ? null : response.totalDurationNanos() / 1_000_000);
        return new Draft(out.reply().strip(), out.citedTicketIds(), out.answerable(), source());
    }

    /** Extracts the JSON object even if the model wrapped it in prose or ``` fences. */
    static DraftOutput parse(String content) {
        if (content == null) {
            throw new DependencyUnavailableException("llm", "model returned no content", null);
        }
        int start = content.indexOf('{');
        int end = content.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new DependencyUnavailableException("llm", "model output was not JSON", null);
        }
        DraftOutput out;
        try {
            out = JSON.readValue(content.substring(start, end + 1), DraftOutput.class);
        } catch (Exception e) {
            throw new DependencyUnavailableException("llm", "model output was not valid JSON: " + e.getMessage(), e);
        }
        if (out.reply() == null || out.reply().isBlank()) {
            throw new DependencyUnavailableException("llm", "model returned an empty reply", null);
        }
        return new DraftOutput(out.reply(), out.citedTicketIds() == null ? List.of() : out.citedTicketIds(), out.answerable());
    }

    /** Startup check that only logs, so the API still starts (with template drafts) if Ollama is off. */
    public void logAvailability() {
        try {
            TagsResponse tags = rest.get().uri("/api/tags").retrieve().body(TagsResponse.class);
            boolean pulled = tags != null && tags.models() != null
                    && tags.models().stream().anyMatch(m -> config.model().equals(m.name()));
            if (pulled) {
                log.info("Drafting replies locally with {} via Ollama at {}", config.model(), config.baseUrl());
            } else {
                log.warn("Ollama is running but {} is not pulled. Run: ollama pull {}", config.model(), config.model());
            }
        } catch (RestClientException e) {
            log.warn("Ollama not reachable at {} ({}). Drafts will fall back to templates until it is.",
                    config.baseUrl(), e.getMessage());
        }
    }
}
