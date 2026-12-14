-- Teacher portal: learning resources (own, school library, shared with colleagues) and parent meetings.

CREATE TABLE tch_resources (
    id             BIGSERIAL PRIMARY KEY,
    institution_id BIGINT        NOT NULL REFERENCES institutions (id) ON DELETE CASCADE,
    teacher_id     BIGINT        REFERENCES teachers (id) ON DELETE SET NULL,
    teacher_name   VARCHAR(200)  NOT NULL,
    title          VARCHAR(200)  NOT NULL,
    section_id     BIGINT        REFERENCES sections (id) ON DELETE SET NULL,
    subject_id     BIGINT        REFERENCES subjects (id) ON DELETE SET NULL,
    topic          VARCHAR(120),
    resource_type  VARCHAR(5)    NOT NULL CHECK (resource_type IN ('PDF', 'DOC', 'SHEET', 'PPT', 'IMAGE', 'LINK')),
    visibility     VARCHAR(8)    NOT NULL DEFAULT 'PRIVATE' CHECK (visibility IN ('PRIVATE', 'TEACHERS', 'SCHOOL')),
    description    VARCHAR(1000),
    file_id        BIGINT        REFERENCES school_files (id) ON DELETE SET NULL,
    link_url       VARCHAR(500),
    created_at     TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_tchres_teacher ON tch_resources (teacher_id, created_at DESC);
CREATE INDEX ix_tchres_school ON tch_resources (institution_id, visibility, created_at DESC);
CREATE INDEX ix_tchres_class ON tch_resources (section_id, subject_id);

CREATE TABLE tch_resource_shares (
    resource_id BIGINT      NOT NULL REFERENCES tch_resources (id) ON DELETE CASCADE,
    teacher_id  BIGINT      NOT NULL REFERENCES teachers (id) ON DELETE CASCADE,
    shared_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (resource_id, teacher_id)
);
CREATE INDEX ix_tchshare_teacher ON tch_resource_shares (teacher_id);

-- Parents have no login yet: a "request" is one the teacher logs after a call or note from the parent.
CREATE TABLE tch_meetings (
    id               BIGSERIAL PRIMARY KEY,
    institution_id   BIGINT        NOT NULL REFERENCES institutions (id) ON DELETE CASCADE,
    teacher_id       BIGINT        NOT NULL REFERENCES teachers (id) ON DELETE CASCADE,
    teacher_name     VARCHAR(200)  NOT NULL,
    section_id       BIGINT        REFERENCES sections (id) ON DELETE SET NULL,
    student_id       BIGINT        NOT NULL REFERENCES students (id) ON DELETE CASCADE,
    guardian_name    VARCHAR(200),
    guardian_relation VARCHAR(60),
    topic            VARCHAR(10)   NOT NULL CHECK (topic IN ('PROGRESS', 'BEHAVIOUR', 'ATTENDANCE', 'GENERAL', 'OTHER')),
    meeting_date     DATE          NOT NULL,
    start_time       TIME          NOT NULL,
    duration_min     INT           NOT NULL CHECK (duration_min BETWEEN 10 AND 180),
    mode             VARCHAR(9)    NOT NULL CHECK (mode IN ('IN_PERSON', 'ONLINE', 'PHONE')),
    place            VARCHAR(300),
    agenda           VARCHAR(1000),
    source           VARCHAR(7)    NOT NULL DEFAULT 'TEACHER' CHECK (source IN ('TEACHER', 'PARENT')),
    status           VARCHAR(10)   NOT NULL DEFAULT 'SCHEDULED' CHECK (status IN ('REQUESTED', 'PROPOSED', 'SCHEDULED', 'COMPLETED', 'CANCELLED', 'DECLINED')),
    requested_on     DATE,
    requested_time   TIME,
    status_note      VARCHAR(300),
    outcome          VARCHAR(13)   CHECK (outcome IN ('ON_TRACK', 'IMPROVING', 'NEEDS_SUPPORT', 'CONCERN', 'NO_SHOW')),
    outcome_notes    VARCHAR(2000),
    follow_up_date   DATE,
    follow_up_status VARCHAR(9)    NOT NULL DEFAULT 'NONE' CHECK (follow_up_status IN ('NONE', 'PENDING', 'COMPLETED')),
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT ck_meet_follow CHECK ((follow_up_date IS NULL) = (follow_up_status = 'NONE'))
);
CREATE INDEX ix_tchmeet_teacher ON tch_meetings (teacher_id, meeting_date);
CREATE INDEX ix_tchmeet_student ON tch_meetings (student_id);
