-- All writes to tickets go through this package so that every status change is
-- validated and audited in one place.
--
-- Error codes raised (mapped to HTTP statuses by the Spring Boot API):
--   -20001  invalid status transition   -> 409 Conflict
--   -20002  ticket not found            -> 404 Not Found
--   -20003  invalid argument            -> 400 Bad Request

CREATE OR REPLACE PACKAGE ticket_pkg AS
    c_new      CONSTANT VARCHAR2(20) := 'NEW';
    c_drafted  CONSTANT VARCHAR2(20) := 'DRAFTED';
    c_solved   CONSTANT VARCHAR2(20) := 'SOLVED';

    PROCEDURE create_ticket(
        p_external_ref  IN  VARCHAR2,
        p_subject       IN  VARCHAR2,
        p_body          IN  CLOB,
        p_customer      IN  VARCHAR2,
        p_category      IN  VARCHAR2,
        p_priority      IN  VARCHAR2,
        p_confidence    IN  NUMBER,
        p_embedding     IN  VECTOR,
        p_created_by    IN  VARCHAR2,
        p_ticket_id     OUT NUMBER);

    -- Stores an AI draft and moves NEW -> DRAFTED (or DRAFTED -> DRAFTED on regenerate).
    PROCEDURE save_draft(
        p_ticket_id   IN NUMBER,
        p_draft       IN CLOB,
        p_citations   IN VARCHAR2,
        p_answerable  IN NUMBER,
        p_source      IN VARCHAR2,
        p_actor       IN VARCHAR2);

    -- Records the approved (possibly edited) reply as the resolution and marks the
    -- ticket SOLVED, which makes it available to future similar-ticket searches.
    PROCEDURE resolve_ticket(
        p_ticket_id    IN NUMBER,
        p_resolution   IN CLOB,
        p_resolved_by  IN VARCHAR2);

    PROCEDURE change_status(
        p_ticket_id   IN NUMBER,
        p_new_status  IN VARCHAR2,
        p_actor       IN VARCHAR2,
        p_note        IN VARCHAR2 DEFAULT NULL);
END ticket_pkg;
/

CREATE OR REPLACE PACKAGE BODY ticket_pkg AS

    FUNCTION lock_status(p_ticket_id IN NUMBER) RETURN VARCHAR2 IS
        l_status tickets.status%TYPE;
    BEGIN
        SELECT status INTO l_status FROM tickets WHERE id = p_ticket_id FOR UPDATE;
        RETURN l_status;
    EXCEPTION
        WHEN NO_DATA_FOUND THEN
            raise_application_error(-20002, 'Ticket ' || p_ticket_id || ' not found');
    END lock_status;

    FUNCTION is_allowed(p_from IN VARCHAR2, p_to IN VARCHAR2) RETURN BOOLEAN IS
    BEGIN
        RETURN (p_from = c_new     AND p_to IN (c_drafted, c_solved))
            OR (p_from = c_drafted AND p_to IN (c_drafted, c_solved));
    END is_allowed;

    PROCEDURE write_audit(
        p_ticket_id IN NUMBER, p_old IN VARCHAR2, p_new IN VARCHAR2,
        p_actor IN VARCHAR2, p_note IN VARCHAR2) IS
    BEGIN
        INSERT INTO ticket_audit (ticket_id, old_status, new_status, changed_by, note)
        VALUES (p_ticket_id, p_old, p_new, NVL(p_actor, 'system'), SUBSTR(p_note, 1, 1000));
    END write_audit;

    PROCEDURE require(p_condition IN BOOLEAN, p_message IN VARCHAR2) IS
    BEGIN
        IF p_condition IS NULL OR NOT p_condition THEN
            raise_application_error(-20003, p_message);
        END IF;
    END require;

    PROCEDURE create_ticket(
        p_external_ref  IN  VARCHAR2,
        p_subject       IN  VARCHAR2,
        p_body          IN  CLOB,
        p_customer      IN  VARCHAR2,
        p_category      IN  VARCHAR2,
        p_priority      IN  VARCHAR2,
        p_confidence    IN  NUMBER,
        p_embedding     IN  VECTOR,
        p_created_by    IN  VARCHAR2,
        p_ticket_id     OUT NUMBER) IS
    BEGIN
        require(TRIM(p_subject) IS NOT NULL, 'subject is required');
        require(p_body IS NOT NULL AND DBMS_LOB.GETLENGTH(p_body) > 0, 'body is required');
        require(p_priority IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL'), 'invalid priority ' || p_priority);

        INSERT INTO tickets (external_ref, subject, body, customer, category,
                             priority, priority_confidence, status, embedding)
        VALUES (p_external_ref, TRIM(p_subject), p_body, p_customer, p_category,
                p_priority, p_confidence, c_new, p_embedding)
        RETURNING id INTO p_ticket_id;

        write_audit(p_ticket_id, NULL, c_new, p_created_by, 'Ticket created, predicted priority ' || p_priority);
    END create_ticket;

    PROCEDURE change_status(
        p_ticket_id   IN NUMBER,
        p_new_status  IN VARCHAR2,
        p_actor       IN VARCHAR2,
        p_note        IN VARCHAR2 DEFAULT NULL) IS
        l_old tickets.status%TYPE;
    BEGIN
        l_old := lock_status(p_ticket_id);
        IF NOT is_allowed(l_old, p_new_status) THEN
            raise_application_error(-20001,
                'Cannot move ticket ' || p_ticket_id || ' from ' || l_old || ' to ' || p_new_status);
        END IF;

        UPDATE tickets SET status = p_new_status, updated_at = SYSTIMESTAMP WHERE id = p_ticket_id;
        write_audit(p_ticket_id, l_old, p_new_status, p_actor, p_note);
    END change_status;

    PROCEDURE save_draft(
        p_ticket_id   IN NUMBER,
        p_draft       IN CLOB,
        p_citations   IN VARCHAR2,
        p_answerable  IN NUMBER,
        p_source      IN VARCHAR2,
        p_actor       IN VARCHAR2) IS
    BEGIN
        require(p_draft IS NOT NULL, 'draft is required');
        change_status(p_ticket_id, c_drafted, p_actor,
                      'Draft generated, cites [' || NVL(p_citations, '-') || ']');
        UPDATE tickets
           SET draft_reply = p_draft,
               draft_citations = p_citations,
               draft_answerable = p_answerable,
               draft_source = p_source
         WHERE id = p_ticket_id;
    END save_draft;

    PROCEDURE resolve_ticket(
        p_ticket_id    IN NUMBER,
        p_resolution   IN CLOB,
        p_resolved_by  IN VARCHAR2) IS
    BEGIN
        require(p_resolution IS NOT NULL AND DBMS_LOB.GETLENGTH(p_resolution) > 0, 'resolution is required');
        require(TRIM(p_resolved_by) IS NOT NULL, 'resolved_by is required');
        change_status(p_ticket_id, c_solved, p_resolved_by, 'Reply approved');
        INSERT INTO resolutions (ticket_id, resolution_text, resolved_by)
        VALUES (p_ticket_id, p_resolution, p_resolved_by);
    END resolve_ticket;

END ticket_pkg;
/

SHOW ERRORS PACKAGE BODY ticket_pkg
