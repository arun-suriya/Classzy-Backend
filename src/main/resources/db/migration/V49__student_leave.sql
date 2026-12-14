-- Student / Parent portal > Leave Application.
-- Requests keep living in school_att_leaves (so the office and teachers see them as before); this adds allowances,
-- rules, supporting documents and a decision remark.
ALTER TABLE school_att_leaves ADD COLUMN IF NOT EXISTS decision_note VARCHAR(500);
ALTER TABLE school_att_leaves ADD COLUMN IF NOT EXISTS created_at TIMESTAMPTZ NOT NULL DEFAULT now();

CREATE TABLE sleave_policy (
    institution_id BIGINT      NOT NULL REFERENCES institutions (id) ON DELETE CASCADE,
    leave_type     VARCHAR(30) NOT NULL,
    days_per_year  INT         NOT NULL CHECK (days_per_year BETWEEN 0 AND 366),
    doc_after_days INT         CHECK (doc_after_days BETWEEN 0 AND 60),
    notes          VARCHAR(300),
    PRIMARY KEY (institution_id, leave_type)
);

CREATE TABLE sleave_settings (
    institution_id BIGINT PRIMARY KEY REFERENCES institutions (id) ON DELETE CASCADE,
    advance_days   INT  NOT NULL DEFAULT 0 CHECK (advance_days BETWEEN 0 AND 30),
    max_days       INT  NOT NULL DEFAULT 15 CHECK (max_days BETWEEN 1 AND 60),
    backdate_days  INT  NOT NULL DEFAULT 7 CHECK (backdate_days BETWEEN 0 AND 30),
    guidelines     VARCHAR(1000),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE sleave_docs (
    id             BIGSERIAL PRIMARY KEY,
    leave_id       BIGINT       NOT NULL REFERENCES school_att_leaves (id) ON DELETE CASCADE,
    institution_id BIGINT       NOT NULL REFERENCES institutions (id) ON DELETE CASCADE,
    file_name      VARCHAR(200) NOT NULL,
    content_type   VARCHAR(120) NOT NULL,
    size_bytes     BIGINT       NOT NULL,
    data           BYTEA        NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_sleave_docs ON sleave_docs (leave_id);
