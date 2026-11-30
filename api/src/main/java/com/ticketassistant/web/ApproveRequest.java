package com.ticketassistant.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** The reply as the reviewer wants it sent (edited or not) and who approved it. */
public record ApproveRequest(
        @NotBlank @Size(max = 20_000) String reply,
        @NotBlank @Size(max = 100) String approvedBy) {
}
