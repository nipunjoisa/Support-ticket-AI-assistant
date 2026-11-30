-- Support-ticket assistant schema (Oracle Database 23ai / Free).
-- Run as the application user (see db/init/00_init.sh).
WHENEVER SQLERROR EXIT SQL.SQLCODE

CREATE TABLE tickets (
    id                   NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    external_ref         VARCHAR2(40)  CONSTRAINT tickets_ext_ref_uk UNIQUE,
    subject              VARCHAR2(200) NOT NULL,
    body                 CLOB          NOT NULL,
    customer             VARCHAR2(100),
    category             VARCHAR2(50),
    priority             VARCHAR2(10)  NOT NULL
                         CONSTRAINT tickets_priority_ck CHECK (priority IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
    priority_confidence  NUMBER(5, 4),
    status               VARCHAR2(20)  DEFAULT 'NEW' NOT NULL
                         CONSTRAINT tickets_status_ck CHECK (status IN ('NEW', 'DRAFTED', 'SOLVED')),
    -- 384 dims = sentence-transformers/all-MiniLM-L6-v2, produced by the ML service.
    embedding            VECTOR(384, FLOAT32),
    draft_reply          CLOB,
    draft_citations      VARCHAR2(400),   -- comma-separated ticket ids the draft cites
    draft_answerable     NUMBER(1)
                         CONSTRAINT tickets_answerable_ck CHECK (draft_answerable IN (0, 1)),
    draft_source         VARCHAR2(50),    -- model id, or 'template' when no LLM is configured
    created_at           TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    updated_at           TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL
);

CREATE INDEX tickets_status_ix ON tickets (status, created_at);

-- One accepted resolution per solved ticket. These are what similar-ticket search returns.
CREATE TABLE resolutions (
    id               NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ticket_id        NUMBER NOT NULL
                     CONSTRAINT resolutions_ticket_fk REFERENCES tickets (id)
                     CONSTRAINT resolutions_ticket_uk UNIQUE,
    resolution_text  CLOB          NOT NULL,
    resolved_by      VARCHAR2(100) NOT NULL,
    resolved_at      TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL
);

-- Every status change, written by ticket_pkg.
CREATE TABLE ticket_audit (
    id          NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ticket_id   NUMBER NOT NULL CONSTRAINT ticket_audit_ticket_fk REFERENCES tickets (id),
    old_status  VARCHAR2(20),
    new_status  VARCHAR2(20)  NOT NULL,
    changed_by  VARCHAR2(100) NOT NULL,
    note        VARCHAR2(1000),
    changed_at  TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL
);

CREATE INDEX ticket_audit_ticket_ix ON ticket_audit (ticket_id, changed_at);

-- With a few thousand rows an exact scan (ORDER BY VECTOR_DISTANCE ... FETCH FIRST)
-- takes milliseconds. For large volumes, add an approximate index once data is loaded
-- and switch the query to FETCH APPROX FIRST:
--   CREATE VECTOR INDEX tickets_embedding_ivf ON tickets (embedding)
--     ORGANIZATION NEIGHBOR PARTITIONS DISTANCE COSINE WITH TARGET ACCURACY 95;
