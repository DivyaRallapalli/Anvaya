--liquibase formatted sql

--changeset anvaya:005-obligations
CREATE TABLE payment_obligation (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    collector_id BIGINT NOT NULL,
    cycle_id BIGINT NOT NULL,
    participant_id BIGINT NOT NULL,
    participant_name_at_issue TEXT NOT NULL,
    issued_at TIMESTAMPTZ NOT NULL,
    cancelled_at TIMESTAMPTZ,
    cancelled_by BIGINT,
    cancellation_reason TEXT,
    CONSTRAINT uq_obligation_owner UNIQUE (collector_id, id),
    CONSTRAINT uq_obligation_selection UNIQUE (collector_id, cycle_id, participant_id),
    CONSTRAINT fk_obligation_selection FOREIGN KEY (collector_id, cycle_id, participant_id) REFERENCES cycle_selection (collector_id, cycle_id, participant_id),
    CONSTRAINT fk_obligation_cancelled_by FOREIGN KEY (cancelled_by) REFERENCES collector (id),
    CONSTRAINT ck_obligation_name CHECK (btrim(participant_name_at_issue, U&'\0009\000A\000B\000C\000D\0020\0085\00A0\1680\2000\2001\2002\2003\2004\2005\2006\2007\2008\2009\200A\2028\2029\202F\205F\3000') <> ''),
    CONSTRAINT ck_obligation_cancellation CHECK (
        (cancelled_at IS NULL AND cancelled_by IS NULL AND cancellation_reason IS NULL)
        OR (cancelled_at IS NOT NULL AND cancelled_by IS NOT NULL AND cancelled_by = collector_id
            AND cancellation_reason IS NOT NULL AND cancelled_at >= issued_at
            AND btrim(cancellation_reason, U&'\0009\000A\000B\000C\000D\0020\0085\00A0\1680\2000\2001\2002\2003\2004\2005\2006\2007\2008\2009\200A\2028\2029\202F\205F\3000') <> '')
    )
);
CREATE INDEX ix_obligation_participant ON payment_obligation (collector_id, participant_id, cycle_id);
CREATE INDEX ix_obligation_cancelled_by ON payment_obligation (cancelled_by) WHERE cancelled_by IS NOT NULL;
