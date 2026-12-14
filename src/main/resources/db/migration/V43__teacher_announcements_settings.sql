-- Teacher portal > Announcements (category, audience, attachment, read tracking) and Settings (meeting reminders, theme, photo).
ALTER TABLE school_announcements ADD COLUMN category VARCHAR(12) NOT NULL DEFAULT 'GENERAL';
ALTER TABLE school_announcements ADD COLUMN target   VARCHAR(10) NOT NULL DEFAULT 'PARENTS';
ALTER TABLE school_announcements ADD COLUMN file_id  BIGINT REFERENCES school_files (id) ON DELETE SET NULL;
ALTER TABLE school_announcements ADD CONSTRAINT ck_ann_category CHECK (category IN ('GENERAL', 'ACADEMIC', 'EXAM', 'HOMEWORK', 'EVENT', 'HOLIDAY', 'REMINDER'));
ALTER TABLE school_announcements ADD CONSTRAINT ck_ann_target CHECK (target IN ('PARENTS', 'STUDENTS', 'BOTH'));

CREATE TABLE tch_ann_reads (
    teacher_id      BIGINT NOT NULL REFERENCES teachers (id) ON DELETE CASCADE,
    announcement_id BIGINT NOT NULL REFERENCES school_announcements (id) ON DELETE CASCADE,
    PRIMARY KEY (teacher_id, announcement_id)
);

ALTER TABLE school_teacher_prefs ADD COLUMN n_meet_email BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE school_teacher_prefs ADD COLUMN n_meet_app   BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE school_teacher_prefs ADD COLUMN theme        VARCHAR(6)  NOT NULL DEFAULT 'SYSTEM' CHECK (theme IN ('SYSTEM', 'LIGHT', 'DARK'));
ALTER TABLE school_teacher_prefs ADD COLUMN photo_file_id BIGINT REFERENCES school_files (id) ON DELETE SET NULL;
