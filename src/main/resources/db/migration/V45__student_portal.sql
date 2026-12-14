-- Student / Parent portal: remembers which announcements and messages a login has already opened (drives the bell).
-- source: 'A' = school_announcements, 'M' = tch_messages
CREATE TABLE stu_reads (
    user_id BIGINT  NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    source  CHAR(1) NOT NULL CHECK (source IN ('A', 'M')),
    item_id BIGINT  NOT NULL,
    PRIMARY KEY (user_id, source, item_id)
);
