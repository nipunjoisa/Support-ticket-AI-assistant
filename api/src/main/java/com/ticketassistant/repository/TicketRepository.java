package com.ticketassistant.repository;

import com.ticketassistant.domain.AuditEntry;
import com.ticketassistant.domain.Draft;
import com.ticketassistant.domain.NewTicket;
import com.ticketassistant.domain.Priority;
import com.ticketassistant.domain.Resolution;
import com.ticketassistant.domain.SimilarTicket;
import com.ticketassistant.domain.Ticket;
import com.ticketassistant.domain.TicketStatus;
import com.ticketassistant.domain.TicketSummary;
import java.sql.CallableStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import oracle.jdbc.OracleType;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * Oracle access. Writes go through the ticket_pkg PL/SQL package (validation + audit);
 * reads are plain SQL, and similarity search uses VECTOR_DISTANCE on the embedding column.
 */
@Repository
public class TicketRepository {

    private static final String TICKET_SELECT = """
            SELECT t.id, t.subject, t.body, t.customer, t.category, t.priority, t.priority_confidence,
                   t.status, t.draft_reply, t.draft_citations, t.draft_answerable, t.draft_source,
                   t.created_at, t.updated_at, r.resolution_text, r.resolved_by, r.resolved_at
              FROM tickets t
              LEFT JOIN resolutions r ON r.ticket_id = t.id""";

    /**
     * Nearest solved tickets to an existing ticket. The query vector is read inside the
     * database (subquery q), so the embedding never travels back to Java.
     */
    private static final String SIMILAR_SQL = """
            SELECT t.id, t.subject, t.body, r.resolution_text,
                   VECTOR_DISTANCE(t.embedding, q.embedding, COSINE) AS distance
              FROM tickets t
              JOIN resolutions r ON r.ticket_id = t.id
             CROSS JOIN (SELECT embedding FROM tickets WHERE id = ?) q
             WHERE t.status = 'SOLVED'
               AND t.id <> ?
               AND t.embedding IS NOT NULL
             ORDER BY distance
             FETCH FIRST ? ROWS ONLY""";

    private final JdbcTemplate jdbc;

    public TicketRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---------------------------------------------------------------- writes

    public long create(NewTicket t, String actor) {
        return call("{call ticket_pkg.create_ticket(?, ?, ?, ?, ?, ?, ?, ?, ?, ?)}", cs -> {
            cs.setNull(1, Types.VARCHAR);                // external_ref: only set for imported history
            cs.setString(2, t.subject());
            cs.setString(3, t.body());
            cs.setString(4, t.customer());
            cs.setNull(5, Types.VARCHAR);                // category: not predicted yet
            cs.setString(6, t.priority().name());
            cs.setDouble(7, t.priorityConfidence());
            cs.setObject(8, t.embedding(), OracleType.VECTOR_FLOAT32);
            cs.setString(9, actor);
            cs.registerOutParameter(10, Types.NUMERIC);
            cs.execute();
            return cs.getLong(10);
        });
    }

    public void saveDraft(long ticketId, Draft draft, String actor) {
        call("{call ticket_pkg.save_draft(?, ?, ?, ?, ?, ?)}", cs -> {
            cs.setLong(1, ticketId);
            cs.setString(2, draft.reply());
            cs.setString(3, joinIds(draft.citedTicketIds()));
            cs.setInt(4, draft.answerable() ? 1 : 0);
            cs.setString(5, draft.source());
            cs.setString(6, actor);
            cs.execute();
            return null;
        });
    }

    public void resolve(long ticketId, String resolution, String resolvedBy) {
        call("{call ticket_pkg.resolve_ticket(?, ?, ?)}", cs -> {
            cs.setLong(1, ticketId);
            cs.setString(2, resolution);
            cs.setString(3, resolvedBy);
            cs.execute();
            return null;
        });
    }

    // ---------------------------------------------------------------- reads

    public Optional<Ticket> findById(long id) {
        List<Ticket> rows = jdbc.query(TICKET_SELECT + " WHERE t.id = ?", TICKET_MAPPER, id);
        return rows.stream().findFirst();
    }

