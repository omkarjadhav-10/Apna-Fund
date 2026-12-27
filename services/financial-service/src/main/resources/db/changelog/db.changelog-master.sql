--liquibase formatted sql

--changeset omkar:o2-01 dbms:postgresql
CREATE TABLE fund_accounts (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    fund_id uuid NOT NULL UNIQUE,
    opening_net bigint NOT NULL DEFAULT 0,
    cash bigint NOT NULL DEFAULT 0 CHECK (cash >= 0),
    outstanding_principal bigint NOT NULL DEFAULT 0 CHECK (outstanding_principal >= 0),
    reserved bigint NOT NULL DEFAULT 0 CHECK (reserved >= 0 AND reserved <= cash),
    waiting_exits bigint NOT NULL DEFAULT 0 CHECK (waiting_exits >= 0),
    residual bigint NOT NULL DEFAULT 0,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at timestamptz NOT NULL DEFAULT now()
);
GRANT SELECT, INSERT ON fund_accounts TO financial_runtime;
GRANT UPDATE (cash, outstanding_principal, reserved, waiting_exits, residual, version)
    ON fund_accounts TO financial_runtime;

--changeset omkar:o2-02 dbms:postgresql
CREATE TABLE operations (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    fund_id uuid NOT NULL REFERENCES fund_accounts(fund_id),
    actor_id uuid NOT NULL,
    route text NOT NULL CHECK (btrim(route) <> ''),
    request_digest text NOT NULL CHECK (btrim(request_digest) <> ''),
    idempotency_key uuid NOT NULL,
    transition_status text NOT NULL CHECK (transition_status IN ('PENDING','COMPLETED','FAILED')),
    response_status smallint CHECK (response_status BETWEEN 100 AND 599),
    response jsonb,
    delivery_status text NOT NULL DEFAULT 'PENDING',
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (fund_id, idempotency_key),
    UNIQUE (fund_id, id),
    CHECK (transition_status <> 'COMPLETED' OR (response_status IS NOT NULL AND response IS NOT NULL))
);
GRANT SELECT, INSERT ON operations TO financial_runtime;
GRANT UPDATE (transition_status, response_status, response, delivery_status)
    ON operations TO financial_runtime;

--changeset omkar:o2-03 dbms:postgresql
CREATE TABLE charges (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    fund_id uuid NOT NULL REFERENCES fund_accounts(fund_id),
    membership_id uuid NOT NULL,
    type text NOT NULL CHECK (type IN ('CONTRIBUTION','INTEREST','PENALTY','CATCH_UP')),
    cycle_month date NOT NULL CHECK (extract(day FROM cycle_month) = 1),
    charge_date date NOT NULL,
    loan_id uuid,
    amount bigint NOT NULL CHECK (amount > 0),
    paid_amount bigint NOT NULL DEFAULT 0 CHECK (paid_amount >= 0),
    waived_amount bigint NOT NULL DEFAULT 0 CHECK (waived_amount >= 0),
    status text GENERATED ALWAYS AS (
        CASE WHEN paid_amount = amount - waived_amount THEN 'SETTLED'
             WHEN paid_amount > 0 OR waived_amount > 0 THEN 'PARTIAL'
             ELSE 'DUE' END
    ) STORED,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (fund_id, id),
    CHECK (paid_amount <= amount - waived_amount),
    CHECK ((type = 'INTEREST') = (loan_id IS NOT NULL))
);
CREATE UNIQUE INDEX contribution_cycle ON charges (fund_id, membership_id, cycle_month)
    WHERE type = 'CONTRIBUTION';
CREATE UNIQUE INDEX interest_cycle ON charges (fund_id, loan_id, cycle_month)
    WHERE type = 'INTEREST';
CREATE UNIQUE INDEX penalty_day ON charges (fund_id, membership_id, charge_date)
    WHERE type = 'PENALTY';
GRANT SELECT, INSERT ON charges TO financial_runtime;
GRANT UPDATE (paid_amount, waived_amount) ON charges TO financial_runtime;

