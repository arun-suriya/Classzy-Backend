-- Student / Parent portal > Assignments: online submissions (files + note) and "marked as read" for feedback.
-- kind: ASSIGNMENT = school_assignments, HOMEWORK = school_homework. Marks and teacher remarks stay in school_assignment_submissions.
CREATE TABLE stu_submissions (
    id             BIGSERIAL PRIMARY KEY,
    institution_id BIGINT       NOT NULL REFERENCES institutions (id) ON DELETE CASCADE,
    student_id     BIGINT       NOT NULL REFERENCES students (id) ON DELETE CASCADE,
    kind           VARCHAR(12)  NOT NULL CHECK (kind IN ('ASSIGNMENT', 'HOMEWORK')),
    ref_id         BIGINT       NOT NULL,
    status         VARCHAR(12)  NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'SUBMITTED')),
    note           VARCHAR(1000),
    submitted_at   TIMESTAMPTZ,
    submitted_by   VARCHAR(200),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    UNIQUE (student_id, kind, ref_id)
);
CREATE INDEX ix_stu_sub_inst ON stu_submissions (institution_id, student_id);

CREATE TABLE stu_submission_files (
    id             BIGSERIAL PRIMARY KEY,
    submission_id  BIGINT       NOT NULL REFERENCES stu_submissions (id) ON DELETE CASCADE,
    institution_id BIGINT       NOT NULL REFERENCES institutions (id) ON DELETE CASCADE,
    file_name      VARCHAR(200) NOT NULL,
    content_type   VARCHAR(120) NOT NULL,
    size_bytes     BIGINT       NOT NULL,
    data           BYTEA        NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_stu_sub_files ON stu_submission_files (submission_id);

CREATE TABLE stu_asg_reads (
    user_id BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    kind    VARCHAR(12) NOT NULL,
    ref_id  BIGINT      NOT NULL,
    PRIMARY KEY (user_id, kind, ref_id)
);
