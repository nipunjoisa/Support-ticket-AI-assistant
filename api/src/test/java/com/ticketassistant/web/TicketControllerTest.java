package com.ticketassistant.web;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketassistant.domain.DependencyUnavailableException;
import com.ticketassistant.domain.Draft;
import com.ticketassistant.domain.InvalidTransitionException;
import com.ticketassistant.domain.Priority;
import com.ticketassistant.domain.Ticket;
import com.ticketassistant.domain.TicketDetails;
import com.ticketassistant.domain.TicketNotFoundException;
import com.ticketassistant.domain.TicketStatus;
import com.ticketassistant.service.TicketService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(TicketController.class)
class TicketControllerTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    TicketService service;

    private static TicketDetails details(long id) {
        Ticket t = new Ticket(id, "Invoice approval fails", "body", "Acme", null, Priority.CRITICAL, 0.93,
                TicketStatus.DRAFTED, new Draft("Hello, ... [#1]", List.of(1L), true, "claude-opus-5-5"), null,
                Instant.parse("2026-11-30T10:00:00Z"), Instant.parse("2026-11-30T10:00:00Z"));
        return new TicketDetails(t, List.of(), List.of(), List.of());
    }

    @Test
    void createReturns201WithLocationAndDraft() throws Exception {
        when(service.create(eq("Invoice approval fails"), eq("It fails"), eq("Acme"), anyString())).thenReturn(details(42));

        mvc.perform(post("/tickets").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":\"Invoice approval fails\",\"body\":\"It fails\",\"customer\":\"Acme\"}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/tickets/42"))
                .andExpect(jsonPath("$.ticket.priority").value("CRITICAL"))
                .andExpect(jsonPath("$.ticket.draft.citedTicketIds[0]").value(1));
    }

    @Test
    void invalidBodyReturnsFieldErrors() throws Exception {
        mvc.perform(post("/tickets").contentType(MediaType.APPLICATION_JSON).content("{\"subject\":\"\",\"body\":\"x\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Validation failed"))
                .andExpect(jsonPath("$.errors.subject").exists());
    }

    @Test
    void unknownTicketIs404() throws Exception {
        when(service.details(99)).thenThrow(new TicketNotFoundException(99));
        mvc.perform(get("/tickets/99"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Ticket 99 not found"));
    }

    @Test
    void approvingSolvedTicketIs409() throws Exception {
        when(service.approve(anyLong(), anyString(), anyString()))
                .thenThrow(new InvalidTransitionException("Cannot move ticket 5 from SOLVED to SOLVED"));
        mvc.perform(post("/tickets/5/approve").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reply\":\"Done\",\"approvedBy\":\"Sam\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Invalid status change"));
    }

    @Test
    void approveRequiresReviewerName() throws Exception {
        mvc.perform(post("/tickets/5/approve").contentType(MediaType.APPLICATION_JSON).content("{\"reply\":\"Done\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.approvedBy").exists());
    }

    @Test
    void mlOutageIs503() throws Exception {
        when(service.create(anyString(), anyString(), eq(null), anyString()))
                .thenThrow(new DependencyUnavailableException("ml-service", "Connection refused", null));
        mvc.perform(post("/tickets").contentType(MediaType.APPLICATION_JSON).content("{\"subject\":\"s\",\"body\":\"b\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.dependency").value("ml-service"));
    }

    @Test
    void listLimitIsBounded() throws Exception {
        mvc.perform(get("/tickets").param("limit", "500")).andExpect(status().isBadRequest());
    }
}
