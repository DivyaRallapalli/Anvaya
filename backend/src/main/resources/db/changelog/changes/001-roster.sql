--liquibase formatted sql

--changeset anvaya:001-roster
-- The explicit White_Space set is frozen by ARCH-002 §5.1.
CREATE TABLE collector (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email TEXT COLLATE "C" NOT NULL,
    display_name TEXT NOT NULL,
    password_hash TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT uq_collector_email UNIQUE (email),
    CONSTRAINT ck_collector_email CHECK (btrim(email, U&'\0009\000A\000B\000C\000D\0020\0085\00A0\1680\2000\2001\2002\2003\2004\2005\2006\2007\2008\2009\200A\2028\2029\202F\205F\3000') <> ''),
    CONSTRAINT ck_collector_display_name CHECK (btrim(display_name, U&'\0009\000A\000B\000C\000D\0020\0085\00A0\1680\2000\2001\2002\2003\2004\2005\2006\2007\2008\2009\200A\2028\2029\202F\205F\3000') <> ''),
    CONSTRAINT ck_collector_password_hash CHECK (btrim(password_hash, U&'\0009\000A\000B\000C\000D\0020\0085\00A0\1680\2000\2001\2002\2003\2004\2005\2006\2007\2008\2009\200A\2028\2029\202F\205F\3000') <> '')
);

CREATE TABLE participant (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    collector_id BIGINT NOT NULL,
    name TEXT NOT NULL,
    contact_phone TEXT,
    contact_email TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT fk_participant_collector FOREIGN KEY (collector_id) REFERENCES collector (id),
    CONSTRAINT uq_participant_owner UNIQUE (collector_id, id),
    CONSTRAINT ck_participant_name CHECK (btrim(name, U&'\0009\000A\000B\000C\000D\0020\0085\00A0\1680\2000\2001\2002\2003\2004\2005\2006\2007\2008\2009\200A\2028\2029\202F\205F\3000') <> ''),
    CONSTRAINT ck_participant_phone CHECK (btrim(contact_phone, U&'\0009\000A\000B\000C\000D\0020\0085\00A0\1680\2000\2001\2002\2003\2004\2005\2006\2007\2008\2009\200A\2028\2029\202F\205F\3000') <> ''),
    CONSTRAINT ck_participant_email CHECK (btrim(contact_email, U&'\0009\000A\000B\000C\000D\0020\0085\00A0\1680\2000\2001\2002\2003\2004\2005\2006\2007\2008\2009\200A\2028\2029\202F\205F\3000') <> '')
);

CREATE TABLE participant_group (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    collector_id BIGINT NOT NULL,
    name TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT fk_group_collector FOREIGN KEY (collector_id) REFERENCES collector (id),
    CONSTRAINT uq_group_owner UNIQUE (collector_id, id),
    CONSTRAINT ck_group_name CHECK (btrim(name, U&'\0009\000A\000B\000C\000D\0020\0085\00A0\1680\2000\2001\2002\2003\2004\2005\2006\2007\2008\2009\200A\2028\2029\202F\205F\3000') <> '')
);

CREATE TABLE group_membership (
    collector_id BIGINT NOT NULL,
    group_id BIGINT NOT NULL,
    participant_id BIGINT NOT NULL,
    joined_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (collector_id, group_id, participant_id),
    CONSTRAINT fk_membership_group FOREIGN KEY (collector_id, group_id) REFERENCES participant_group (collector_id, id),
    CONSTRAINT fk_membership_participant FOREIGN KEY (collector_id, participant_id) REFERENCES participant (collector_id, id)
);
CREATE INDEX ix_membership_participant ON group_membership (collector_id, participant_id, group_id);
