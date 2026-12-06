-- Teacher portal: messages (inbox, to the school office, to colleagues, parent threads), class announcements by teachers, saved custom reports.
-- Nothing here is delivered by e-mail/SMS: messages are recorded, and the school office is told through its notification bell.

CREATE TABLE tch_messages (
    id                   BIGSERIAL PRIMARY KEY,
    institution_id       BIGINT       NOT NULL REFERENCES institutions (id) ON DELETE CASCADE,
    kind                 VARCHAR(8)   NOT NULL CHECK (kind IN ('TEACHER', 'ADMIN', 'PARENT')),
    direction            VARCHAR(3)   NOT NULL DEFAULT 'OUT' CHECK (direction IN ('OUT', 'IN')),
    sender_teacher_id    BIGINT REFERENCES teachers (id) ON DELETE SET NULL,
    sender_label         VARCHAR(200) NOT NULL,
    recipient_teacher_id BIGINT REFERENCES teachers (id) ON DELETE CASCADE,
    student_id           BIGINT REFERENCES students (id) ON DELETE CASCADE,
    subject              VARCHAR(200) NOT NULL,
    body                 TEXT         NOT NULL,
    file_id              BIGINT REFERENCES school_files (id) ON DELETE SET NULL,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_tchmsg_rcpt ON tch_messages (recipient_teacher_id, created_at DESC);
CREATE INDEX ix_tchmsg_sender ON tch_messages (sender_teacher_id, created_at DESC);
CREATE INDEX ix_tchmsg_student ON tch_messages (student_id, created_at);

-- source: 'T' = tch_messages, 'S' = school_messages (sent by the school office to staff)
CREATE TABLE tch_inbox_reads (
    teacher_id BIGINT  NOT NULL REFERENCES teachers (id) ON DELETE CASCADE,
    source     CHAR(1) NOT NULL,
    message_id BIGINT  NOT NULL,
    PRIMARY KEY (teacher_id, source, message_id)
);

ALTER TABLE school_announcements ADD COLUMN section_id BIGINT REFERENCES sections (id) ON DELETE SET NULL;
ALTER TABLE school_announcements ADD COLUMN teacher_id BIGINT REFERENCES teachers (id) ON DELETE SET NULL;
CREATE INDEX ix_ann_teacher ON school_announcements (teacher_id) WHERE teacher_id IS NOT NULL;

CREATE TABLE tch_saved_reports (
    id             BIGSERIAL PRIMARY KEY,
    institution_id BIGINT       NOT NULL REFERENCES institutions (id) ON DELETE CASCADE,
    teacher_id     BIGINT       NOT NULL REFERENCES teachers (id) ON DELETE CASCADE,
    name           VARCHAR(100) NOT NULL,
    source         VARCHAR(20)  NOT NULL DEFAULT 'STUDENT_RECORDS',
    columns        VARCHAR(300) NOT NULL,
    section_id     BIGINT REFERENCES sections (id) ON DELETE SET NULL,
    term_id        BIGINT REFERENCES terms (id) ON DELETE SET NULL,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uq_tch_saved_report ON tch_saved_reports (teacher_id, lower(name));
