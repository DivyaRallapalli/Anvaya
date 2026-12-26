package com.anvaya.obligations.internal;

import com.anvaya.obligations.api.ObligationIssuance;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(propagation = Propagation.MANDATORY)
class ObligationIssuanceService implements ObligationIssuance {
    private final JdbcTemplate jdbc;

    ObligationIssuanceService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public Issued issue(long owner, long cycle, long participant, String name, Instant issuedAt) {
        long id = jdbc.queryForList("""
                insert into payment_obligation(collector_id, cycle_id, participant_id, participant_name_at_issue, issued_at)
                values (?,?,?,?,?) on conflict on constraint uq_obligation_selection do nothing returning id
                """, Long.class, owner, cycle, participant, name, Timestamp.from(issuedAt))
                .stream().findFirst().orElseThrow(SelectionConflict::new);
        return new Issued(id, participant);
    }

    @Override
    public List<Issued> issued(long owner, long cycle) {
        return jdbc.query("""
                select id, participant_id from payment_obligation
                where collector_id=? and cycle_id=? order by participant_id
                """, (rs, row) -> new Issued(rs.getLong(1), rs.getLong(2)), owner, cycle);
    }
}
