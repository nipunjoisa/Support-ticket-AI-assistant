package com.ticketassistant.llm;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.List;

/** JSON shape Claude must return (enforced with structured outputs). */
public record DraftOutput(
        @JsonProperty("reply")
        @JsonPropertyDescription("The reply to send to the customer, plain text, citing tickets as [#id].")
        String reply,

        @JsonProperty("cited_ticket_ids")
        @JsonPropertyDescription("Ids of the solved tickets the reply relies on. Empty when answerable is false.")
        List<Long> citedTicketIds,

        @JsonProperty("answerable")
        @JsonPropertyDescription("True only if a solved ticket describes the same problem and its resolution answers it.")
        boolean answerable) {
}