--changeset omkar:o2-04 dbms:postgresql
CREATE TABLE ledger_entries (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    fund_id uuid NOT NULL REFERENCES fund_accounts(fund_id),
    operation_id uuid NOT NULL,
    entry_type text NOT NULL CHECK (entry_type IN (
        'CONTRIBUTION','INTEREST','PENALTY','OTHER_INCOME','ADVANCE_IN','ADVANCE_USED',
        'ADVANCE_REFUND','LOAN_OUT','PRINCIPAL_IN','EXPENSE','WRITE_OFF','SETTLEMENT','OPENING','REVERSAL')),
    direction text NOT NULL CHECK (direction IN ('IN','OUT')),
    amount bigint NOT NULL CHECK (amount > 0),
    membership_id uuid,
    source_type text NOT NULL,
    source_id uuid NOT NULL,
    effective_date date NOT NULL,
    is_opening boolean NOT NULL DEFAULT false,
    reverses_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (fund_id, id),
    UNIQUE (fund_id, reverses_id),
    FOREIGN KEY (fund_id, operation_id) REFERENCES operations(fund_id, id),
    FOREIGN KEY (fund_id, reverses_id) REFERENCES ledger_entries(fund_id, id),
    CHECK ((entry_type = 'REVERSAL') = (reverses_id IS NOT NULL)),
    CHECK (reverses_id <> id),
    CHECK (is_opening = (entry_type = 'OPENING'))
);
CREATE INDEX ledger_history ON ledger_entries (fund_id, effective_date, id);
REVOKE ALL ON ledger_entries FROM PUBLIC, financial_runtime;
GRANT SELECT, INSERT ON ledger_entries TO financial_runtime;

--changeset omkar:o2-05 dbms:postgresql context:@local-demo
-- O1 member actor 0002 maps to Fund membership 0012. Dues are not receipts.
INSERT INTO fund_accounts (fund_id) VALUES ('00000000-0000-0000-0000-000000000001');
INSERT INTO charges (fund_id, membership_id, type, cycle_month, charge_date, amount)
VALUES ('00000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000012',
        'CONTRIBUTION', DATE '2026-12-01', DATE '2026-12-01', 70000);

--changeset omkar:o3-01 dbms:postgresql
CREATE TABLE payments (
    id uuid PRIMARY KEY,
    fund_id uuid NOT NULL REFERENCES fund_accounts(fund_id),
    membership_id uuid NOT NULL,
    purpose text NOT NULL CHECK (purpose = 'DUES'),
    method text NOT NULL CHECK (method = 'UPI'),
    amount bigint NOT NULL CHECK (amount > 0),
    upi_ref text NOT NULL CHECK (btrim(upi_ref) <> ''),
    paid_on date NOT NULL,
    status text NOT NULL DEFAULT 'SUBMITTED'
        CHECK (status IN ('SUBMITTED','CONFIRMED','REJECTED','DISPUTED','REVERSED')),
    recorded_by uuid NOT NULL,
    idempotency_key uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (fund_id, id),
    UNIQUE (fund_id, idempotency_key),
    FOREIGN KEY (fund_id, idempotency_key) REFERENCES operations(fund_id, idempotency_key)
);
CREATE UNIQUE INDEX payments_active_reference ON payments (fund_id, upi_ref) WHERE status <> 'REJECTED';
CREATE INDEX payments_review ON payments (fund_id, status, created_at);
GRANT SELECT ON payments TO financial_runtime;
GRANT INSERT (id, fund_id, membership_id, purpose, method, amount, upi_ref, paid_on,
              recorded_by, idempotency_key) ON payments TO financial_runtime;

--changeset omkar:o4-01 dbms:postgresql
ALTER TABLE payments
    ADD COLUMN confirmed_by uuid,
    ADD COLUMN confirmed_at timestamptz,
    ADD CONSTRAINT independent_review CHECK (confirmed_by <> recorded_by),
    ADD CONSTRAINT decision_audit CHECK (
        (confirmed_by IS NULL) = (confirmed_at IS NULL)
        AND (status <> 'CONFIRMED' OR confirmed_by IS NOT NULL)
        AND (status <> 'SUBMITTED' OR confirmed_by IS NULL)
    );
GRANT UPDATE (status, confirmed_by, confirmed_at) ON payments TO financial_runtime;

