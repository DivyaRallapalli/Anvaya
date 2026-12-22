--liquibase formatted sql

--changeset anvaya:011-runtime-grants
-- The provisioned NOLOGIN role is shared by runtime logins, never by migration.
GRANT USAGE ON SCHEMA public TO anvaya_application;
GRANT SELECT, INSERT ON collector, participant, participant_group, group_membership,
    collection_cycle, cycle_selection, payment_obligation, payment_link, payment_attempt,
    payment_record, result_delivery, simulation_work TO anvaya_application;
GRANT UPDATE (display_name, password_hash, updated_at) ON collector TO anvaya_application;
GRANT UPDATE (name, contact_phone, contact_email, updated_at) ON participant TO anvaya_application;
GRANT UPDATE (name, updated_at) ON participant_group TO anvaya_application;
GRANT DELETE ON group_membership, cycle_selection TO anvaya_application;
GRANT UPDATE (group_id, title, amount_paise, due_date, draft_version, activated_at, updated_at) ON collection_cycle TO anvaya_application;
GRANT UPDATE (cancelled_at, cancelled_by, cancellation_reason) ON payment_obligation TO anvaya_application;
GRANT UPDATE (token_ciphertext, encryption_key_id, revoked_at, revoked_by) ON payment_link TO anvaya_application;
GRANT UPDATE (status, resolved_at, failure_reason) ON payment_attempt TO anvaya_application;
GRANT UPDATE (reversed_at, reversed_by, reversal_reason) ON payment_record TO anvaya_application;
GRANT UPDATE (state, available_at, claim_token, lease_until, claim_count, last_error_code,
    last_error_at, completed_at, exhausted_at, updated_at) ON simulation_work TO anvaya_application;
