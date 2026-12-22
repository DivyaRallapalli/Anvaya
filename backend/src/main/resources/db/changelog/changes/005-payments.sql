--liquibase formatted sql

--changeset anvaya:008-payments
CREATE TABLE payment_record (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    collector_id BIGINT NOT NULL,
    obligation_id BIGINT NOT NULL,
    channel TEXT NOT NULL,
    amount_paise BIGINT NOT NULL,
    attempt_id BIGINT,
    simulated_reference UUID,
    manual_request_id UUID,
    external_upi_reference TEXT COLLATE "C",
    payment_date DATE,
    recorded_by BIGINT,
    recorded_at TIMESTAMPTZ NOT NULL,
    reversed_at TIMESTAMPTZ,
    reversed_by BIGINT,
    reversal_reason TEXT,
    CONSTRAINT uq_payment_attempt UNIQUE (attempt_id),
    CONSTRAINT uq_payment_simulated_reference UNIQUE (simulated_reference),
    CONSTRAINT fk_payment_obligation FOREIGN KEY (collector_id, obligation_id) REFERENCES payment_obligation (collector_id, id),
    CONSTRAINT fk_payment_attempt FOREIGN KEY (collector_id, obligation_id, attempt_id) REFERENCES payment_attempt (collector_id, obligation_id, id),
    CONSTRAINT fk_payment_recorded_by FOREIGN KEY (recorded_by) REFERENCES collector (id),
    CONSTRAINT fk_payment_reversed_by FOREIGN KEY (reversed_by) REFERENCES collector (id),
    CONSTRAINT ck_payment_amount CHECK (amount_paise > 0),
    CONSTRAINT ck_payment_channel CHECK (
        (channel = 'SIMULATED' AND attempt_id IS NOT NULL AND simulated_reference IS NOT NULL
            AND manual_request_id IS NULL AND external_upi_reference IS NULL AND payment_date IS NULL AND recorded_by IS NULL)
        OR (channel IN ('MANUAL_CASH', 'MANUAL_UPI') AND attempt_id IS NULL AND simulated_reference IS NULL
            AND manual_request_id IS NOT NULL AND payment_date IS NOT NULL AND recorded_by IS NOT NULL
            AND recorded_by = collector_id AND (channel = 'MANUAL_UPI' OR external_upi_reference IS NULL))
    ),
    CONSTRAINT ck_payment_reference CHECK (
        external_upi_reference IS NULL OR (external_upi_reference <> '' AND external_upi_reference = btrim(
            external_upi_reference, U&'\0009\000A\000B\000C\000D\0020\0085\00A0\1680\2000\2001\2002\2003\2004\2005\2006\2007\2008\2009\200A\2028\2029\202F\205F\3000'))
    ),
    CONSTRAINT ck_payment_reversal CHECK (
        (reversed_at IS NULL AND reversed_by IS NULL AND reversal_reason IS NULL)
        OR (channel IN ('MANUAL_CASH', 'MANUAL_UPI') AND reversed_at IS NOT NULL AND reversed_by IS NOT NULL
            AND reversed_by = collector_id AND reversal_reason IS NOT NULL AND reversed_at >= recorded_at
            AND btrim(reversal_reason, U&'\0009\000A\000B\000C\000D\0020\0085\00A0\1680\2000\2001\2002\2003\2004\2005\2006\2007\2008\2009\200A\2028\2029\202F\205F\3000') <> '')
    )
);
CREATE UNIQUE INDEX uq_active_payment ON payment_record (collector_id, obligation_id) WHERE reversed_at IS NULL;
CREATE UNIQUE INDEX uq_active_upi_reference ON payment_record (collector_id, external_upi_reference COLLATE "C")
    WHERE channel = 'MANUAL_UPI' AND reversed_at IS NULL AND external_upi_reference IS NOT NULL;
CREATE UNIQUE INDEX uq_manual_request ON payment_record (collector_id, manual_request_id) WHERE manual_request_id IS NOT NULL;
CREATE INDEX ix_payment_history ON payment_record (collector_id, obligation_id, recorded_at DESC, id DESC);
CREATE INDEX ix_payment_recorded_by ON payment_record (recorded_by) WHERE recorded_by IS NOT NULL;
CREATE INDEX ix_payment_reversed_by ON payment_record (reversed_by) WHERE reversed_by IS NOT NULL;
