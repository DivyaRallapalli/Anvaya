--liquibase formatted sql

--changeset anvaya:009-results
CREATE TABLE result_delivery (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    collector_id BIGINT NOT NULL,
    attempt_id BIGINT NOT NULL,
    result_id UUID NOT NULL,
    received_outcome TEXT NOT NULL,
    classification TEXT NOT NULL,
    disposition TEXT NOT NULL,
    reason_code TEXT,
    received_at TIMESTAMPTZ NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_delivery_attempt FOREIGN KEY (collector_id, attempt_id) REFERENCES payment_attempt (collector_id, id),
    CONSTRAINT ck_delivery_outcome CHECK (received_outcome IN ('SUCCESS', 'FAILURE')),
    CONSTRAINT ck_delivery_classification CHECK (
        (classification = 'FIRST' AND disposition IN ('ACCEPTED_SUCCESS', 'ACCEPTED_FAILURE', 'REJECTED_PAID', 'REJECTED_CANCELLED'))
        OR (classification = 'DUPLICATE' AND disposition = 'PRESERVED_TERMINAL')
        OR (classification = 'LATE' AND disposition IN ('PRESERVED_TERMINAL', 'TIMED_OUT'))
        OR (classification = 'CONFLICTING' AND disposition IN ('ACCEPTED_SUCCESS', 'ACCEPTED_FAILURE', 'REJECTED_PAID', 'REJECTED_CANCELLED', 'PRESERVED_TERMINAL', 'TIMED_OUT'))
    ),
    CONSTRAINT ck_delivery_disposition CHECK (
        (disposition IN ('ACCEPTED_SUCCESS', 'REJECTED_PAID', 'REJECTED_CANCELLED') AND received_outcome = 'SUCCESS')
        OR (disposition = 'ACCEPTED_FAILURE' AND received_outcome = 'FAILURE')
        OR disposition IN ('PRESERVED_TERMINAL', 'TIMED_OUT')
    ),
    CONSTRAINT ck_delivery_reason CHECK (
        (disposition NOT IN ('REJECTED_PAID', 'REJECTED_CANCELLED', 'TIMED_OUT') OR reason_code IS NOT NULL)
        AND (reason_code IS NULL OR btrim(reason_code, U&'\0009\000A\000B\000C\000D\0020\0085\00A0\1680\2000\2001\2002\2003\2004\2005\2006\2007\2008\2009\200A\2028\2029\202F\205F\3000') <> '')
    ),
    CONSTRAINT ck_delivery_time CHECK (processed_at >= received_at)
);
CREATE INDEX ix_delivery_history ON result_delivery (collector_id, attempt_id, processed_at, id);
CREATE INDEX ix_delivery_classification ON result_delivery (collector_id, attempt_id, result_id, received_outcome);
CREATE INDEX ix_delivery_result ON result_delivery (result_id, id);

--changeset anvaya:010-work
CREATE TABLE simulation_work (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    collector_id BIGINT NOT NULL,
    attempt_id BIGINT NOT NULL,
    result_id UUID NOT NULL,
    planned_outcome TEXT NOT NULL,
    state TEXT NOT NULL DEFAULT 'READY',
    available_at TIMESTAMPTZ NOT NULL,
    claim_token UUID,
    lease_until TIMESTAMPTZ,
    claim_count INTEGER NOT NULL DEFAULT 0,
    last_error_code TEXT,
    last_error_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    exhausted_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT fk_work_attempt FOREIGN KEY (collector_id, attempt_id) REFERENCES payment_attempt (collector_id, id),
    CONSTRAINT uq_work_attempt UNIQUE (attempt_id),
    CONSTRAINT uq_work_result UNIQUE (result_id),
    CONSTRAINT ck_work_outcome CHECK (planned_outcome IN ('SUCCESS', 'FAILURE')),
    CONSTRAINT ck_work_state CHECK (state IN ('READY', 'CLAIMED', 'COMPLETED', 'EXHAUSTED')),
    CONSTRAINT ck_work_claim_count CHECK (claim_count >= 0),
    CONSTRAINT ck_work_claim CHECK (
        (state = 'CLAIMED' AND claim_token IS NOT NULL AND lease_until IS NOT NULL)
        OR (state <> 'CLAIMED' AND claim_token IS NULL AND lease_until IS NULL)
    ),
    CONSTRAINT ck_work_completed CHECK ((state = 'COMPLETED') = (completed_at IS NOT NULL)),
    CONSTRAINT ck_work_exhausted CHECK ((state = 'EXHAUSTED') = (exhausted_at IS NOT NULL)),
    CONSTRAINT ck_work_error CHECK ((last_error_code IS NULL) = (last_error_at IS NULL)
        AND (last_error_code IS NULL OR btrim(last_error_code, U&'\0009\000A\000B\000C\000D\0020\0085\00A0\1680\2000\2001\2002\2003\2004\2005\2006\2007\2008\2009\200A\2028\2029\202F\205F\3000') <> ''))
);
CREATE INDEX ix_work_ready ON simulation_work (available_at, id) WHERE state = 'READY';
CREATE INDEX ix_work_claimed ON simulation_work (lease_until, id) WHERE state = 'CLAIMED';
