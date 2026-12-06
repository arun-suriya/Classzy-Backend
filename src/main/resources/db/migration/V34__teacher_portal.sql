-- Teacher portal: a teacher's login (users.email) is matched to their staff record (teachers.email).
-- Adds the self-written "about" text and the qualifications a teacher keeps on their own profile.
ALTER TABLE teachers ADD COLUMN about VARCHAR(1000);

CREATE TABLE school_teacher_quals (
    id             BIGSERIAL PRIMARY KEY,
    institution_id BIGINT       NOT NULL REFERENCES institutions (id) ON DELETE CASCADE,
    teacher_id     BIGINT       NOT NULL REFERENCES teachers (id) ON DELETE CASCADE,
    title          VARCHAR(120) NOT NULL,
    institute      VARCHAR(160),
    year_done      INT,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_tq_year CHECK (year_done IS NULL OR year_done BETWEEN 1950 AND 2100)
);
CREATE INDEX ix_tq_teacher ON school_teacher_quals (teacher_id);

-- Resolving the logged-in user to a staff record is by e-mail, case-insensitively.
CREATE INDEX ix_teachers_email_lower ON teachers (institution_id, lower(email));
