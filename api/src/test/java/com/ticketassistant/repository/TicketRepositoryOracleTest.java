package com.ticketassistant.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ticketassistant.domain.AuditEntry;
import com.ticketassistant.domain.Draft;
import com.ticketassistant.domain.InvalidTransitionException;
import com.ticketassistant.domain.NewTicket;
import com.ticketassistant.domain.Priority;
import com.ticketassistant.domain.SimilarTicket;
import com.ticketassistant.domain.Ticket;
import com.ticketassistant.domain.TicketNotFoundException;
import com.ticketassistant.domain.TicketStatus;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.oracle.OracleContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Runs the real schema + PL/SQL package in Oracle Database Free and exercises the vector
 * query. Skipped automatically when Docker is not available.
 */
@Testcontainers(disabledWithoutDocker = true)
class TicketRepositoryOracleTest {

    @Container
    static final OracleContainer ORACLE = new OracleContainer("gvenzl/oracle-free:23-slim-faststart")
            .withUsername("tickets")
            .withPassword("tickets")
            .withCopyFileToContainer(MountableFile.forHostPath("../db/init/00_init.sh", 0755),
                    "/container-entrypoint-initdb.d/00_init.sh")
            .withCopyFileToContainer(MountableFile.forHostPath("../db/sql/01_schema.sql"), "/opt/ticket-sql/01_schema.sql")
            .withCopyFileToContainer(MountableFile.forHostPath("../db/sql/02_ticket_pkg.sql"), "/opt/ticket-sql/02_ticket_pkg.sql");

    static TicketRepository repo;

    @BeforeAll
    static void connect() {
        repo = new TicketRepository(new JdbcTemplate(
                new DriverManagerDataSource(ORACLE.getJdbcUrl(), ORACLE.getUsername(), ORACLE.getPassword())));
    }

    /** Unit vector in 384 dims pointing mostly along axis 0, tilted towards axis 1 by {@code tilt}. */
    private static float[] vector(double tilt) {
        float[] v = new float[384];
        v[0] = (float) Math.cos(tilt);
        v[1] = (float) Math.sin(tilt);
        return v;
    }

    private static long newTicket(String subject, double tilt) {
        return repo.create(new NewTicket(subject, "body of " + subject, "Acme", Priority.HIGH, 0.8, vector(tilt)), "test");
    }

    @Test
    void fullLifecycleWithVectorSearchAndAudit() {
        long solvedNear = newTicket("near", 0.1);
        long solvedFar = newTicket("far", 1.4);
        repo.resolve(solvedNear, "Fix for near", "seed");
        repo.resolve(solvedFar, "Fix for far", "seed");

        long incoming = newTicket("incoming", 0.0);
        List<SimilarTicket> similar = repo.findSimilar(incoming, 5);
        assertThat(similar).extracting(SimilarTicket::id).startsWith(solvedNear, solvedFar);
        assertThat(similar.get(0).distance()).isCloseTo(1 - Math.cos(0.1), org.assertj.core.data.Offset.offset(1e-4));
        assertThat(similar.get(0).resolution()).isEqualTo("Fix for near");

        repo.saveDraft(incoming, new Draft("Try this [#" + solvedNear + "]", List.of(solvedNear), true, "test-model"), "assistant");
        Ticket drafted = repo.findById(incoming).orElseThrow();
        assertThat(drafted.status()).isEqualTo(TicketStatus.DRAFTED);
        assertThat(drafted.draft().citedTicketIds()).containsExactly(solvedNear);
        assertThat(drafted.draft().source()).isEqualTo("test-model");
        assertThat(repo.findCited(incoming, List.of(solvedNear))).hasSize(1);

        repo.resolve(incoming, "Approved reply", "reviewer");
        Ticket solved = repo.findById(incoming).orElseThrow();
        assertThat(solved.status()).isEqualTo(TicketStatus.SOLVED);
        assertThat(solved.resolution().text()).isEqualTo("Approved reply");
        assertThat(solved.resolution().resolvedBy()).isEqualTo("reviewer");
        assertThat(repo.auditTrail(incoming)).extracting(AuditEntry::newStatus).containsExactly("NEW", "DRAFTED", "SOLVED");

        assertThatThrownBy(() -> repo.resolve(incoming, "again", "reviewer")).isInstanceOf(InvalidTransitionException.class);
    }

    @Test
    void unknownTicketRaisesNotFound() {
        assertThatThrownBy(() -> repo.saveDraft(999_999, new Draft("x", List.of(), false, "t"), "a"))
                .isInstanceOf(TicketNotFoundException.class);
    }

    @Test
    void liveListExcludesNothingCreatedThroughTheApi() {
        long id = newTicket("listed", 0.5);
        assertThat(repo.list(TicketStatus.NEW, 50)).extracting(t -> t.id()).contains(id);
    }
}
