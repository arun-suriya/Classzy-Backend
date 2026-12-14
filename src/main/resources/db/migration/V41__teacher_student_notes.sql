-- Teacher portal: notes a teacher keeps about a student (behaviour, academic, health ...), with an optional follow-up date.
-- Notes belong to the school: every teacher of that class can read them, only the author can change or delete one.
CREATE TABLE tch_student_notes (
    id               BIGSERIAL PRIMARY KEY,
    institution_id   BIGINT        NOT NULL REFERENCES institutions (id) ON DELETE CASCADE,
    student_id       BIGINT        NOT NULL REFERENCES students (id) ON DELETE CASCADE,
    teacher_id       BIGINT        REFERENCES teachers (id) ON DELETE SET NULL,
    teacher_name     VARCHAR(200)  NOT NULL,
    category         VARCHAR(12)   NOT NULL CHECK (category IN ('BEHAVIOUR', 'ACADEMIC', 'ATTENDANCE', 'HEALTH', 'ACHIEVEMENT', 'OTHER')),
    note_date        DATE          NOT NULL,
    note             VARCHAR(2000) NOT NULL,
    follow_up_date   DATE,
    follow_up_status VARCHAR(9)    NOT NULL DEFAULT 'NONE' CHECK (follow_up_status IN ('NONE', 'PENDING', 'COMPLETED')),
    completed_at     TIMESTAMPTZ,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT ck_note_follow CHECK ((follow_up_date IS NULL) = (follow_up_status = 'NONE'))
);
CREATE INDEX ix_stnote_student ON tch_student_notes (student_id, note_date DESC);
CREATE INDEX ix_stnote_inst ON tch_student_notes (institution_id, note_date DESC);
