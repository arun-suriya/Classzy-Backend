-- Student / Parent portal "My Profile": details a student or parent can keep up to date themselves.
-- The school's own record (students table) stays the source for name, date of birth, class and admission number.
CREATE TABLE stu_profile (
    student_id         BIGINT PRIMARY KEY REFERENCES students (id) ON DELETE CASCADE,
    institution_id     BIGINT NOT NULL,
    preferred_name     VARCHAR(100),
    middle_name        VARCHAR(100),
    nationality        VARCHAR(60),
    mother_tongue      VARCHAR(60),
    languages          VARCHAR(200),
    blood_group        VARCHAR(5),
    birth_cert_no      VARCHAR(60),
    national_id        VARCHAR(60),
    house              VARCHAR(60),
    email              VARCHAR(200),
    mobile             VARCHAR(20),
    addr1              VARCHAR(200),
    addr2              VARCHAR(200),
    city               VARCHAR(100),
    state              VARCHAR(100),
    country            VARCHAR(100),
    postal             VARCHAR(12),
    height_cm          NUMERIC(5, 1),
    weight_kg          NUMERIC(5, 1),
    allergies          VARCHAR(300),
    allergy_details    VARCHAR(500),
    conditions         VARCHAR(500),
    medication         VARCHAR(500),
    dietary            VARCHAR(300),
    disabilities       VARCHAR(300),
    learning_support   VARCHAR(300),
    doctor_name        VARCHAR(120),
    doctor_phone       VARCHAR(20),
    hospital           VARCHAR(160),
    vaccination        VARCHAR(100),
    insurance_provider VARCHAR(120),
    policy_no          VARCHAR(60),
    photo_file_id      BIGINT REFERENCES school_files (id) ON DELETE SET NULL,
    updated_by         VARCHAR(200),
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE stu_guardians (
    id             BIGSERIAL PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    student_id     BIGINT NOT NULL REFERENCES students (id) ON DELETE CASCADE,
    name           VARCHAR(160) NOT NULL,
    relation       VARCHAR(40)  NOT NULL,
    is_primary     BOOLEAN NOT NULL DEFAULT FALSE,
    mobile         VARCHAR(20),
    email          VARCHAR(200),
    occupation     VARCHAR(120),
    organization   VARCHAR(160),
    work_phone     VARCHAR(20),
    address        VARCHAR(300),
    pickup         BOOLEAN NOT NULL DEFAULT FALSE,
    acad_notif     BOOLEAN NOT NULL DEFAULT TRUE,
    fee_notif      BOOLEAN NOT NULL DEFAULT TRUE,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX stu_guardians_student ON stu_guardians (student_id);

CREATE TABLE stu_emergency (
    id             BIGSERIAL PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    student_id     BIGINT NOT NULL REFERENCES students (id) ON DELETE CASCADE,
    name           VARCHAR(160) NOT NULL,
    relation       VARCHAR(40)  NOT NULL,
    priority       SMALLINT NOT NULL CHECK (priority BETWEEN 1 AND 5),
    mobile         VARCHAR(20)  NOT NULL,
    alt_mobile     VARCHAR(20),
    email          VARCHAR(200),
    address        VARCHAR(300),
    pickup         BOOLEAN NOT NULL DEFAULT FALSE,
    medical        BOOLEAN NOT NULL DEFAULT FALSE,
    availability   VARCHAR(100),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (student_id, priority)
);

CREATE TABLE stu_docs (
    id             BIGSERIAL PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    student_id     BIGINT NOT NULL REFERENCES students (id) ON DELETE CASCADE,
    name           VARCHAR(160) NOT NULL,
    category       VARCHAR(40)  NOT NULL,
    file_id        BIGINT NOT NULL REFERENCES school_files (id),
    expiry_date    DATE,
    status         VARCHAR(10) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'VERIFIED', 'REJECTED')),
    uploaded_by    VARCHAR(200),
    uploaded_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    reviewed_by    VARCHAR(200),
    reviewed_at    TIMESTAMPTZ
);
CREATE INDEX stu_docs_student ON stu_docs (student_id);
