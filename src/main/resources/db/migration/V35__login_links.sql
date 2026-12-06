-- Links a person's record (staff / student / parent) to their sign-in account in `users`, so the school admin can create
-- and manage logins and every screen agrees about who has one.
ALTER TABLE teachers ADD COLUMN user_id        BIGINT REFERENCES users (id) ON DELETE SET NULL;
ALTER TABLE students ADD COLUMN user_id        BIGINT REFERENCES users (id) ON DELETE SET NULL;
ALTER TABLE students ADD COLUMN parent_user_id BIGINT REFERENCES users (id) ON DELETE SET NULL;

CREATE UNIQUE INDEX uq_teachers_user ON teachers (user_id) WHERE user_id IS NOT NULL;
CREATE UNIQUE INDEX uq_students_user ON students (user_id) WHERE user_id IS NOT NULL;
CREATE INDEX ix_students_parent_user ON students (parent_user_id) WHERE parent_user_id IS NOT NULL;

-- accounts that already exist (for example created from Super Admin > Users) are linked by e-mail, only where that is unambiguous
UPDATE teachers t SET user_id = u.id
  FROM users u
 WHERE t.user_id IS NULL AND t.email IS NOT NULL AND lower(u.email) = lower(t.email) AND u.institution_id = t.institution_id
   AND u.role IN ('TEACHER', 'STAFF')
   AND (SELECT count(*) FROM teachers t2 WHERE t2.institution_id = t.institution_id AND lower(t2.email) = lower(t.email)) = 1;
