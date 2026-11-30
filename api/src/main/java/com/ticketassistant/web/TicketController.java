package com.ticketassistant.web;

import com.ticketassistant.domain.TicketDetails;
import com.ticketassistant.domain.TicketStatus;
import com.ticketassistant.domain.TicketSummary;
import com.ticketassistant.service.TicketService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
@RequestMapping("/tickets")
public class TicketController {

    private final TicketService service;

    public TicketController(TicketService service) {
        this.service = service;
    }

    /** Submit a ticket: predicts priority, finds similar solved tickets and drafts a reply. */
    @PostMapping
    public ResponseEntity<TicketDetails> create(@Valid @RequestBody CreateTicketRequest request) {
        TicketDetails details = service.create(request.subject(), request.body(), request.customer(), "api");
        return ResponseEntity.created(URI.create("/tickets/" + details.ticket().id())).body(details);
    }

    @GetMapping
    public List<TicketSummary> list(
            @RequestParam(required = false) TicketStatus status,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        return service.list(status, limit);
    }

    @GetMapping("/{id}")
    public TicketDetails get(@PathVariable long id) {
        return service.details(id);
    }

    @PostMapping("/{id}/draft")
    public TicketDetails regenerateDraft(@PathVariable long id) {
        return service.generateDraft(id);
    }

    @PostMapping("/{id}/approve")
    public TicketDetails approve(@PathVariable long id, @Valid @RequestBody ApproveRequest request) {
        return service.approve(id, request.reply(), request.approvedBy());
    }
}