    /** Live tickets (not the imported history), newest first. */
    public List<TicketSummary> list(TicketStatus status, int limit) {
        String sql = """
                SELECT id, subject, customer, priority, status, created_at
                  FROM tickets
                 WHERE external_ref IS NULL %s
                 ORDER BY created_at DESC, id DESC
                 FETCH FIRST ? ROWS ONLY""".formatted(status == null ? "" : "AND status = ?");
        Object[] args = status == null ? new Object[] {limit} : new Object[] {status.name(), limit};
        return jdbc.query(sql, (rs, i) -> new TicketSummary(
                rs.getLong("id"),
                rs.getString("subject"),
                rs.getString("customer"),
                Priority.valueOf(rs.getString("priority")),
                TicketStatus.valueOf(rs.getString("status")),
                instant(rs.getTimestamp("created_at"))), args);
    }

    public List<SimilarTicket> findSimilar(long ticketId, int k) {
        return jdbc.query(SIMILAR_SQL, SIMILAR_MAPPER, ticketId, ticketId, k);
    }

    /** The specific solved tickets a draft cites, with their distance to this ticket. */
    public List<SimilarTicket> findCited(long ticketId, List<Long> citedIds) {
        if (citedIds.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(", ", Collections.nCopies(citedIds.size(), "?"));
        String sql = """
                SELECT t.id, t.subject, t.body, r.resolution_text,
                       VECTOR_DISTANCE(t.embedding, q.embedding, COSINE) AS distance
                  FROM tickets t
                  JOIN resolutions r ON r.ticket_id = t.id
                 CROSS JOIN (SELECT embedding FROM tickets WHERE id = ?) q
                 WHERE t.id IN (%s)
                 ORDER BY distance""".formatted(placeholders);
        List<Object> args = new ArrayList<>();
        args.add(ticketId);
        args.addAll(citedIds);
        return jdbc.query(sql, SIMILAR_MAPPER, args.toArray());
    }

    public List<AuditEntry> auditTrail(long ticketId) {
        return jdbc.query("""
                SELECT old_status, new_status, changed_by, note, changed_at
                  FROM ticket_audit WHERE ticket_id = ? ORDER BY changed_at, id""",
                (rs, i) -> new AuditEntry(
                        rs.getString("old_status"),
                        rs.getString("new_status"),
                        rs.getString("changed_by"),
                        rs.getString("note"),
                        instant(rs.getTimestamp("changed_at"))),
                ticketId);
    }

    // ---------------------------------------------------------------- helpers

    @FunctionalInterface
    private interface CallableWork<T> {
        T run(CallableStatement cs) throws SQLException;
    }

    private <T> T call(String sql, CallableWork<T> work) {
        try {
            return jdbc.execute((ConnectionCallback<T>) con -> {
                try (CallableStatement cs = con.prepareCall(sql)) {
                    return work.run(cs);
                }
            });
        } catch (DataAccessException e) {
            throw OracleErrors.translate(e);
        }
    }

    static String joinIds(List<Long> ids) {
        return ids.isEmpty() ? null : ids.stream().map(String::valueOf).collect(Collectors.joining(","));
    }

    static List<Long> parseIds(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        return Arrays.stream(csv.split(",")).map(String::trim).filter(s -> !s.isEmpty()).map(Long::valueOf).toList();
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    private static final RowMapper<SimilarTicket> SIMILAR_MAPPER = (rs, i) -> new SimilarTicket(
            rs.getLong("id"),
            rs.getString("subject"),
            rs.getString("body"),
            rs.getString("resolution_text"),
            rs.getDouble("distance"));

    private static final RowMapper<Ticket> TICKET_MAPPER = (ResultSet rs, int i) -> {
        String reply = rs.getString("draft_reply");
        Draft draft = reply == null ? null : new Draft(
                reply,
                parseIds(rs.getString("draft_citations")),
                rs.getInt("draft_answerable") == 1,
                rs.getString("draft_source"));
        String resolutionText = rs.getString("resolution_text");
        Resolution resolution = resolutionText == null ? null : new Resolution(
                resolutionText, rs.getString("resolved_by"), instant(rs.getTimestamp("resolved_at")));
        java.math.BigDecimal confidence = rs.getBigDecimal("priority_confidence");
        return new Ticket(
                rs.getLong("id"),
                rs.getString("subject"),
                rs.getString("body"),
                rs.getString("customer"),
                rs.getString("category"),
                Priority.valueOf(rs.getString("priority")),
                confidence == null ? null : confidence.doubleValue(),
                TicketStatus.valueOf(rs.getString("status")),
                draft,
                resolution,
                instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("updated_at")));
    };
}
