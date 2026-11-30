package com.ticketassistant.web;

import com.ticketassistant.domain.DependencyUnavailableException;
import com.ticketassistant.domain.InvalidTransitionException;
import com.ticketassistant.domain.TicketNotFoundException;
import jakarta.validation.ConstraintViolationException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.lang.NonNull;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Turns exceptions into RFC 9457 problem+json responses. */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(TicketNotFoundException.class)
    ProblemDetail notFound(TicketNotFoundException e) {
        return problem(HttpStatus.NOT_FOUND, "Ticket not found", e.getMessage());
    }

    @ExceptionHandler(InvalidTransitionException.class)
    ProblemDetail conflict(InvalidTransitionException e) {
        return problem(HttpStatus.CONFLICT, "Invalid status change", e.getMessage());
    }

    @ExceptionHandler({IllegalArgumentException.class, ConstraintViolationException.class})
    ProblemDetail badRequest(RuntimeException e) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid request", e.getMessage());
    }

    @ExceptionHandler(DependencyUnavailableException.class)
    ProblemDetail unavailable(DependencyUnavailableException e) {
        log.error("dependency failure", e);
        ProblemDetail p = problem(HttpStatus.SERVICE_UNAVAILABLE, "Dependency unavailable",
                "The " + e.dependency() + " is not responding. Try again shortly.");
        p.setProperty("dependency", e.dependency());
        return p;
    }

    @ExceptionHandler(DataAccessResourceFailureException.class)
    ProblemDetail databaseDown(DataAccessResourceFailureException e) {
        log.error("database unavailable", e);
        ProblemDetail p = problem(HttpStatus.SERVICE_UNAVAILABLE, "Dependency unavailable",
                "The database is not responding. Try again shortly.");
        p.setProperty("dependency", "database");
        return p;
    }

    /** Bean-validation failures on request bodies: list each bad field. */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            @NonNull MethodArgumentNotValidException ex, @NonNull HttpHeaders headers,
            @NonNull HttpStatusCode status, @NonNull WebRequest request) {
        Map<String, String> errors = new LinkedHashMap<>();
        ex.getBindingResult().getFieldErrors().forEach(fe -> errors.putIfAbsent(fe.getField(), fe.getDefaultMessage()));
        ProblemDetail p = problem(HttpStatus.BAD_REQUEST, "Validation failed", "One or more fields are invalid");
        p.setProperty("errors", errors);
        return ResponseEntity.badRequest().body(p);
    }

    private static ProblemDetail problem(HttpStatus status, String title, String detail) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(status, detail);
        p.setTitle(title);
        return p;
    }
}