CREATE TABLE payment_allocations (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    fund_id uuid NOT NULL,
    payment_id uuid NOT NULL,
    charge_id uuid,
    ledger_entry_id uuid NOT NULL,
    kind text NOT NULL CHECK (kind IN ('CONTRIBUTION', 'ADVANCE_IN')),
    amount bigint NOT NULL CHECK (amount > 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (fund_id, payment_id) REFERENCES payments(fund_id, id),
    FOREIGN KEY (fund_id, charge_id) REFERENCES charges(fund_id, id),
    FOREIGN KEY (fund_id, ledger_entry_id) REFERENCES ledger_entries(fund_id, id),
    CHECK ((kind = 'ADVANCE_IN') = (charge_id IS NULL)),
    UNIQUE NULLS NOT DISTINCT (fund_id, payment_id, charge_id)
);
CREATE UNIQUE INDEX one_payment_posting_per_kind
    ON ledger_entries (fund_id, source_id, entry_type)
    WHERE source_type = 'PAYMENT' AND entry_type IN ('CONTRIBUTION','ADVANCE_IN');
GRANT SELECT, INSERT ON payment_allocations TO financial_runtime;

--changeset omkar:o4-02 dbms:postgresql
-- Snapshot the authenticated payer role for the fixed week-one roster.
ALTER TABLE payments ADD COLUMN payer_role text CHECK (payer_role IN ('MEMBER','ADMIN','VICE_ADMIN'));
GRANT INSERT (payer_role) ON payments TO financial_runtime;

--changeset omkar:b1-o2-01 dbms:postgresql
CREATE TABLE fund_rules (
    fund_id uuid NOT NULL REFERENCES fund_accounts(fund_id),
    version integer NOT NULL CHECK (version > 0),
    effective_from date NOT NULL CHECK (extract(day FROM effective_from) = 1),
    contribution bigint NOT NULL CHECK (contribution >= 0),
    interest_rate_bps integer NOT NULL CHECK (interest_rate_bps >= 0),
    loan_limit bigint NOT NULL CHECK (loan_limit >= 0),
    max_loan_months integer NOT NULL CHECK (max_loan_months > 0),
    deadline_day integer NOT NULL CHECK (deadline_day BETWEEN 1 AND 31),
    grace_days integer NOT NULL CHECK (grace_days >= 0),
    penalty_per_day bigint NOT NULL CHECK (penalty_per_day >= 0),
    penalty_monthly_cap bigint CHECK (penalty_monthly_cap >= 0),
    PRIMARY KEY (fund_id, version),
    UNIQUE (fund_id, effective_from)
);
CREATE TABLE opening_batches (
    fund_id uuid PRIMARY KEY REFERENCES fund_accounts(fund_id),
    id uuid NOT NULL UNIQUE,
    start_date date NOT NULL,
    version bigint NOT NULL DEFAULT 1 CHECK (version > 0),
    roster_version bigint NOT NULL CHECK (roster_version > 0),
    cutoff date,
    cash bigint NOT NULL DEFAULT 0 CHECK (cash >= 0),
    principal bigint NOT NULL DEFAULT 0 CHECK (principal >= 0),
    declared_net bigint NOT NULL DEFAULT 0 CHECK (declared_net >= 0),
    UNIQUE (fund_id, id, version, roster_version)
);
-- The review workflow supplies version-bound confirmations. No automatic consent.
CREATE TABLE opening_confirmations (
    fund_id uuid NOT NULL,
    batch_id uuid NOT NULL,
    batch_version bigint NOT NULL,
    roster_version bigint NOT NULL,
    membership_id uuid NOT NULL,
    PRIMARY KEY (fund_id, batch_id, batch_version, roster_version, membership_id),
    FOREIGN KEY (fund_id, batch_id, batch_version, roster_version)
        REFERENCES opening_batches(fund_id, id, version, roster_version)
);
CREATE TABLE opening_seals (
    fund_id uuid PRIMARY KEY,
    id uuid NOT NULL UNIQUE,
    batch_id uuid NOT NULL,
    batch_version bigint NOT NULL,
    roster_version bigint NOT NULL,
    cutoff date NOT NULL,
    sealed_at timestamptz NOT NULL,
    opening_net bigint NOT NULL CHECK (opening_net >= 0),
    FOREIGN KEY (fund_id, batch_id, batch_version, roster_version)
        REFERENCES opening_batches(fund_id, id, version, roster_version)
);
GRANT SELECT, INSERT ON fund_rules, opening_batches, opening_seals TO financial_runtime;
GRANT SELECT ON opening_confirmations TO financial_runtime;
GRANT UPDATE (opening_net) ON fund_accounts TO financial_runtime;

--changeset omkar:b1-o3-01 dbms:postgresql
ALTER TABLE opening_batches ADD UNIQUE (fund_id, id);
ALTER TABLE opening_batches ADD COLUMN residual bigint NOT NULL DEFAULT 0;

-- Append a snapshot on each edit. The batch points to the current version.
CREATE TABLE opening_revisions (
    fund_id uuid NOT NULL,
    batch_id uuid NOT NULL,
    version bigint NOT NULL CHECK (version > 1),
    roster_version bigint NOT NULL CHECK (roster_version > 0),
    operation_id uuid NOT NULL UNIQUE,
    cutoff date NOT NULL,
    cash bigint NOT NULL CHECK (cash >= 0),
    income bigint NOT NULL CHECK (income >= 0),
    expenses bigint NOT NULL CHECK (expenses >= 0),
    residual bigint NOT NULL,
    PRIMARY KEY (fund_id, batch_id, version),
    FOREIGN KEY (fund_id, batch_id) REFERENCES opening_batches(fund_id, id),
    FOREIGN KEY (fund_id, operation_id) REFERENCES operations(fund_id, id)
);
CREATE TABLE opening_members (
    fund_id uuid NOT NULL,
    batch_id uuid NOT NULL,
    batch_version bigint NOT NULL,
    membership_id uuid NOT NULL,
    figures jsonb NOT NULL CHECK (jsonb_typeof(figures) = 'object'
        AND (figures->>'membershipId') IS NOT NULL AND (figures->>'membershipId')::uuid = membership_id),
    PRIMARY KEY (fund_id, batch_id, batch_version, membership_id),
    FOREIGN KEY (fund_id, batch_id, batch_version) REFERENCES opening_revisions(fund_id, batch_id, version)
);
GRANT SELECT, INSERT ON opening_revisions, opening_members TO financial_runtime;
GRANT UPDATE (version, roster_version, cutoff, cash, principal, declared_net, residual)
    ON opening_batches TO financial_runtime;
-- Current confirmations are invalidated before advancing the referenced batch.
-- The actor, key, version and membership receipt remain in operations.
GRANT INSERT, DELETE ON opening_confirmations TO financial_runtime;

--changeset omkar:b2-o2-01 dbms:postgresql
CREATE TABLE job_runs (
    fund_id uuid NOT NULL REFERENCES fund_accounts(fund_id),
    business_date date NOT NULL,
    roster_version bigint NOT NULL CHECK (roster_version > 0),
    id uuid NOT NULL UNIQUE,
    contributions_created integer NOT NULL CHECK (contributions_created >= 0),
    interest_created integer NOT NULL CHECK (interest_created >= 0),
    penalties_created integer NOT NULL CHECK (penalties_created >= 0),
    advances_applied bigint NOT NULL CHECK (advances_applied >= 0),
    PRIMARY KEY (fund_id, business_date),
    FOREIGN KEY (fund_id, id) REFERENCES operations(fund_id, id)
);
CREATE TABLE deferred_penalties (
    fund_id uuid NOT NULL REFERENCES fund_accounts(fund_id),
    membership_id uuid NOT NULL,
    business_date date NOT NULL,
    amount bigint NOT NULL CHECK (amount > 0),
    PRIMARY KEY (fund_id, membership_id, business_date)
);
CREATE TABLE advance_applications (
    fund_id uuid NOT NULL,
    run_id uuid NOT NULL,
    charge_id uuid NOT NULL,
    business_date date NOT NULL,
    amount bigint NOT NULL CHECK (amount > 0),
    PRIMARY KEY (fund_id, run_id, charge_id),
    FOREIGN KEY (fund_id, run_id) REFERENCES operations(fund_id, id),
    FOREIGN KEY (fund_id, charge_id) REFERENCES charges(fund_id, id)
);
GRANT SELECT, INSERT ON job_runs, deferred_penalties, advance_applications TO financial_runtime;
GRANT DELETE ON deferred_penalties TO financial_runtime;

--changeset omkar:b2-o4-01 dbms:postgresql
ALTER TABLE advance_applications ADD COLUMN receipt_ledger_entry_id uuid;
ALTER TABLE advance_applications ADD CONSTRAINT advance_application_receipt
    FOREIGN KEY (fund_id, receipt_ledger_entry_id) REFERENCES ledger_entries(fund_id, id);
-- Preserve the immutable contribution allocations created before receipt links.
ALTER TABLE advance_applications ADD CONSTRAINT advance_application_has_receipt
    CHECK (receipt_ledger_entry_id IS NOT NULL) NOT VALID;

CREATE TABLE income_shares (
    fund_id uuid NOT NULL,
    ledger_entry_id uuid NOT NULL,
    membership_id uuid NOT NULL,
    amount bigint NOT NULL CHECK (amount <> 0),
    PRIMARY KEY (fund_id, ledger_entry_id, membership_id),
    FOREIGN KEY (fund_id, ledger_entry_id) REFERENCES ledger_entries(fund_id, id)
);
GRANT SELECT, INSERT ON income_shares TO financial_runtime;

--changeset omkar:b2-o5-01 dbms:postgresql
ALTER TABLE payments
    DROP CONSTRAINT payments_method_check,
    ALTER COLUMN upi_ref DROP NOT NULL,
    ADD CONSTRAINT payment_method_details CHECK (
        (method='UPI' AND upi_ref IS NOT NULL AND btrim(upi_ref)<>'')
        OR (method='CASH' AND upi_ref IS NULL)
    ),
    ADD COLUMN cash_recorder_membership_id uuid,
    ADD COLUMN cash_recorder_role text,
    ADD CONSTRAINT cash_recorder_audit CHECK (
        (method='UPI' AND cash_recorder_membership_id IS NULL AND cash_recorder_role IS NULL)
        OR (method='CASH' AND cash_recorder_membership_id IS NOT NULL AND cash_recorder_role IS NOT NULL
            AND cash_recorder_role IN ('ADMIN','VICE_ADMIN'))
    ),
    ADD COLUMN disputed_by uuid,
    ADD COLUMN disputed_at timestamptz,
    ADD COLUMN dispute_reason text,
    ADD CONSTRAINT cash_dispute_audit CHECK (
        (disputed_by IS NULL AND disputed_at IS NULL AND dispute_reason IS NULL)
        OR (method='CASH' AND status='DISPUTED' AND disputed_by IS NOT NULL
            AND disputed_by<>recorded_by AND disputed_at IS NOT NULL
            AND dispute_reason IS NOT NULL AND btrim(dispute_reason)<>'')
    ),
    ADD CONSTRAINT cash_dispute_has_reviewer CHECK (
        method<>'CASH' OR status<>'DISPUTED' OR disputed_by IS NOT NULL
    );
GRANT INSERT (created_at, cash_recorder_membership_id, cash_recorder_role) ON payments TO financial_runtime;
GRANT UPDATE (disputed_by, disputed_at, dispute_reason) ON payments TO financial_runtime;

ALTER TABLE payment_allocations DROP CONSTRAINT payment_allocations_kind_check;
ALTER TABLE payment_allocations ADD CONSTRAINT payment_allocations_kind_check
    CHECK (kind IN ('CONTRIBUTION','INTEREST','PENALTY','ADVANCE_IN'));
DROP INDEX one_payment_posting_per_kind;
CREATE UNIQUE INDEX one_payment_posting_per_kind
    ON ledger_entries(fund_id, source_id, entry_type)
    WHERE source_type='PAYMENT' AND entry_type IN ('CONTRIBUTION','INTEREST','PENALTY','ADVANCE_IN');

--changeset omkar:b2-o6-01 dbms:postgresql
CREATE TABLE waivers (
    id uuid PRIMARY KEY,
    fund_id uuid NOT NULL,
    charge_id uuid NOT NULL,
    amount bigint NOT NULL CHECK (amount > 0),
    reason text NOT NULL CHECK (char_length(btrim(reason)) BETWEEN 1 AND 255),
    approved_by_membership_id uuid NOT NULL,
    approved_role text NOT NULL CHECK (approved_role IN ('ADMIN','VICE_ADMIN')),
    business_date date NOT NULL,
    recorded_at timestamptz NOT NULL,
    FOREIGN KEY (fund_id, id) REFERENCES operations(fund_id, id),
    FOREIGN KEY (fund_id, charge_id) REFERENCES charges(fund_id, id)
);
CREATE INDEX waivers_charge_date ON waivers(fund_id, charge_id, business_date);
GRANT SELECT, INSERT ON waivers TO financial_runtime;

--changeset omkar:b2-o7-01 dbms:postgresql
CREATE TABLE payment_reversals (
    id uuid PRIMARY KEY,
    fund_id uuid NOT NULL,
    payment_id uuid NOT NULL,
    original_entry_id uuid NOT NULL,
    reason text NOT NULL CHECK (char_length(btrim(reason)) BETWEEN 1 AND 255),
    requested_by_membership_id uuid NOT NULL,
    posting_operation_id uuid,
    effective_date date,
    CHECK ((posting_operation_id IS NULL) = (effective_date IS NULL)),
    UNIQUE (fund_id, payment_id),
    FOREIGN KEY (fund_id, id) REFERENCES operations(fund_id, id),
    FOREIGN KEY (fund_id, payment_id) REFERENCES payments(fund_id, id),
    FOREIGN KEY (fund_id, original_entry_id) REFERENCES ledger_entries(fund_id, id),
    FOREIGN KEY (fund_id, posting_operation_id) REFERENCES operations(fund_id, id)
);
GRANT SELECT, INSERT ON payment_reversals TO financial_runtime;
GRANT UPDATE (posting_operation_id, effective_date) ON payment_reversals TO financial_runtime;
