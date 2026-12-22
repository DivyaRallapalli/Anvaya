--liquibase formatted sql

--changeset anvaya:006-links
CREATE TABLE payment_link (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    collector_id BIGINT NOT NULL,
    obligation_id BIGINT NOT NULL,
    token_digest BYTEA NOT NULL,
    token_ciphertext BYTEA,
    encryption_key_id TEXT,
    previous_link_id BIGINT,
    issued_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    revoked_by BIGINT,
    CONSTRAINT uq_link_scope UNIQUE (collector_id, obligation_id, id),
    CONSTRAINT uq_link_digest UNIQUE (token_digest),
    CONSTRAINT fk_link_obligation FOREIGN KEY (collector_id, obligation_id) REFERENCES payment_obligation (collector_id, id),
    CONSTRAINT fk_link_previous FOREIGN KEY (collector_id, obligation_id, previous_link_id) REFERENCES payment_link (collector_id, obligation_id, id),
    CONSTRAINT fk_link_revoked_by FOREIGN KEY (revoked_by) REFERENCES collector (id),
    CONSTRAINT ck_link_digest CHECK (octet_length(token_digest) = 32),
    CONSTRAINT ck_link_previous CHECK (previous_link_id IS NULL OR previous_link_id <> id),
    CONSTRAINT ck_link_revocation CHECK (
        (revoked_at IS NULL AND revoked_by IS NULL AND token_ciphertext IS NOT NULL
            AND octet_length(token_ciphertext) > 0 AND encryption_key_id IS NOT NULL
            AND btrim(encryption_key_id, U&'\0009\000A\000B\000C\000D\0020\0085\00A0\1680\2000\2001\2002\2003\2004\2005\2006\2007\2008\2009\200A\2028\2029\202F\205F\3000') <> '')
        OR (revoked_at IS NOT NULL AND revoked_by IS NOT NULL AND revoked_by = collector_id
            AND revoked_at >= issued_at AND token_ciphertext IS NULL AND encryption_key_id IS NULL)
    )
);
CREATE UNIQUE INDEX uq_current_link ON payment_link (collector_id, obligation_id) WHERE revoked_at IS NULL;
CREATE UNIQUE INDEX uq_initial_link ON payment_link (collector_id, obligation_id) WHERE previous_link_id IS NULL;
CREATE UNIQUE INDEX uq_link_successor ON payment_link (previous_link_id) WHERE previous_link_id IS NOT NULL;
CREATE INDEX ix_link_history ON payment_link (collector_id, obligation_id, issued_at DESC, id DESC);
CREATE INDEX ix_link_revoked_by ON payment_link (revoked_by) WHERE revoked_by IS NOT NULL;

--changeset anvaya:007-attempts
CREATE TABLE payment_attempt (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    collector_id BIGINT NOT NULL,
    obligation_id BIGINT NOT NULL,
    initiating_link_id BIGINT NOT NULL,
    attempt_number INTEGER NOT NULL,
    status TEXT NOT NULL DEFAULT 'PENDING',
    initiated_at TIMESTAMPTZ NOT NULL,
    deadline_at TIMESTAMPTZ NOT NULL,
    resolved_at TIMESTAMPTZ,
    failure_reason TEXT,
    CONSTRAINT uq_attempt_owner UNIQUE (collector_id, id),
    CONSTRAINT uq_attempt_scope UNIQUE (collector_id, obligation_id, id),
    CONSTRAINT uq_attempt_number UNIQUE (collector_id, obligation_id, attempt_number),
    CONSTRAINT fk_attempt_obligation FOREIGN KEY (collector_id, obligation_id) REFERENCES payment_obligation (collector_id, id),
    CONSTRAINT fk_attempt_link FOREIGN KEY (collector_id, obligation_id, initiating_link_id) REFERENCES payment_link (collector_id, obligation_id, id),
    CONSTRAINT ck_attempt_number CHECK (attempt_number > 0),
    CONSTRAINT ck_attempt_deadline CHECK (deadline_at = initiated_at + INTERVAL '5 minutes'),
    CONSTRAINT ck_attempt_resolution CHECK (
        (status = 'PENDING' AND resolved_at IS NULL AND failure_reason IS NULL)
        OR (status = 'SUCCEEDED' AND resolved_at IS NOT NULL AND resolved_at >= initiated_at
            AND resolved_at < deadline_at AND failure_reason IS NULL)
        OR (status = 'FAILED' AND resolved_at IS NOT NULL AND resolved_at >= initiated_at
            AND failure_reason IS NOT NULL AND (
                (failure_reason = 'TIMEOUT' AND resolved_at >= deadline_at)
                OR (failure_reason IN ('SIMULATED_FAILURE', 'ALREADY_PAID', 'OBLIGATION_CANCELLED') AND resolved_at < deadline_at)
            ))
    )
);
CREATE UNIQUE INDEX uq_pending_attempt ON payment_attempt (collector_id, obligation_id) WHERE status = 'PENDING';
CREATE INDEX ix_attempt_pending_deadline ON payment_attempt (deadline_at, id) WHERE status = 'PENDING';
CREATE INDEX ix_attempt_link ON payment_attempt (collector_id, obligation_id, initiating_link_id);
