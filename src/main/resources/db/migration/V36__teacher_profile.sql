-- Teacher portal > My Profile: notification and display preferences, qualification verification status.
CREATE TABLE school_teacher_prefs (
    teacher_id         BIGINT PRIMARY KEY REFERENCES teachers (id) ON DELETE CASCADE,
    institution_id     BIGINT      NOT NULL REFERENCES institutions (id) ON DELETE CASCADE,
    n_assign_email     BOOLEAN     NOT NULL DEFAULT TRUE,
    n_assign_app       BOOLEAN     NOT NULL DEFAULT TRUE,
    n_parent_email     BOOLEAN     NOT NULL DEFAULT TRUE,
    n_parent_app       BOOLEAN     NOT NULL DEFAULT TRUE,
    n_announce_email   BOOLEAN     NOT NULL DEFAULT TRUE,
    n_announce_app     BOOLEAN     NOT NULL DEFAULT TRUE,
    language           VARCHAR(20) NOT NULL DEFAULT 'English',
    time_zone          VARCHAR(40) NOT NULL DEFAULT 'Asia/Kolkata',
    date_format        VARCHAR(20) NOT NULL DEFAULT 'DD MMM YYYY',
    default_section_id BIGINT REFERENCES sections (id) ON DELETE SET NULL,
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT now()
);
ALTER TABLE school_teacher_quals ADD COLUMN status VARCHAR(12) NOT NULL DEFAULT 'PENDING';
ALTER TABLE school_teacher_quals ADD CONSTRAINT ck_tq_status CHECK (status IN ('PENDING', 'VERIFIED'));
