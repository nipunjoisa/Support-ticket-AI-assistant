package com.ticketassistant.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketassistant.domain.InvalidTransitionException;
import com.ticketassistant.domain.TicketNotFoundException;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.UncategorizedSQLException;

class OracleErrorsTest {

    private static UncategorizedSQLException oracle(int code, String msg) {
        return new UncategorizedSQLException("call", "sql", new SQLException(msg, "72000", code));
    }

    @Test
    void mapsPlsqlErrorCodesToDomainExceptions() {
        RuntimeException e = OracleErrors.translate(oracle(20001,
                "ORA-20001: Cannot move ticket 5 from SOLVED to DRAFTED\nORA-06512: at \"TICKETS.TICKET_PKG\", line 60"));
        assertThat(e).isInstanceOf(InvalidTransitionException.class)
                .hasMessage("Cannot move ticket 5 from SOLVED to DRAFTED");

        assertThat(OracleErrors.translate(oracle(20002, "ORA-20002: Ticket 9 not found")))
                .isInstanceOf(TicketNotFoundException.class);
        assertThat(OracleErrors.translate(oracle(20003, "ORA-20003: subject is required")))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("subject is required");
    }

    @Test
    void leavesOtherErrorsAlone() {
        UncategorizedSQLException other = oracle(1017, "ORA-01017: invalid credential");
        assertThat(OracleErrors.translate(other)).isSameAs(other);
    }

    @Test
    void citationIdsRoundTrip() {
        assertThat(TicketRepository.joinIds(List.of(3L, 14L))).isEqualTo("3,14");
        assertThat(TicketRepository.joinIds(List.of())).isNull();
        assertThat(TicketRepository.parseIds(" 3, 14 ,")).containsExactly(3L, 14L);
        assertThat(TicketRepository.parseIds(null)).isEmpty();
    }
}
