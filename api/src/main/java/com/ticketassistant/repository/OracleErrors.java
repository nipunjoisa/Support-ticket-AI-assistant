package com.ticketassistant.repository;

import com.ticketassistant.domain.InvalidTransitionException;
import com.ticketassistant.domain.TicketNotFoundException;
import java.sql.SQLException;
import org.springframework.dao.DataAccessException;

/** Maps the raise_application_error codes from ticket_pkg to domain exceptions. */
final class OracleErrors {
    static final int INVALID_TRANSITION = 20001;
    static final int NOT_FOUND = 20002;
    static final int INVALID_ARGUMENT = 20003;

    private OracleErrors() {
    }

    static RuntimeException translate(DataAccessException e) {
        SQLException sql = findSqlException(e);
        if (sql == null) {
            return e;
        }
        String message = cleanMessage(sql.getMessage());
        return switch (sql.getErrorCode()) {
            case INVALID_TRANSITION -> new InvalidTransitionException(message);
            case NOT_FOUND -> new TicketNotFoundException(message);
            case INVALID_ARGUMENT -> new IllegalArgumentException(message);
            default -> e;
        };
    }

    /** "ORA-20001: Cannot move ...\nORA-06512: at ..." -> "Cannot move ..." */
    static String cleanMessage(String raw) {
        if (raw == null) {
            return "";
        }
        String first = raw.lines().findFirst().orElse(raw).trim();
        return first.replaceFirst("^ORA-\\d{5}:\\s*", "");
    }

    private static SQLException findSqlException(Throwable t) {
        while (t != null) {
            if (t instanceof SQLException sql) {
                return sql;
            }
            t = t.getCause();
        }
        return null;
    }
}
