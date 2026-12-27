package com.anvaya.simulation.internal;

import com.anvaya.obligations.api.SimulationResults;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.assertThat;

public final class QueueChecks {
    public static void concurrentClaims(ApplicationContext context, JdbcTemplate jdbc, long firstAttempt, long secondAttempt,
                                        SimulationResults results) throws Exception {
        var queue = context.getBean(WorkQueue.class);
        jdbc.update("update simulation_work set available_at=clock_timestamp()-interval '2 days' where attempt_id in (?,?)", firstAttempt, secondAttempt);
        var transaction = new org.springframework.transaction.support.TransactionTemplate(context.getBean(org.springframework.transaction.PlatformTransactionManager.class));
        var claimed = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> transaction.execute(status -> {
                var claim = queue.claim().orElseThrow();
                claimed.countDown();
                try {
                    if (!release.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("Claim barrier timed out");
                } catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IllegalStateException(failure); }
                return claim;
            }));
            WorkQueue.Claim other;
            try {
                assertThat(claimed.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                other = executor.submit(() -> queue.claim().orElseThrow()).get(10, java.util.concurrent.TimeUnit.SECONDS);
            } finally { release.countDown(); }
            var original = first.get(10, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(java.util.List.of(original.attempt(), other.attempt())).containsExactlyInAnyOrder(firstAttempt, secondAttempt);
            assertThat(original.token()).isNotEqualTo(other.token());
            for (var claim : java.util.List.of(original, other)) {
                assertThat(results.deliver(new SimulationResults.Delivery(claim.owner(), claim.attempt(), claim.result(), claim.result())))
                        .isEqualTo(SimulationResults.Disposition.ACCEPTED_SUCCESS);
                assertThat(queue.acknowledge(claim)).isTrue();
            }
        }
    }

