--liquibase formatted sql

--changeset anvaya:002-collections
CREATE TABLE collection_cycle (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    collector_id BIGINT NOT NULL,
    group_id BIGINT NOT NULL,
    title TEXT NOT NULL,
    amount_paise BIGINT NOT NULL,
    due_date DATE NOT NULL,
    draft_version BIGINT NOT NULL DEFAULT 0,
    activated_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT uq_cycle_owner UNIQUE (collector_id, id),
    CONSTRAINT fk_cycle_group FOREIGN KEY (collector_id, group_id) REFERENCES participant_group (collector_id, id),
    CONSTRAINT ck_cycle_title CHECK (btrim(title, U&'\0009\000A\000B\000C\000D\0020\0085\00A0\1680\2000\2001\2002\2003\2004\2005\2006\2007\2008\2009\200A\2028\2029\202F\205F\3000') <> ''),
    CONSTRAINT ck_cycle_amount CHECK (amount_paise > 0),
    CONSTRAINT ck_cycle_version CHECK (draft_version >= 0)
);
CREATE INDEX ix_cycle_group ON collection_cycle (collector_id, group_id);
CREATE INDEX ix_cycle_created ON collection_cycle (collector_id, created_at DESC, id DESC);
CREATE INDEX ix_cycle_activated_due ON collection_cycle (collector_id, due_date, id) WHERE activated_at IS NOT NULL;

CREATE TABLE cycle_selection (
    collector_id BIGINT NOT NULL,
    cycle_id BIGINT NOT NULL,
    participant_id BIGINT NOT NULL,
    selected_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (collector_id, cycle_id, participant_id),
    CONSTRAINT fk_selection_cycle FOREIGN KEY (collector_id, cycle_id) REFERENCES collection_cycle (collector_id, id),
    CONSTRAINT fk_selection_participant FOREIGN KEY (collector_id, participant_id) REFERENCES participant (collector_id, id)
);
CREATE INDEX ix_selection_participant ON cycle_selection (collector_id, participant_id, cycle_id);

--changeset anvaya:003-activated-cycle-guard splitStatements:false
CREATE FUNCTION guard_activated_cycle() RETURNS trigger
LANGUAGE plpgsql AS $guard$
BEGIN
    IF TG_OP = 'DELETE' THEN
        IF OLD.activated_at IS NOT NULL THEN
            RAISE EXCEPTION 'Activated cycle terms are immutable' USING ERRCODE = '23514', CONSTRAINT = 'ck_activated_cycle_immutable';
        END IF;
        RETURN OLD;
    END IF;
    IF OLD.activated_at IS NOT NULL AND
        ROW(NEW.id, NEW.collector_id, NEW.group_id, NEW.title, NEW.amount_paise,
            NEW.due_date, NEW.draft_version, NEW.created_at, NEW.activated_at)
        IS DISTINCT FROM
        ROW(OLD.id, OLD.collector_id, OLD.group_id, OLD.title, OLD.amount_paise,
            OLD.due_date, OLD.draft_version, OLD.created_at, OLD.activated_at)
    THEN
        RAISE EXCEPTION 'Activated cycle terms are immutable' USING ERRCODE = '23514', CONSTRAINT = 'ck_activated_cycle_immutable';
    END IF;
    RETURN NEW;
END;
$guard$;

--changeset anvaya:004-activated-cycle-trigger
CREATE TRIGGER trg_activated_cycle_immutable BEFORE UPDATE OR DELETE ON collection_cycle
FOR EACH ROW EXECUTE FUNCTION guard_activated_cycle();
