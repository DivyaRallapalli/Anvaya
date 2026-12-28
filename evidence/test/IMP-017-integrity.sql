-- Read-only diagnostic counts on isolated fictional acceptance data.
BEGIN TRANSACTION READ ONLY;
select 'participants', count(*) from participant union all
select 'cycles', count(*) from collection_cycle union all
select 'activated', count(*) from collection_cycle where activated_at is not null union all
select 'obligations', count(*) from payment_obligation union all
select 'payments', count(*) from payment_record union all
select 'reversed_payments', count(*) from payment_record where reversed_at is not null union all
select 'active_payments', count(*) from payment_record where reversed_at is null union all
select 'attempts', count(*) from payment_attempt union all
select 'deliveries', count(*) from result_delivery union all
select 'work', count(*) from simulation_work union all
select 'missing_issued_selection', count(*) from cycle_selection s join collection_cycle c on (c.collector_id,c.id)=(s.collector_id,s.cycle_id) left join payment_obligation o on (o.collector_id,o.cycle_id,o.participant_id)=(s.collector_id,s.cycle_id,s.participant_id) where c.activated_at is not null and o.id is null union all
select 'draft_issuance', count(*) from payment_obligation o join collection_cycle c on (c.collector_id,c.id)=(o.collector_id,o.cycle_id) where c.activated_at is null union all
select 'no_initial_link', count(*) from payment_obligation o where not exists(select 1 from payment_link l where l.collector_id=o.collector_id and l.obligation_id=o.id and l.previous_link_id is null) union all
select 'cancelled_and_paid', count(*) from payment_obligation o join payment_record p on (p.collector_id,p.obligation_id)=(o.collector_id,o.id) where o.cancelled_at is not null and p.reversed_at is null union all
select 'mismatched_amount', count(*) from payment_record p join payment_obligation o on (p.collector_id,p.obligation_id)=(o.collector_id,o.id) join collection_cycle c on (c.collector_id,c.id)=(o.collector_id,o.cycle_id) where p.amount_paise<>c.amount_paise union all
select 'success_without_record', count(*) from payment_attempt a where a.status='SUCCEEDED' and not exists(select 1 from payment_record p where p.collector_id=a.collector_id and p.attempt_id=a.id) union all
select 'pending_without_work', count(*) from payment_attempt a where a.status='PENDING' and not exists(select 1 from simulation_work w where w.collector_id=a.collector_id and w.attempt_id=a.id) union all
select 'expired_pending', count(*) from payment_attempt a where a.status='PENDING' and a.deadline_at<=clock_timestamp() union all
select 'revoked_recoverable', count(*) from payment_link where revoked_at is not null and (token_ciphertext is not null or encryption_key_id is not null) union all
select 'exhausted_work', count(*) from simulation_work where state='EXHAUSTED' union all
select 'duplicate_active_payment', count(*) from (select collector_id,obligation_id from payment_record where reversed_at is null group by collector_id,obligation_id having count(*)>1) d union all
select 'duplicate_pending_attempt', count(*) from (select collector_id,obligation_id from payment_attempt where status='PENDING' group by collector_id,obligation_id having count(*)>1) d union all
select 'invalid_link_lineage', count(*) from payment_link current_link left join payment_link previous on previous.id=current_link.previous_link_id where current_link.previous_link_id is not null and (previous.id is null or previous.collector_id<>current_link.collector_id or previous.obligation_id<>current_link.obligation_id or previous.revoked_at is null or previous.issued_at>current_link.issued_at);
COMMIT;
