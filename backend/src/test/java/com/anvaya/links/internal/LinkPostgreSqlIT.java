package com.anvaya.links.internal;

import com.anvaya.links.api.LinkAccess;
import com.anvaya.links.api.LinkAccess.Scope;
import com.anvaya.obligations.api.ObligationLinkAccess;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.UUID;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Testcontainers
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "anvaya.links.rotate-on-startup=true")
@ExtendWith(OutputCaptureExtension.class)
class LinkPostgreSqlIT {
    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17.12-bookworm")
            .withEnv("ANVAYA_MIGRATION_USER", "test_migration")
            .withEnv("ANVAYA_MIGRATION_PASSWORD", "fictional-migration")
            .withEnv("ANVAYA_RUNTIME_USER", "test_runtime")
            .withEnv("ANVAYA_RUNTIME_PASSWORD", "fictional-runtime")
            .withCopyFileToContainer(MountableFile.forHostPath("../database/provision-local.sql"), "/tmp/provision.sql");

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws Exception {
        var provision = postgres.execInContainer("psql", "-X", "-U", postgres.getUsername(), "-d",
                postgres.getDatabaseName(), "-f", "/tmp/provision.sql");
        assertEquals(0, provision.getExitCode());
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "test_runtime");
        registry.add("spring.datasource.password", () -> "fictional-runtime");
        registry.add("spring.liquibase.user", () -> "test_migration");
        registry.add("spring.liquibase.password", () -> "fictional-migration");
        TestLinkKeys.configure(registry);
    }

    @Autowired com.anvaya.security.RateLimits limits;
    @Autowired LinkAccess links;
    @Autowired LinkService service;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired ObligationLinkAccess obligations;
    @MockitoSpyBean LinkCrypto crypto;

    private record Debt(long owner, long obligation) {}

    private long id(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private Debt debt() {
        long owner = id("""
                insert into collector(email, display_name, password_hash)
                values (?, 'Fixture collector', 'fictional hash') returning id
                """, UUID.randomUUID() + "@example.invalid");
        long group = id("insert into participant_group(collector_id,name) values (?,'Fixture group') returning id", owner);
        long participant = id("insert into participant(collector_id,name) values (?,'Fixture participant') returning id", owner);
        long cycle = id("""
                insert into collection_cycle(collector_id,group_id,title,amount_paise,due_date)
                values (?,?,'Fixture cycle',100,date '2026-12-24') returning id
                """, owner, group);
        jdbc.update("insert into cycle_selection(collector_id,cycle_id,participant_id) values (?,?,?)", owner, cycle, participant);
        long obligation = id("""
                insert into payment_obligation(collector_id,cycle_id,participant_id,participant_name_at_issue,issued_at)
                values (?,?,?,'Fixture participant',clock_timestamp()) returning id
                """, owner, cycle, participant);
        jdbc.update("update collection_cycle set activated_at=clock_timestamp() where collector_id=? and id=?", owner, cycle);
        return new Debt(owner, obligation);
    }

    private Scope issue(Debt debt) {
        return new Scope(debt.owner(), debt.obligation(),
                links.retryIssuance(() -> links.issueInitial(debt.owner(), debt.obligation())));
    }

    @Test
    void replacementRollbackKeepsPriorCredential(CapturedOutput output) {
        Debt debt = debt();
        Scope scope = issue(debt);
        String original = links.recoverShareUrl(scope);
        var exhausted = new LinkService(new LinkRepository(jdbc), obligations,
                new LinkCrypto(TestLinkKeys.ring("current"), new SecureRandom(), 1),
                new LinkConfiguration.LinkOrigin("https://example.invalid", false), transactions,
                limits, 5, java.time.Duration.ofMinutes(1));
        // One encryption consumes the budget; the next replacement fails after revoking the current row.
        var replacement = exhausted.regenerate(scope);
        Scope latest = new Scope(debt.owner(), debt.obligation(), Long.parseLong(replacement.id()));
        assertEquals(LinkAccess.Reason.LINK_CREDENTIAL_UNAVAILABLE,
                assertThrows(LinkAccess.Rejection.class, () -> exhausted.regenerate(latest)).reason());
        assertEquals(2, count(debt));
        assertTrue(replacement.shareUrl().equals(links.recoverShareUrl(latest)));
        assertTrue(links.matches(latest, java.net.URI.create(replacement.shareUrl()).getFragment()));
        assertFalse(links.matches(scope, java.net.URI.create(original).getFragment()));
        assertFalse(output.getAll().contains(java.net.URI.create(original).getFragment()));
        assertFalse(output.getAll().contains(java.net.URI.create(replacement.shareUrl()).getFragment()));
    }

    private long count(Debt debt) {
        return id("select count(*) from payment_link where collector_id=? and obligation_id=?", debt.owner(), debt.obligation());
    }

    private byte[] bytes(Scope scope, String column) {
        return jdbc.queryForObject("select " + column + " from payment_link where id=?", byte[].class, scope.linkId());
    }

    private String key(Scope scope) {
        return jdbc.queryForObject("select encryption_key_id from payment_link where id=?", String.class, scope.linkId());
    }

    private void revoke(Scope scope) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            assertTrue(obligations.lockOwned(scope.collectorId(), scope.obligationId(), true));
            jdbc.update("""
                    update payment_link set revoked_at=clock_timestamp(),revoked_by=collector_id,
                      token_ciphertext=null,encryption_key_id=null where collector_id=? and obligation_id=? and id=?
                    """, scope.collectorId(), scope.obligationId(), scope.linkId());
        });
    }

    @Test
    void issuanceRecoveryExactScopeAndRevocation(CapturedOutput output) {
        Debt debt = debt();
        Debt foreign = debt();
        Scope scope = issue(debt);
        Scope other = issue(foreign);
        String url = links.recoverShareUrl(scope);
        String token = url.substring(url.indexOf('#') + 1);
        assertTrue(url.startsWith("https://example.invalid/pay#"));
        assertTrue(links.discover(token).orElseThrow().equals(scope));
        assertTrue(links.matches(scope, token));
        assertFalse(links.matches(other, token));
        var wrongOwner = new Scope(foreign.owner(), debt.obligation(), scope.linkId());
        assertFalse(links.matches(wrongOwner, token));
        assertEquals(LinkAccess.Reason.RESOURCE_NOT_FOUND,
                assertThrows(LinkAccess.Rejection.class, () -> links.recoverShareUrl(wrongOwner)).reason());
        assertFalse(links.matches(new Scope(debt.owner(), debt.obligation(), other.linkId()), token));
        assertTrue(links.retryIssuance(() -> links.matchesForUpdate(scope, token)));
        assertFalse(links.retryIssuance(() -> links.matchesForUpdate(other, token)));
        assertFalse(links.retryIssuance(() -> links.matchesForUpdate(wrongOwner, token)));
        assertFalse(links.retryIssuance(() -> links.matchesForUpdate(new Scope(debt.owner(), debt.obligation(), other.linkId()), token)));
        assertTrue(links.discover(token + "=").isEmpty());
        assertTrue(Arrays.equals(LinkCrypto.digest(LinkCrypto.parse(token)), bytes(scope, "token_digest")));
        assertEquals(61, bytes(scope, "token_ciphertext").length);
        assertEquals("current", key(scope));
        assertEquals(1, count(debt));

        revoke(scope);
        assertTrue(links.discover(token).isEmpty());
        assertFalse(links.matches(scope, token));
        var error = assertThrows(LinkAccess.Rejection.class, () -> links.recoverShareUrl(scope));
        assertEquals(LinkAccess.Reason.RESOURCE_NOT_FOUND, error.reason());
        assertNull(bytes(scope, "token_ciphertext"));
        assertNull(key(scope));
        assertEquals(32, bytes(scope, "token_digest").length);
        assertFalse(output.getAll().contains(token));
        assertFalse(output.getAll().contains(url));
        assertFalse(output.getAll().contains(java.util.Base64.getEncoder().encodeToString(bytes(scope, "token_digest"))));
    }

    @Test
    void callerTransactionRollbackAndCrossCollectorRejection() {
        Debt debt = debt();
        Debt other = debt();
        assertThrows(org.springframework.transaction.IllegalTransactionStateException.class,
                () -> links.issueInitial(debt.owner(), debt.obligation()));
        assertThrows(IllegalStateException.class, () -> links.retryIssuance(() -> {
            links.issueInitial(debt.owner(), debt.obligation());
            throw new IllegalStateException("Fixture activation interruption");
        }));
        assertEquals(0, count(debt));
        var error = assertThrows(LinkAccess.Rejection.class,
                () -> links.retryIssuance(() -> links.issueInitial(other.owner(), debt.obligation())));
        assertEquals(LinkAccess.Reason.RESOURCE_NOT_FOUND, error.reason());
        assertEquals(0, count(debt));
        assertEquals(0, count(other));
        Scope scope = issue(debt);
        var duplicate = assertThrows(LinkAccess.Rejection.class, () -> links.retryIssuance(
                () -> links.issueInitial(debt.owner(), debt.obligation())));
        assertEquals(LinkAccess.Reason.LINK_CREDENTIAL_UNAVAILABLE, duplicate.reason());
        assertNull(duplicate.getCause());
        assertEquals(1, count(debt));
        assertTrue(links.recoverShareUrl(scope).startsWith("https://example.invalid/pay#"));
    }

    @Test
    void collisionRollsBackWholeCommandAndRetriesWithFreshCredential() {
        Debt existing = debt();
        Scope first = issue(existing);
        byte[] collision = LinkCrypto.parse(links.recoverShareUrl(first).split("#", 2)[1]);
        Debt pending = debt();
        byte[] next = new SecureRandom().generateSeed(32);
        doReturn(collision.clone(), next.clone()).when(crypto).generate();
        AtomicInteger attempts = new AtomicInteger();
        long issued = links.retryIssuance(() -> {
            // A separate write simulates one of the other activation writes. It must roll back on collision.
            assertEquals(1, id("select count(*) from collector where id=? and display_name='Fixture collector'", pending.owner()));
            jdbc.update("update collector set display_name='Retry fixture' where id=?", pending.owner());
            assertEquals(1, id("select count(*) from collector where id=? and display_name='Retry fixture'", pending.owner()));
            attempts.incrementAndGet();
            return links.issueInitial(pending.owner(), pending.obligation());
        });
        assertEquals(2, attempts.get());
        assertTrue(Arrays.equals(LinkCrypto.digest(next), bytes(new Scope(pending.owner(), pending.obligation(), issued), "token_digest")));
        assertEquals(1, count(pending));
        Debt exhausted = debt();
        doAnswer(invocation -> collision.clone()).when(crypto).generate();
        AtomicInteger bounded = new AtomicInteger();
        var error = assertThrows(LinkAccess.Rejection.class, () -> links.retryIssuance(() -> {
            bounded.incrementAndGet();
            jdbc.update("update collector set display_name='Rolled back' where id=?", exhausted.owner());
            return links.issueInitial(exhausted.owner(), exhausted.obligation());
        }));
        assertEquals(LinkAccess.Reason.LINK_CREDENTIAL_UNAVAILABLE, error.reason());
        assertEquals(3, bounded.get());
        assertEquals(0, count(exhausted));
        assertEquals(0, id("select count(*) from collector where id=? and display_name='Rolled back'", exhausted.owner()));
    }

    @Test
    void transientSerializationFailureRetriesAfterRollback() {
        Debt debt = debt();
        AtomicInteger attempts = new AtomicInteger();
        long issued = links.retryIssuance(() -> {
            assertEquals(1, id("select count(*) from collector where id=? and display_name='Fixture collector'", debt.owner()));
            jdbc.update("update collector set display_name='Serialization fixture' where id=?", debt.owner());
            if (attempts.incrementAndGet() == 1) {
                jdbc.execute("do $$ begin raise exception 'Fixture serialization failure' using errcode='40001'; end $$");
            }
            return links.issueInitial(debt.owner(), debt.obligation());
        });
        assertEquals(2, attempts.get());
        assertTrue(links.recoverShareUrl(new Scope(debt.owner(), debt.obligation(), issued)).startsWith("https://example.invalid/pay#"));
        assertEquals(1, count(debt));
    }

    private Scope previousLink(Debt debt) {
        var previous = new LinkCrypto(TestLinkKeys.ring("previous"), new SecureRandom(), 10_000);
        byte[] token = previous.generate();
        byte[] digest = LinkCrypto.digest(token);
        long id = new TransactionTemplate(transactions).execute(status -> {
            assertTrue(obligations.lockOwned(debt.owner(), debt.obligation(), true));
            return new LinkRepository(jdbc).insertInitial(debt.owner(), debt.obligation(), digest,
                    previous.encrypt(debt.owner(), debt.obligation(), digest, token), previous.activeId()).orElseThrow();
        });
        return new Scope(debt.owner(), debt.obligation(), id);
    }

    @Test
    void rotationResumesPreservingDigestAndUrlAndSkippingRevoked() {
        Scope first = previousLink(debt());
        Scope second = previousLink(debt());
        // A cancelled obligation's valid link is retained for status display.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            assertTrue(obligations.lockOwned(second.collectorId(), second.obligationId(), true));
            jdbc.update("""
                    update payment_obligation set cancelled_at=clock_timestamp(), cancelled_by=collector_id,
                      cancellation_reason='Fixture cancellation' where collector_id=? and id=?
                    """, second.collectorId(), second.obligationId());
        });
        Scope revoked = previousLink(debt());
        revoke(revoked);
        String firstUrl = links.recoverShareUrl(first);
        String secondUrl = links.recoverShareUrl(second);
        byte[] firstDigest = bytes(first, "token_digest");
        byte[] secondDigest = bytes(second, "token_digest");
        byte[] firstEnvelope = bytes(first, "token_ciphertext");
        assertEquals(2, service.activeEnvelopeCounts().get("previous"));
        assertEquals(2, service.remaining());
        // Exhaust the per-process allocation after the first row commits, simulating an interrupted batch.
        var interrupted = new LinkService(new LinkRepository(jdbc), obligations,
                new LinkCrypto(TestLinkKeys.ring("current"), new SecureRandom(), 1),
                new LinkConfiguration.LinkOrigin("https://example.invalid", false), transactions, limits, 5, java.time.Duration.ofMinutes(1));
        assertEquals(LinkAccess.Reason.LINK_CREDENTIAL_UNAVAILABLE,
                assertThrows(LinkAccess.Rejection.class, () -> interrupted.rotateBatch(100)).reason());
        assertEquals(1, service.remaining());
        assertEquals("current", key(first));
        assertEquals("previous", key(second));
        assertFalse(Arrays.equals(firstEnvelope, bytes(first, "token_ciphertext")));
        assertTrue(firstUrl.equals(links.recoverShareUrl(first)));
        assertTrue(Arrays.equals(firstDigest, bytes(first, "token_digest")));
        // Restart-like reconstruction uses only committed database state and the externally configured keyring.
        var resumed = new LinkService(new LinkRepository(jdbc), obligations,
                new LinkCrypto(TestLinkKeys.ring("current"), new SecureRandom(), 10_000),
                new LinkConfiguration.LinkOrigin("https://example.invalid", false), transactions, limits, 5, java.time.Duration.ofMinutes(1));
        assertEquals(1, resumed.rotateBatch(100));
        assertEquals(0, resumed.remaining());
        assertEquals(0, resumed.rotateBatch(100));
        assertTrue(secondUrl.equals(links.recoverShareUrl(second)));
        assertTrue(Arrays.equals(secondDigest, bytes(second, "token_digest")));
        assertNull(key(revoked));
        assertNull(bytes(revoked, "token_ciphertext"));
        assertEquals(32, bytes(revoked, "token_digest").length);
        assertEquals("current", key(second));
    }

    @Test
    void rotationRechecksRevocationAfterCandidateDiscovery() throws Exception {
        Scope scope = previousLink(debt());
        var discovered = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var gated = new LinkRepository(jdbc) {
            @Override
            List<Scope> rotationCandidates(String activeId, int limit) {
                var candidates = super.rotationCandidates(activeId, limit);
                assertTrue(candidates.contains(scope));
                discovered.countDown();
                try {
                    assertTrue(resume.await(10, TimeUnit.SECONDS));
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Fixture interrupted");
                }
                return candidates;
            }
        };
        var operator = new LinkService(gated, obligations,
                new LinkCrypto(TestLinkKeys.ring("current"), new SecureRandom(), 10_000),
                new LinkConfiguration.LinkOrigin("https://example.invalid", false), transactions, limits, 5, java.time.Duration.ofMinutes(1));
        try (var executor = Executors.newSingleThreadExecutor()) {
            var rotation = executor.submit(() -> operator.rotateBatch(100));
            try {
                assertTrue(discovered.await(10, TimeUnit.SECONDS));
                revoke(scope);
            } finally {
                resume.countDown();
            }
            assertEquals(0L, rotation.get(10, TimeUnit.SECONDS));
        }
        assertNull(key(scope));
        assertNull(bytes(scope, "token_ciphertext"));
    }

    @Test
    void tamperingDoesNotInterfereWithDigestLookupAndCannotBeRecovered(CapturedOutput output) {
        Scope scope = issue(debt());
        String url = links.recoverShareUrl(scope);
        String token = url.split("#", 2)[1];
        byte[] envelope = bytes(scope, "token_ciphertext");
        envelope[21] ^= 1;
        jdbc.update("update payment_link set token_ciphertext=? where id=?", envelope, scope.linkId());
        var error = assertThrows(LinkAccess.Rejection.class, () -> links.recoverShareUrl(scope));
        assertEquals(LinkAccess.Reason.LINK_CREDENTIAL_UNAVAILABLE, error.reason());
        assertNull(error.getCause());
        assertTrue(links.matches(scope, token));
        assertTrue(links.discover(token).orElseThrow().equals(scope));
        assertFalse(output.getAll().contains(token));
        assertFalse(output.getAll().contains(java.util.Base64.getEncoder().encodeToString(envelope)));
        assertFalse(output.getAll().contains(java.util.HexFormat.of().formatHex(envelope)));
        assertFalse(output.getAll().contains(java.util.HexFormat.of().formatHex(bytes(scope, "token_digest"))));
        assertFalse(output.getAll().contains(java.util.Base64.getEncoder().encodeToString(
                TestLinkKeys.ring("current").key("current").getEncoded())));
    }
}
