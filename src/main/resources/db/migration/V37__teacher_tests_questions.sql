-- Teacher portal > Assignments and Examinations: attachments, question bank, teacher-created tests.
CREATE TABLE school_files (
    id             BIGSERIAL PRIMARY KEY,
    institution_id BIGINT       NOT NULL REFERENCES institutions (id) ON DELETE CASCADE,
    file_name      VARCHAR(200) NOT NULL,
    content_type   VARCHAR(120) NOT NULL,
    size_bytes     BIGINT       NOT NULL,
    data           BYTEA        NOT NULL,
    uploaded_by    VARCHAR(200),
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_school_files_inst ON school_files (institution_id);

ALTER TABLE school_homework    ADD COLUMN file_id BIGINT REFERENCES school_files (id) ON DELETE SET NULL;
ALTER TABLE school_assignments ADD COLUMN file_id BIGINT REFERENCES school_files (id) ON DELETE SET NULL;

-- a paper made by a teacher from the portal: who made it, the instructions and the question paper file
ALTER TABLE school_exam_papers ADD COLUMN teacher_id   BIGINT REFERENCES teachers (id) ON DELETE SET NULL;
ALTER TABLE school_exam_papers ADD COLUMN instructions VARCHAR(2000);
ALTER TABLE school_exam_papers ADD COLUMN file_id      BIGINT REFERENCES school_files (id) ON DELETE SET NULL;

CREATE TABLE school_question_bank (
    id             BIGSERIAL PRIMARY KEY,
    institution_id BIGINT        NOT NULL REFERENCES institutions (id) ON DELETE CASCADE,
    teacher_id     BIGINT        NOT NULL REFERENCES teachers (id) ON DELETE CASCADE,
    subject_id     BIGINT REFERENCES subjects (id) ON DELETE SET NULL,
    topic          VARCHAR(80),
    qtype          VARCHAR(16)   NOT NULL,
    question       VARCHAR(2000) NOT NULL,
    marks          INTEGER       NOT NULL DEFAULT 1,
    created_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT ck_qb_type  CHECK (qtype IN ('COMPREHENSION', 'MCQ', 'SHORT', 'LONG', 'TRUE_FALSE')),
    CONSTRAINT ck_qb_marks CHECK (marks BETWEEN 1 AND 100)
);
CREATE INDEX ix_qb_teacher ON school_question_bank (teacher_id, subject_id);
