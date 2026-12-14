-- Fees & Payments for the Student / Parent portal and the school office.
-- Prefix sfee_ so nothing clashes with other finance tables.
--   sfee_items          what the school charges (per class and/or term)
--   sfee_payments       a payment made by a parent online (PENDING until the office verifies it) or recorded by the office (PAID)
--   sfee_payment_lines  which fee items a payment covers
CREATE TABLE sfee_items (
    id             BIGSERIAL PRIMARY KEY,
    institution_id BIGINT         NOT NULL REFERENCES institutions (id) ON DELETE CASCADE,
    class_id       BIGINT REFERENCES school_classes (id) ON DELETE CASCADE,
    term_id        BIGINT REFERENCES terms (id) ON DELETE SET NULL,
    name           VARCHAR(120)   NOT NULL,
    description    VARCHAR(300),
    amount         NUMERIC(12, 2) NOT NULL CHECK (amount > 0),
    due_date       DATE           NOT NULL,
    optional       BOOLEAN        NOT NULL DEFAULT FALSE,
    remarks        VARCHAR(200),
    active         BOOLEAN        NOT NULL DEFAULT TRUE,
    created_at     TIMESTAMPTZ    NOT NULL DEFAULT now()
);
CREATE INDEX ix_sfee_items ON sfee_items (institution_id, class_id, term_id);

CREATE TABLE sfee_payments (
    id             BIGSERIAL PRIMARY KEY,
    institution_id BIGINT         NOT NULL REFERENCES institutions (id) ON DELETE CASCADE,
    student_id     BIGINT         NOT NULL REFERENCES students (id) ON DELETE CASCADE,
    receipt_no     VARCHAR(30),
    txn_ref        VARCHAR(60),
    method         VARCHAR(20)    NOT NULL,
    amount         NUMERIC(12, 2) NOT NULL CHECK (amount > 0),
    status         VARCHAR(10)    NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'PAID', 'REJECTED')),
    source         VARCHAR(8)     NOT NULL DEFAULT 'PORTAL' CHECK (source IN ('PORTAL', 'OFFICE')),
    payer_ref      VARCHAR(100),
    note           VARCHAR(300),
    created_by     VARCHAR(200),
    paid_at        TIMESTAMPTZ    NOT NULL DEFAULT now(),
    verified_by    VARCHAR(200),
    verified_at    TIMESTAMPTZ,
    reject_reason  VARCHAR(300),
    created_at     TIMESTAMPTZ    NOT NULL DEFAULT now()
);
CREATE INDEX ix_sfee_pay_student ON sfee_payments (institution_id, student_id, status);
CREATE UNIQUE INDEX uq_sfee_receipt ON sfee_payments (institution_id, receipt_no) WHERE receipt_no IS NOT NULL;

CREATE TABLE sfee_payment_lines (
    id          BIGSERIAL PRIMARY KEY,
    payment_id  BIGINT         NOT NULL REFERENCES sfee_payments (id) ON DELETE CASCADE,
    item_id     BIGINT         NOT NULL REFERENCES sfee_items (id) ON DELETE RESTRICT,
    amount      NUMERIC(12, 2) NOT NULL
);
CREATE INDEX ix_sfee_lines_item ON sfee_payment_lines (item_id);

CREATE TABLE sfee_settings (
    institution_id BIGINT PRIMARY KEY REFERENCES institutions (id) ON DELETE CASCADE,
    instructions   VARCHAR(1000),
    upi_id         VARCHAR(100),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);
