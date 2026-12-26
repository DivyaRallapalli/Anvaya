package com.anvaya.obligations.internal;

import com.anvaya.obligations.api.ObligationLinkAccess;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(propagation = Propagation.MANDATORY)
class ObligationLinkLookup implements ObligationLinkAccess {
    private final JdbcTemplate jdbc;

    ObligationLinkLookup(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public boolean lockOwned(long owner, long obligation, boolean write) {
        return !jdbc.queryForList("""
                select id from payment_obligation where collector_id=? and id=?
                """ + (write ? " for update" : " for share"), Long.class, owner, obligation).isEmpty();
    }

    @Override
    public boolean isPayable(long owner, long obligation) {
        return eligibility(owner, obligation) == Eligibility.PAYABLE;
    }

    @Override
    public Eligibility eligibility(long owner, long obligation) {
        return jdbc.queryForList("""
                select case when o.cancelled_at is not null then 'CANCELLED'
                  when exists(select 1 from payment_record p where p.collector_id=o.collector_id
                    and p.obligation_id=o.id and p.reversed_at is null) then 'PAID'
                  else 'PAYABLE' end
                from payment_obligation o where o.collector_id=? and o.id=?
                """, String.class, owner, obligation).stream().map(Eligibility::valueOf).findFirst().orElse(Eligibility.MISSING);
    }
}
