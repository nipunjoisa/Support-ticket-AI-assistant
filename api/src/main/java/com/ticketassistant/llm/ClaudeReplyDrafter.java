package com.ticketassistant.llm;

import com.anthropic.client.AnthropicClient;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.StructuredMessage;
import com.anthropic.models.messages.StructuredMessageCreateParams;
import com.anthropic.models.messages.StructuredTextBlock;
import com.ticketassistant.domain.DependencyUnavailableException;
import com.ticketassistant.domain.Draft;
import com.ticketassistant.domain.SimilarTicket;
import com.ticketassistant.domain.Ticket;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Drafts replies with Claude, using structured outputs so the reply and its citations come back as typed JSON. */
public class ClaudeReplyDrafter implements ReplyDrafter {
    private static final Logger log = LoggerFactory.getLogger(ClaudeReplyDrafter.class);

    private final AnthropicClient client;
    private final String model;
    private final long maxTokens;

    public ClaudeReplyDrafter(AnthropicClient client, String model, long maxTokens) {
        this.client = client;
        this.model = model;
        this.maxTokens = maxTokens;
    }

    @Override
    public Draft draft(Ticket ticket, List<SimilarTicket> solvedTickets) {
        StructuredMessageCreateParams<DraftOutput> params = MessageCreateParams.builder()
                .model(model)
                .maxTokens(maxTokens)
                .system(PromptBuilder.SYSTEM_PROMPT)
                .outputConfig(DraftOutput.class)
                .addUserMessage(PromptBuilder.userMessage(ticket, solvedTickets))
                .build();

        StructuredMessage<DraftOutput> response;
        try {
            response = client.messages().create(params);
        } catch (AnthropicServiceException e) {
            throw new DependencyUnavailableException("llm", "HTTP " + e.statusCode() + " " + e.getMessage(), e);
        } catch (AnthropicIoException e) {
            throw new DependencyUnavailableException("llm", e.getMessage(), e);
        }

        StopReason stop = response.stopReason().orElse(null);
        if (StopReason.REFUSAL.equals(stop)) {
            throw new DependencyUnavailableException("llm", "model declined to draft this reply", null);
        }
        if (StopReason.MAX_TOKENS.equals(stop)) {
            throw new DependencyUnavailableException("llm", "reply was cut off at max_tokens", null);
        }

        DraftOutput out = response.content().stream()
                .flatMap(block -> block.text().stream())
                .map(StructuredTextBlock::text)
                .findFirst()
                .orElseThrow(() -> new DependencyUnavailableException("llm", "no text in response", null));

        log.info("ticket {} drafted by {}: answerable={} cites={} (in={} out={} tokens)", ticket.id(), model,
                out.answerable(), out.citedTicketIds(),
                response.usage().inputTokens(), response.usage().outputTokens());
        return new Draft(out.reply(), out.citedTicketIds(), out.answerable(), model);
    }
}
