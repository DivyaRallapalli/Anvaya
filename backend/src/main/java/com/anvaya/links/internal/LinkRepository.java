package com.anvaya.links.internal;

import com.anvaya.links.api.LinkAccess.Scope;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class LinkRepository {
    private final JdbcTemplate jdbc;

    LinkRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    Optional<Long> insertInitial(long owner, long obligation, byte[] digest, byte[] envelope, String keyId) {
        return insert(owner, obligation, null, digest, envelope, keyId);
    }

    Optional<Long> insert(long owner, long obligation, Long predecessor, byte[] digest, byte[] envelope, String keyId) {
        // Target only digest uniqueness. A collision still causes the entire issuance command to roll back.
        return jdbc.queryForList("""
                insert into payment_link(collector_id, obligation_id, token_digest, token_ciphertext,
                  encryption_key_id, previous_link_id, issued_at) values (?,?,?,?,?,?,clock_timestamp())
                on conflict on constraint uq_link_digest do nothing returning id
                """, Long.class, owner, obligation, digest, envelope, keyId, predecessor).stream().findFirst();
    }

    Optional<Scope> latest(long owner, long obligation) {
        return jdbc.query("""
                select l.collector_id,l.obligation_id,l.id from payment_link l
                where l.collector_id=? and l.obligation_id=? and not exists (
                    select 1 from payment_link successor where successor.collector_id=l.collector_id
                    and successor.obligation_id=l.obligation_id and successor.previous_link_id=l.id)
                """, (rs, row) -> scope(rs), owner, obligation).stream().findFirst();
    }

    void revoke(Scope scope) {
        jdbc.update("""
                update payment_link set revoked_at=greatest(clock_timestamp(),issued_at), revoked_by=?,
                    token_ciphertext=null, encryption_key_id=null
                where collector_id=? and obligation_id=? and id=? and revoked_at is null
                """, scope.collectorId(), scope.collectorId(), scope.obligationId(), scope.linkId());
    }

    boolean isInitial(Scope scope) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from payment_link where collector_id=? and obligation_id=? and id=?
                  and previous_link_id is null and revoked_at is null)
                """, Boolean.class, scope.collectorId(), scope.obligationId(), scope.linkId()));
    }

    Optional<Scope> discover(byte[] digest) {
        return jdbc.query("""
                select collector_id, obligation_id, id from payment_link
                where token_digest=? and revoked_at is null
                """, (rs, row) -> scope(rs), digest).stream().findFirst();
    }

    Optional<PaymentLink> lock(Scope scope, boolean write) {
        return jdbc.query("""
                select * from payment_link where collector_id=? and obligation_id=? and id=?
                """ + (write ? " for update" : " for share"), (rs, row) -> new PaymentLink(
                scope(rs), rs.getBytes("token_digest"), rs.getBytes("token_ciphertext"),
                rs.getString("encryption_key_id"), rs.getObject("previous_link_id", Long.class),
                instant(rs, "issued_at"), instant(rs, "revoked_at"), rs.getObject("revoked_by", Long.class)),
                scope.collectorId(), scope.obligationId(), scope.linkId()).stream().findFirst();
    }

    List<Scope> rotationCandidates(String activeId, int limit) {
        return jdbc.query("""
                select collector_id, obligation_id, id from payment_link
                where revoked_at is null and encryption_key_id<>? order by id limit ?
                """, (rs, row) -> scope(rs), activeId, limit);
    }

    void replaceEnvelope(Scope scope, byte[] envelope, String keyId) {
        if (jdbc.update("""
                update payment_link set token_ciphertext=?, encryption_key_id=?
                where collector_id=? and obligation_id=? and id=? and revoked_at is null
                """, envelope, keyId, scope.collectorId(), scope.obligationId(), scope.linkId()) != 1)
            throw LinkCrypto.unavailable();
    }

    Map<String, Long> activeEnvelopeCounts() {
        return jdbc.query("""
                select encryption_key_id, count(*) from payment_link
                where revoked_at is null group by encryption_key_id order by encryption_key_id
                """, rs -> {
            Map<String, Long> counts = new LinkedHashMap<>();
            while (rs.next()) counts.put(rs.getString(1), rs.getLong(2));
            return counts;
        });
    }

    long remaining(String activeId) {
        return jdbc.queryForObject("""
                select count(*) from payment_link where revoked_at is null and encryption_key_id<>?
                """, Long.class, activeId);
    }

    private static Scope scope(ResultSet rs) throws SQLException {
        return new Scope(rs.getLong("collector_id"), rs.getLong("obligation_id"), rs.getLong("id"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }
}