    public static void recover(ApplicationContext context, JdbcTemplate jdbc, long attempt, SimulationResults results) throws Exception {
        var queue = context.getBean(WorkQueue.class);
        jdbc.update("update simulation_work set available_at=clock_timestamp()-interval '1 day' where attempt_id=?", attempt);
        var first = queue.claim().orElseThrow();
        assertThat(first.attempt()).isEqualTo(attempt);
        expireWhileAcknowledging(context, jdbc, queue, first);
        assertThat(queue.acknowledge(first)).isFalse();
        assertThat(queue.recover()).contains("READY");
        jdbc.update("update simulation_work set available_at=clock_timestamp()-interval '1 day' where id=?", first.id());
        var second = queue.claim().orElseThrow();
        assertThat(second.result()).isEqualTo(first.result());
        assertThat(second.token()).isNotEqualTo(first.token());
        assertThat(queue.acknowledge(first)).isFalse();
        assertThat(queue.fail(first)).isEmpty();
        var delivery = new SimulationResults.Delivery(second.owner(), second.attempt(), second.result(), second.result());
        assertThat(results.deliver(delivery)).isEqualTo(SimulationResults.Disposition.ACCEPTED_SUCCESS);
        // Simulate a process stopping after the business commit, before acknowledgement.
        jdbc.update("update simulation_work set lease_until=clock_timestamp()-interval '1 second' where id=?", second.id());
        queue.recover();
        jdbc.update("update simulation_work set available_at=clock_timestamp()-interval '1 day' where id=?", second.id());
        var third = queue.claim().orElseThrow();
        assertThat(third.result()).isEqualTo(second.result());
        assertThat(results.deliver(delivery)).isEqualTo(SimulationResults.Disposition.PRESERVED_TERMINAL);
        assertThat(queue.acknowledge(second)).isFalse();
        assertThat(queue.acknowledge(third)).isTrue();
        assertThat(queue.acknowledge(third)).isFalse();
        assertThat(jdbc.queryForObject("select state from simulation_work where id=?", String.class, third.id())).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("select count(*) from payment_record where attempt_id=?", Long.class, attempt)).isEqualTo(1);
    }
    private static void expireWhileAcknowledging(ApplicationContext context, JdbcTemplate jdbc, WorkQueue queue,
                                                   WorkQueue.Claim claim) throws Exception {
        jdbc.update("update simulation_work set lease_until=clock_timestamp()+interval '2 seconds' where id=?", claim.id());
        var transaction = new org.springframework.transaction.support.TransactionTemplate(context.getBean(org.springframework.transaction.PlatformTransactionManager.class));
        var locked = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var gate = executor.submit(() -> transaction.execute(status -> {
                jdbc.queryForObject("select id from simulation_work where id=? for update", Long.class, claim.id());
                locked.countDown();
                try {
                    if (!release.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("Lease barrier timed out");
                } catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IllegalStateException(failure); }
                return null;
            }));
            try {
                assertThat(locked.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                var acknowledgment = executor.submit(() -> queue.acknowledge(claim));
                long end = System.nanoTime() + java.time.Duration.ofSeconds(5).toNanos();
                while (!jdbc.queryForObject("""
                        select exists(select 1 from pg_stat_activity where wait_event_type='Lock' and query like '%select id from simulation_work%claim_token%for update%')
                        """, Boolean.class) && System.nanoTime() < end) Thread.sleep(20);
                assertThat(jdbc.queryForObject("select lease_until>clock_timestamp() from simulation_work where id=?", Boolean.class, claim.id())).isTrue();
                while (jdbc.queryForObject("select lease_until>clock_timestamp() from simulation_work where id=?", Boolean.class, claim.id())) Thread.sleep(20);
                release.countDown();
                gate.get(10, java.util.concurrent.TimeUnit.SECONDS);
                assertThat(acknowledgment.get(10, java.util.concurrent.TimeUnit.SECONDS)).isFalse();
            } finally { release.countDown(); }
        }
    }

    public static void processOnce(ApplicationContext context, JdbcTemplate jdbc, long attempt) {
        jdbc.update("update simulation_work set available_at=clock_timestamp()-interval '2 days' where attempt_id=?", attempt);
        var metrics = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        try {
            var worker = new SimulationWorker(context.getBean(WorkQueue.class), context.getBean(SimulationResults.class), metrics);
            worker.poll();
        } finally { metrics.close(); }
    }

    public static void exhaust(ApplicationContext context, JdbcTemplate jdbc, long attempt) {
        var queue = context.getBean(WorkQueue.class);
        for (int count = 1; count <= 5; count++) {
            jdbc.update("update simulation_work set available_at=clock_timestamp()-interval '1 day' where attempt_id=?", attempt);
            var claim = queue.claim().orElseThrow();
            assertThat(claim.attempt()).isEqualTo(attempt);
            assertThat(jdbc.queryForObject("select claim_count from simulation_work where id=?", Integer.class, claim.id())).isEqualTo(count);
            assertThat(queue.fail(claim)).containsExactly(count < 5 ? "READY" : "EXHAUSTED");
            if (count < 5) {
                double delay = jdbc.queryForObject("select extract(epoch from available_at-updated_at) from simulation_work where id=?", Double.class, claim.id());
                double expected = Math.pow(2, count);
                assertThat(delay).isBetween(expected - 0.05, expected + 0.25);
            }
        }
        assertThat(jdbc.queryForObject("select state from simulation_work where attempt_id=?", String.class, attempt)).isEqualTo("EXHAUSTED");
        assertThat(jdbc.queryForObject("select status from payment_attempt where id=?", String.class, attempt)).isEqualTo("PENDING");
    }

    public static void abandon(ApplicationContext context, JdbcTemplate jdbc, long attempt) {
        var queue = context.getBean(WorkQueue.class);
        jdbc.update("update simulation_work set available_at=clock_timestamp()-interval '1 day' where attempt_id=?", attempt);
        var claim = queue.claim().orElseThrow();
        assertThat(claim.attempt()).isEqualTo(attempt);
        jdbc.update("update simulation_work set lease_until=clock_timestamp()-interval '1 second' where id=?", claim.id());
    }

}
