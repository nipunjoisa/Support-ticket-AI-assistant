package com.ticketassistant.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.ticketassistant.config.AssistantProperties;
import com.ticketassistant.domain.Draft;
import com.ticketassistant.domain.Priority;
import com.ticketassistant.domain.SimilarTicket;
import com.ticketassistant.domain.Ticket;
import com.ticketassistant.domain.TicketStatus;
import com.ticketassistant.llm.OllamaReplyDrafter;
import com.ticketassistant.llm.ReplyDrafter;
import com.ticketassistant.llm.TemplateReplyDrafter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.web.client.RestClient;

/**
 * Step 2 of the evaluation: draft a reply for every case in eval/out/retrieved.json through the
 * production decision code ({@link TicketService#draftFor}) and a real local model.
 *
 *   OLLAMA_EVAL=true mvn test -Dtest=DraftEvalRunner        # -> eval/out/drafts.json
 */
@EnabledIfEnvironmentVariable(named = "OLLAMA_EVAL", matches = "true")
class DraftEvalRunner {

    private static final Path EVAL_OUT = Path.of("..", "eval", "out");

    @Test
    void draftAllCases() throws Exception {
        ObjectMapper json = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
        JsonNode cases = json.readTree(EVAL_OUT.resolve("retrieved.json").toFile());

        String model = System.getenv().getOrDefault("OLLAMA_MODEL", "gpt-oss:20b");
        String think = System.getenv().getOrDefault("OLLAMA_THINK", "low");
        AssistantProperties props = new AssistantProperties("unused", Duration.ofSeconds(1), 5, 0.5,
                new AssistantProperties.Llm(AssistantProperties.Provider.OLLAMA,
                        new AssistantProperties.Ollama("http://localhost:11434", model, Duration.ofSeconds(300), think, 8192),
                        new AssistantProperties.Anthropic("", "unused", 1000)));
        OllamaReplyDrafter ollama = OllamaReplyDrafter.create(RestClient.builder(), props.llm().ollama());

        // Record what the model itself wrote, before grounding/normalisation touches it.
        Draft[] raw = new Draft[1];
        ReplyDrafter recording = (ticket, context) -> raw[0] = ollama.draft(ticket, context);
        TicketService service = new TicketService(null, null, recording, new TemplateReplyDrafter(), props);

        List<Map<String, Object>> results = new ArrayList<>();
        int n = 0;
        for (JsonNode c : cases) {
            Ticket ticket = new Ticket(900_000 + n++, c.get("subject").asText(), c.get("body").asText(), null, null,
                    Priority.valueOf(c.get("priority").asText()), null, TicketStatus.NEW, null, null,
                    Instant.now(), Instant.now());
            List<SimilarTicket> candidates = new ArrayList<>();
            for (JsonNode r : c.get("retrieved")) {
                candidates.add(new SimilarTicket(r.get("id").asLong(), r.get("subject").asText(),
                        r.get("problem").asText(), r.get("resolution").asText(), r.get("distance").asDouble()));
            }

            raw[0] = null;
            long start = System.nanoTime();
            Draft draft = service.draftFor(ticket, candidates);
            long ms = (System.nanoTime() - start) / 1_000_000;

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", c.get("id").asText());
            row.put("source", draft.source());
            row.put("answerable", draft.answerable());
            row.put("cited", draft.citedTicketIds());
            row.put("reply", draft.reply());
            row.put("model_answerable", raw[0] == null ? null : raw[0].answerable());
            row.put("model_cited", raw[0] == null ? List.of() : raw[0].citedTicketIds());
            row.put("model_reply", raw[0] == null ? null : raw[0].reply());
            row.put("ms", ms);
            results.add(row);
            System.out.printf("%s %-9s answerable=%-5s cites=%-12s %5d ms%n", row.get("id"), draft.source().replace("ollama/", ""),
                    draft.answerable(), draft.citedTicketIds(), ms);
        }
        Files.writeString(EVAL_OUT.resolve("drafts.json"), json.writeValueAsString(
                Map.of("model", model, "think", think, "max_distance", 0.5, "results", results)));
    }
}
