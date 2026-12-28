package com.anvaya;

import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import org.postgresql.util.PSQLException;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.sql.Connection;
import java.util.List;
import java.util.UUID;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

@Testcontainers
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "anvaya.security.register-ip-limit=80", "anvaya.security.auth-ip-limit=400",
        "anvaya.security.sign-in-ip-limit=90", "anvaya.simulation.timeout-sweep-delay=1h"
})
@org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc(
        print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE)
class PostgreSqlIT {
    static final String MIGRATION = "test_migration";
    static final String RUNTIME = "test_runtime";
    static final String MIGRATION_PASSWORD = "fictional-migration";
    static final String RUNTIME_PASSWORD = "fictional-runtime";
    static final String MASTER = "classpath:db/changelog/db.changelog-master.yaml";
    static final List<String> DOMAIN = List.of("collector", "participant", "participant_group", "group_membership",
            "collection_cycle", "cycle_selection", "payment_obligation", "payment_link", "payment_attempt",
            "payment_record", "result_delivery", "simulation_work");

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17.12-bookworm")
            .withEnv("ANVAYA_MIGRATION_USER", MIGRATION)
            .withEnv("ANVAYA_MIGRATION_PASSWORD", MIGRATION_PASSWORD)
            .withEnv("ANVAYA_RUNTIME_USER", RUNTIME)
            .withEnv("ANVAYA_RUNTIME_PASSWORD", RUNTIME_PASSWORD)
            .withCopyFileToContainer(MountableFile.forHostPath("../database/provision-local.sql"), "/tmp/provision.sql");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        provision(postgres.getDatabaseName());
        com.anvaya.links.internal.TestLinkKeys.configure(registry);
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", () -> RUNTIME);
        registry.add("spring.datasource.password", () -> RUNTIME_PASSWORD);
        registry.add("spring.liquibase.user", () -> MIGRATION);
        registry.add("spring.liquibase.password", () -> MIGRATION_PASSWORD);
    }

    static void provision(String database) throws Exception {
        var result = postgres.execInContainer("psql", "-X", "-U", postgres.getUsername(), "-d", database, "-f", "/tmp/provision.sql");
        assertThat(result.getExitCode()).as("local role provisioning").isZero();
    }

    static DriverManagerDataSource source(String database, String user, String password) {
        return new DriverManagerDataSource("jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432) + "/" + database, user, password);
    }

    static void migrate(DriverManagerDataSource source, String changelog) throws Exception {
        var liquibase = new SpringLiquibase();
        liquibase.setDataSource(source);
        liquibase.setChangeLog(changelog);
        liquibase.afterPropertiesSet();
    }

    static JdbcTemplate migrationJdbc(String database) {
        return new JdbcTemplate(source(database, MIGRATION, MIGRATION_PASSWORD));
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired TestRestTemplate rest;
    @LocalManagementPort int managementPort;

    @Autowired org.springframework.test.web.servlet.MockMvc mvc;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper json;
    @Autowired org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext serverContext;
    @org.springframework.boot.test.web.server.LocalServerPort int port;

    private static final String AUTH = "/api/v1/auth/";
    private record BrowserSession(String cookie, String csrf) {}

    private org.springframework.http.ResponseEntity<String> authHttp(String path, org.springframework.http.HttpMethod method,
            BrowserSession session, Object body, String origin) throws Exception {
        var headers = new org.springframework.http.HttpHeaders();
        if (session != null) {
            headers.add("Cookie", session.cookie());
            if (session.csrf() != null) headers.add("X-CSRF-TOKEN", session.csrf());
        }
        if (origin != null) headers.add("Origin", origin);
        if (body != null) headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
        return rest.exchange("http://127.0.0.1:" + port + (path.startsWith("/") ? path : AUTH + path), method,
                new org.springframework.http.HttpEntity<>(body == null ? null : json.writeValueAsString(body), headers), String.class);
    }

    private String origin() { return "http://127.0.0.1:" + port; }

    private BrowserSession bootstrap(String cookie) throws Exception {
        var response = authHttp("csrf", org.springframework.http.HttpMethod.GET,
                cookie == null ? null : new BrowserSession(cookie, null), null, null);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(json.readTree(response.getBody()).get("headerName").asText()).isEqualTo("X-CSRF-TOKEN");
        var setCookie = response.getHeaders().getFirst("Set-Cookie");
        if (setCookie != null) {
            assertThat(setCookie.contains("__Host-ANVAYA_SESSION=") && setCookie.contains("HttpOnly") &&
                    setCookie.contains("Secure") && setCookie.contains("SameSite=Lax") && setCookie.contains("Path=/") &&
                    !setCookie.toLowerCase(java.util.Locale.ROOT).contains("domain=")).isTrue();
            cookie = setCookie.split(";", 2)[0];
        }
        return new BrowserSession(cookie, json.readTree(response.getBody()).get("token").asText());
    }

    private void problem(org.springframework.http.ResponseEntity<String> response, int status, String code) throws Exception {
        assertThat(response.getStatusCode().value()).isEqualTo(status);
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(response.getHeaders().getContentType().toString()).startsWith("application/problem+json");
        var value = json.readTree(response.getBody());
        assertThat(value.get("code").asText()).isEqualTo(code);
        assertThat(value.get("requestId").asText()).isEqualTo(response.getHeaders().getFirst("X-Request-ID"));
    }

    private BrowserSession participantCollector() throws Exception {
        var session = bootstrap(null);
        String email = "participant-" + UUID.randomUUID() + "@example.test";
        String password = "Fictional passphrase " + UUID.randomUUID();
        var post = org.springframework.http.HttpMethod.POST;
        assertThat(authHttp("register", post, session, Map.of("displayName", "Fictional collector",
                "email", email, "password", password), origin()).getStatusCode().value()).isEqualTo(201);
        var login = authHttp("sign-in", post, session, Map.of("email", email, "password", password), origin());
        assertThat(login.getStatusCode().value()).isEqualTo(200);
        return bootstrap(login.getHeaders().getFirst("Set-Cookie").split(";", 2)[0]);
    }

    @Test
    void participantDirectoryContractAndOwnerIsolation() throws Exception {
        var get = org.springframework.http.HttpMethod.GET;
        var post = org.springframework.http.HttpMethod.POST;
        var put = org.springframework.http.HttpMethod.PUT;
        String path = "/api/v1/participants";
        var owner = participantCollector();
        var other = participantCollector();
        var input = Map.of("name", "Fictional participant", "contactEmail", "fictional@example.test",
                "contactPhone", "+1 (555) 010-0000");
        problem(authHttp(path, get, null, null, null), 401, "AUTHENTICATION_REQUIRED");
        problem(authHttp(path, post, null, input, origin()), 401, "AUTHENTICATION_REQUIRED");
        problem(authHttp(path, post, new BrowserSession(owner.cookie(), null), input, origin()), 403, "CSRF_INVALID");
        problem(authHttp(path, post, owner, Map.of(), origin()), 422, "VALIDATION_FAILED");
        problem(authHttp(path, post, owner, Map.of("name", "　"), origin()), 422, "VALIDATION_FAILED");
        problem(authHttp(path, post, owner, Map.of("name", "x".repeat(121)), origin()), 422, "VALIDATION_FAILED");
        problem(authHttp(path, post, owner, Map.of("name", "Name", "contactEmail", "invalid"), origin()), 422, "VALIDATION_FAILED");
        problem(authHttp(path, post, owner, Map.of("name", "Name", "contactPhone", "++"), origin()), 422, "VALIDATION_FAILED");
        problem(authHttp(path, post, owner, Map.of("name", "Name", "contactPhone", 123), origin()), 400, "MALFORMED_REQUEST");
        var created = authHttp(path, post, owner, input, origin());
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        var profile = json.readTree(created.getBody());
        String id = profile.get("id").asText();
        String detail = path + "/" + id;
        assertThat(profile.get("id").isTextual()).isTrue();
        assertThat(created.getHeaders().getLocation().toString()).isEqualTo(detail);
        assertThat(profile.get("contactEmail").asText()).isEqualTo(input.get("contactEmail"));
        assertThat(json.readTree(authHttp(detail, get, owner, null, null).getBody())).isEqualTo(profile);
        assertThat(authHttp(path, post, owner, Map.of("name", "Second"), origin()).getStatusCode().value()).isEqualTo(201);
        assertThat(authHttp(path, post, other, Map.of("name", "Other"), origin()).getStatusCode().value()).isEqualTo(201);
        var page = json.readTree(authHttp(path + "?size=1", get, owner, null, null).getBody());
        assertThat(page.get("totalItems").asText()).isEqualTo("2");
        assertThat(page.get("items").size()).isEqualTo(1);
        assertThat(page.get("items").get(0).get("id").asText()).isEqualTo(id);
        var next = json.readTree(authHttp(path + "?page=1&size=1", get, owner, null, null).getBody());
        assertThat(next.get("items").get(0).get("name").asText()).isEqualTo("Second");
        assertThat(json.readTree(authHttp(path, get, other, null, null).getBody()).get("totalItems").asText()).isEqualTo("1");
        problem(authHttp(path + "?size=101", get, owner, null, null), 400, "MALFORMED_REQUEST");
        problem(authHttp(path + "/01", get, owner, null, null), 400, "MALFORMED_REQUEST");
        problem(authHttp(path + "/9223372036854775807", get, owner, null, null), 404, "RESOURCE_NOT_FOUND");
        problem(authHttp(detail, get, other, null, null), 404, "RESOURCE_NOT_FOUND");
        problem(authHttp(detail, put, other, input, origin()), 404, "RESOURCE_NOT_FOUND");
        problem(authHttp(detail, put, new BrowserSession(owner.cookie(), null), input, origin()), 403, "CSRF_INVALID");
        problem(authHttp(detail, put, owner, Map.of("name", "Missing contacts"), origin()), 400, "MALFORMED_REQUEST");
        var clear = new java.util.HashMap<String, Object>();
        clear.put("name", "Edited participant");
        clear.put("contactEmail", null);
        clear.put("contactPhone", null);
        var updated = authHttp(detail, put, owner, clear, origin());
        assertThat(updated.getStatusCode().value()).isEqualTo(200);
        var changed = json.readTree(updated.getBody());
        assertThat(changed.get("contactEmail").isNull() && changed.get("contactPhone").isNull()).isTrue();
        assertThat(changed.get("name").asText()).isEqualTo("Edited participant");
        assertThat(changed.get("createdAt")).isEqualTo(profile.get("createdAt"));
        assertThat(json.readTree(authHttp(detail, get, owner, null, null).getBody())).isEqualTo(changed);
    }

    @Test
    void groupContractsOwnershipAndMembershipConcurrency() throws Exception {
        var get = org.springframework.http.HttpMethod.GET;
        var post = org.springframework.http.HttpMethod.POST;
        var put = org.springframework.http.HttpMethod.PUT;
        var delete = org.springframework.http.HttpMethod.DELETE;
        String path = "/api/v1/groups";
        var owner = participantCollector();
        var other = participantCollector();
        var input = Map.of("name", "Reusable roster");
        var noCsrf = new BrowserSession(owner.cookie(), null);
        problem(authHttp(path, get, null, null, null), 401, "AUTHENTICATION_REQUIRED");
        problem(authHttp(path, post, noCsrf, input, origin()), 403, "CSRF_INVALID");
        problem(authHttp(path, post, owner, Map.of("name", "　"), origin()), 422, "VALIDATION_FAILED");
        problem(authHttp(path, post, owner, Map.of("name", "x".repeat(121)), origin()), 422, "VALIDATION_FAILED");
        problem(authHttp(path, post, owner, Map.of("name", 12), origin()), 400, "MALFORMED_REQUEST");
        var created = authHttp(path, post, owner, input, origin());
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        var group = json.readTree(created.getBody());
        String id = group.get("id").asText();
        String detail = path + "/" + id;
        assertThat(created.getHeaders().getLocation().toString()).isEqualTo(detail);
        assertThat(group.get("memberCount").asText()).isEqualTo("0");
        assertThat(group.size()).isEqualTo(5);
        assertThat(json.readTree(authHttp(detail, get, owner, null, null).getBody())).isEqualTo(group);
        var second = json.readTree(authHttp(path, post, owner, input, origin()).getBody()).get("id").asText();
        var foreign = json.readTree(authHttp(path, post, other, input, origin()).getBody()).get("id").asText();
        var list = json.readTree(authHttp(path + "?size=1", get, owner, null, null).getBody());
        assertThat(list.get("totalItems").asText()).isEqualTo("2");
        assertThat(list.get("items").get(0).get("id").asText()).isEqualTo(id);
        assertThat(json.readTree(authHttp(path + "?page=1&size=1", get, owner, null, null).getBody())
                .get("items").get(0).get("id").asText()).isEqualTo(second);
        assertThat(json.readTree(authHttp(path, get, other, null, null).getBody()).get("totalItems").asText()).isEqualTo("1");
        problem(authHttp(path + "?size=101", get, owner, null, null), 400, "MALFORMED_REQUEST");
        problem(authHttp(path + "/01", get, owner, null, null), 400, "MALFORMED_REQUEST");
        problem(authHttp(detail, get, other, null, null), 404, "RESOURCE_NOT_FOUND");
        problem(authHttp(detail + "/members", get, other, null, null), 404, "RESOURCE_NOT_FOUND");
        String participants = "/api/v1/participants";
        String p = json.readTree(authHttp(participants, post, owner, Map.of("name", "Roster person"), origin()).getBody()).get("id").asText();
        String p2 = json.readTree(authHttp(participants, post, owner, Map.of("name", "Second person"), origin()).getBody()).get("id").asText();
        String foreignP = json.readTree(authHttp(participants, post, other, Map.of("name", "Other person"), origin()).getBody()).get("id").asText();
        String member = detail + "/members/" + p;
        for (var method : List.of(put, delete)) {
            problem(authHttp(member, method, null, null, origin()), 401, "AUTHENTICATION_REQUIRED");
            problem(authHttp(member, method, noCsrf, null, origin()), 403, "CSRF_INVALID");
            problem(authHttp(member, method, other, null, origin()), 404, "RESOURCE_NOT_FOUND");
            problem(authHttp(detail + "/members/" + foreignP, method, owner, null, origin()), 404, "RESOURCE_NOT_FOUND");
            problem(authHttp(path + "/" + foreign + "/members/" + p, method, owner, null, origin()), 404, "RESOURCE_NOT_FOUND");
            problem(authHttp(detail + "/members/9223372036854775807", method, owner, null, origin()), 404, "RESOURCE_NOT_FOUND");
        }
        problem(authHttp(member, put, owner, Map.of(), origin()), 400, "MALFORMED_REQUEST");
        var barrier = new java.util.concurrent.CyclicBarrier(2);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Future<org.springframework.http.ResponseEntity<String>> a;
            java.util.concurrent.Future<org.springframework.http.ResponseEntity<String>> b;
            // Hold the group row while both HTTP commands reach their pessimistic lock.
            try (var gate = source(postgres.getDatabaseName(), MIGRATION, MIGRATION_PASSWORD).getConnection()) {
                gate.setAutoCommit(false);
                try (var lock = gate.prepareStatement("select id from participant_group where id=? for update")) {
                    lock.setLong(1, Long.parseLong(id));
                    lock.executeQuery().close();
                }
                a = executor.submit(() -> { barrier.await(); return authHttp(member, put, owner, null, origin()); });
                b = executor.submit(() -> { barrier.await(); return authHttp(member, put, owner, null, origin()); });
                long deadline = System.nanoTime() + java.time.Duration.ofSeconds(10).toNanos();
                int waiting = 0;
                while (waiting < 2 && System.nanoTime() < deadline) {
                    waiting = jdbc.queryForObject("""
                            select count(*) from pg_stat_activity
                            where usename = 'test_runtime' and wait_event_type = 'Lock'
                              and query like '%participant_group%' and query like '%for%update%'
                            """, Integer.class);
                    if (waiting < 2) Thread.sleep(20);
                }
                assertThat(waiting).isEqualTo(2);
                gate.commit();
            }
            var first = a.get(30, java.util.concurrent.TimeUnit.SECONDS);
            var secondResponse = b.get(30, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(List.of(first.getStatusCode().value(), secondResponse.getStatusCode().value())).containsExactlyInAnyOrder(201, 200);
            assertThat(json.readTree(first.getBody())).isEqualTo(json.readTree(secondResponse.getBody()));
            assertThat(json.readTree(first.getBody())).isEqualTo(json.readTree(authHttp(member, put, owner, null, origin()).getBody()));
        }
        assertThat(authHttp(detail + "/members/" + p2, put, owner, null, origin()).getStatusCode().value()).isEqualTo(201);
        assertThat(authHttp(path + "/" + second + "/members/" + p, put, owner, null, origin()).getStatusCode().value()).isEqualTo(201);
        assertThat(json.readTree(authHttp(detail, get, owner, null, null).getBody()).get("memberCount").asText()).isEqualTo("2");
        var members = json.readTree(authHttp(detail + "/members?size=1", get, owner, null, null).getBody());
        assertThat(members.get("totalItems").asText()).isEqualTo("2");
        assertThat(members.get("items").get(0).get("id").asText()).isEqualTo(p);
        assertThat(json.readTree(authHttp(detail + "/members?page=1&size=1", get, owner, null, null).getBody())
                .get("items").get(0).get("id").asText()).isEqualTo(p2);
        assertThat(authHttp(path + "/" + second + "/members/" + p2, delete, owner, null, origin()).getStatusCode().value()).isEqualTo(204);
        for (int i = 0; i < 2; i++) {
            var removed = authHttp(member, delete, owner, null, origin());
            assertThat(removed.getStatusCode().value()).isEqualTo(204);
            assertThat(removed.getBody()).isNull();
        }
        assertThat(json.readTree(authHttp(detail, get, owner, null, null).getBody()).get("memberCount").asText()).isEqualTo("1");
        assertThat(json.readTree(authHttp(path + "/" + second, get, owner, null, null).getBody()).get("memberCount").asText()).isEqualTo("1");
        assertThat(authHttp(participants + "/" + p, get, owner, null, null).getStatusCode().value()).isEqualTo(200);
        assertThat(jdbc.queryForObject("select count(*) from group_membership where group_id=? and participant_id=?",
                Long.class, Long.parseLong(id), Long.parseLong(p))).isZero();
    }

    private record ActivationFixture(BrowserSession session, long owner, String group, List<String> participants, String cycle) {
        String path() { return "/api/v1/collections/" + cycle; }
        String activation() { return path() + "/activate"; }
    }

    private ActivationFixture activationFixture(int count) throws Exception {
        return activationFixture(count, "9007199254740993", "2020-12-15");
    }

    private ActivationFixture activationFixture(int count, String amount, String date) throws Exception {
        var session = participantCollector();
        var post = org.springframework.http.HttpMethod.POST;
        var put = org.springframework.http.HttpMethod.PUT;
        var get = org.springframework.http.HttpMethod.GET;
        long owner = json.readTree(authHttp("me", get, session, null, null).getBody()).get("id").asLong();
        String group = json.readTree(authHttp("/api/v1/groups", post, session, Map.of("name", "Activation roster"), origin()).getBody()).get("id").asText();
        var participants = new java.util.ArrayList<String>();
        for (int i = 0; i < count; i++) {
            var created = authHttp("/api/v1/participants", post, session, Map.of("name", "Member " + i), origin());
            assertThat(created.getStatusCode().value()).isEqualTo(201);
            String participant = json.readTree(created.getBody()).get("id").asText();
            participants.add(participant);
            assertThat(authHttp("/api/v1/groups/" + group + "/members/" + participant, put, session, null, origin())
                    .getStatusCode().value()).isEqualTo(201);
        }
        var created = authHttp("/api/v1/collections", post, session, Map.of("groupId", group, "title", "Issued cycle",
                "amountPaise", amount, "dueDate", date), origin());
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        return new ActivationFixture(session, owner, group, participants, json.readTree(created.getBody()).get("id").asText());
    }

    private org.springframework.http.ResponseEntity<String> activate(ActivationFixture fixture, String version) throws Exception {
        return authHttp(fixture.activation(), org.springframework.http.HttpMethod.POST, fixture.session(),
                Map.of("reviewedDraftVersion", version), origin());
    }

    private List<Map<String, Object>> issuance(ActivationFixture fixture) {
        return jdbc.queryForList("""
                select o.id, o.participant_id, o.participant_name_at_issue, c.amount_paise, c.due_date, l.id as link_id
                from payment_obligation o join collection_cycle c on c.id=o.cycle_id and c.collector_id=o.collector_id
                join payment_link l on l.collector_id=o.collector_id and l.obligation_id=o.id
                where o.collector_id=? and o.cycle_id=? order by o.participant_id
                """, fixture.owner(), Long.parseLong(fixture.cycle()));
    }

    private void assertNoIssuance(ActivationFixture fixture) {
        assertThat(jdbc.queryForObject("select activated_at is null from collection_cycle where collector_id=? and id=?",
                Boolean.class, fixture.owner(), Long.parseLong(fixture.cycle()))).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from payment_obligation where collector_id=?", Long.class, fixture.owner())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from payment_link where collector_id=?", Long.class, fixture.owner())).isZero();
    }

    private void awaitGroupLockWaiters(int expected) throws InterruptedException {
        long deadline = System.nanoTime() + java.time.Duration.ofSeconds(10).toNanos();
        int waiting = 0;
        while (waiting < expected && System.nanoTime() < deadline) {
            waiting = jdbc.queryForObject("""
                    select count(*) from pg_stat_activity where usename='test_runtime' and wait_event_type='Lock'
                      and query like '%participant_group%' and query like '%for%update%'
                    """, Integer.class);
            if (waiting < expected) Thread.sleep(20);
        }
        assertThat(waiting).isEqualTo(expected);
    }

    private void lockFixtureGroup(Connection connection, ActivationFixture fixture) throws Exception {
        connection.setAutoCommit(false);
        try (var lock = connection.prepareStatement("select id from participant_group where collector_id=? and id=? for update")) {
            lock.setLong(1, fixture.owner());
            lock.setLong(2, Long.parseLong(fixture.group()));
            lock.executeQuery().close();
        }
    }

    @Test
    void db034ReconciliationAndObligationReadContracts() throws Exception {
        var fixture = activationFixture(10, "50000", "2020-12-15");
        var get = org.springframework.http.HttpMethod.GET;
        var reportPath = fixture.path() + "/reconciliation";
        var listPath = fixture.path() + "/obligations";
        problem(authHttp(reportPath, get, fixture.session(), null, null), 409, "COLLECTION_NOT_ACTIVATED");
        problem(authHttp(listPath, get, fixture.session(), null, null), 409, "COLLECTION_NOT_ACTIVATED");
        assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
        var rows = issuance(fixture);
        assertReport(fixture, "500000", "0", "500000", "500000", "0", "0.00");
        for (int i = 0; i < 6; i++) {
            jdbc.update("""
                insert into payment_record(collector_id,obligation_id,channel,amount_paise,manual_request_id,payment_date,recorded_by,recorded_at)
                values (?,?,'MANUAL_CASH',50000,?,(now() at time zone 'Asia/Kolkata')::date,?,now())
                """, fixture.owner(), rows.get(i).get("id"), UUID.randomUUID(), fixture.owner());
        }
        assertReport(fixture, "500000", "300000", "200000", "200000", "0", "60.00");
        var paid = json.readTree(authHttp(listPath + "?status=PAID&size=2&page=1", get, fixture.session(), null, null).getBody());
        assertThat(paid.get("totalItems").asText()).isEqualTo("6");
        assertThat(paid.get("items").size()).isEqualTo(2);
        String detailPath = "/api/v1/obligations/" + rows.getFirst().get("id");
        var detail = json.readTree(authHttp(detailPath, get, fixture.session(), null, null).getBody());
        assertThat(detail.get("status").asText()).isEqualTo("PAID");
        assertThat(detail.get("activePayment").get("amountPaise").asText()).isEqualTo("50000");
        assertThat(detail.get("participantNameAtIssue").asText()).isEqualTo("Member 0");
        assertThat(detail.get("latestAttempt").isNull()).isTrue();
        var other = participantCollector();
        for (String path : List.of(reportPath, listPath, detailPath, fixture.path()))
            problem(authHttp(path, get, other, null, null), 404, "RESOURCE_NOT_FOUND");
        problem(authHttp(listPath + "?status=UNKNOWN", get, fixture.session(), null, null), 400, "MALFORMED_REQUEST");
        assertThat(json.readTree(authHttp(listPath + "?status=OUTSTANDING", get, fixture.session(), null, null).getBody())
            .get("totalItems").asText()).isEqualTo("0");
        jdbc.update("update payment_obligation set cancelled_at=now(),cancelled_by=?,cancellation_reason='Fictional cancellation' where collector_id=? and id=?",
            fixture.owner(), fixture.owner(), rows.get(9).get("id"));
        assertReport(fixture, "450000", "300000", "150000", "150000", "50000", "66.67");
        jdbc.update("update payment_record set reversed_at=now(),reversed_by=?,reversal_reason='Fictional correction' where collector_id=? and obligation_id=?",
            fixture.owner(), fixture.owner(), rows.getFirst().get("id"));
        assertReport(fixture, "450000", "250000", "200000", "200000", "50000", "55.56");
        var reversed = json.readTree(authHttp(detailPath, get, fixture.session(), null, null).getBody());
        assertThat(reversed.get("status").asText()).isEqualTo("OVERDUE");
        assertThat(reversed.get("activePayment").isNull()).isTrue();
        jdbc.update("update payment_record set reversed_at=now(),reversed_by=?,reversal_reason='Fictional correction' where collector_id=? and reversed_at is null", fixture.owner(), fixture.owner());
        jdbc.update("update payment_obligation set cancelled_at=now(),cancelled_by=?,cancellation_reason='Fictional cancellation' where collector_id=? and cancelled_at is null", fixture.owner(), fixture.owner());
        assertReport(fixture, "0", "0", "0", "0", "500000", null);
        var cancelled = json.readTree(authHttp(listPath + "?status=CANCELLED", get, fixture.session(), null, null).getBody());
        assertThat(cancelled.get("totalItems").asText()).isEqualTo("10");
        assertThat(cancelled.get("items").get(0).get("cancellation").get("reason").asText()).isEqualTo("Fictional cancellation");
    }

    private String debtPath(Map<String, Object> row) { return "/api/v1/obligations/" + row.get("id"); }

    private Map<String, Object> manualCommand(UUID request, String channel, String amount, String date, String reference) {
        var input = new java.util.HashMap<String, Object>();
        input.put("manualRequestId", request.toString());
        input.put("channel", channel);
        input.put("amountPaise", amount);
        input.put("paymentDate", date);
        input.put("externalUpiReference", reference);
        return input;
    }

    private org.springframework.http.ResponseEntity<String> confirm(ActivationFixture fixture,
            String obligation, Map<String, Object> input) throws Exception {
        return authHttp(obligation + "/manual-payments", org.springframework.http.HttpMethod.POST, fixture.session(), input, origin());
    }

    @Test
    void manualPaymentsHistoryAndOwnershipContract() throws Exception {
        String amount = "9007199254740993";
        var fixture = activationFixture(5, amount, "2020-12-15");
        assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
        var rows = issuance(fixture);
        String first = debtPath(rows.get(0)), second = debtPath(rows.get(1)), third = debtPath(rows.get(2));
        String fourth = debtPath(rows.get(3)), fifth = debtPath(rows.get(4));
        var get = org.springframework.http.HttpMethod.GET;
        var post = org.springframework.http.HttpMethod.POST;
        UUID request = UUID.randomUUID();
        var cash = manualCommand(request, "MANUAL_CASH", amount, "2019-01-01", " ");
        problem(authHttp(first + "/manual-payments", post, null, cash, origin()), 401, "AUTHENTICATION_REQUIRED");
        problem(authHttp(first + "/manual-payments", post, new BrowserSession(fixture.session().cookie(), null), cash, origin()), 403, "CSRF_INVALID");
        problem(confirm(fixture, first, manualCommand(UUID.randomUUID(), "MANUAL_CASH", "1", "2019-01-01", null)), 422, "FULL_AMOUNT_REQUIRED");
        problem(confirm(fixture, first, manualCommand(UUID.randomUUID(), "MANUAL_CASH", "9007199254740994", "2019-01-01", null)), 422, "FULL_AMOUNT_REQUIRED");
        problem(confirm(fixture, first, manualCommand(UUID.randomUUID(), "MANUAL_CASH", amount, "9999-01-01", null)), 422, "INVALID_PAYMENT_FIELDS");
        problem(confirm(fixture, first, manualCommand(UUID.randomUUID(), "MANUAL_CASH", amount, "2020-02-30", null)), 422, "INVALID_PAYMENT_FIELDS");
        problem(confirm(fixture, first, manualCommand(UUID.randomUUID(), "MANUAL_CASH", amount, "2019-01-01", "incompatible")), 422, "INVALID_PAYMENT_FIELDS");
        problem(confirm(fixture, first, manualCommand(UUID.randomUUID(), "SIMULATED", amount, "2019-01-01", null)), 422, "INVALID_PAYMENT_FIELDS");
        var numeric = new java.util.HashMap<>(cash); numeric.put("amountPaise", 100);
        problem(confirm(fixture, first, numeric), 400, "MALFORMED_REQUEST");
        var token = credential(json.readTree(authHttp(first + "/payment-link", get, fixture.session(), null, null).getBody()));
        var attempt = new org.springframework.transaction.support.TransactionTemplate(transactionManager).execute(tx -> {
            long id = jdbc.queryForObject("""
                    insert into payment_attempt(collector_id,obligation_id,initiating_link_id,attempt_number,initiated_at,deadline_at)
                    values (?,?,?,1,now(),now()+interval '5 minutes') returning id
                    """, Long.class, fixture.owner(), rows.get(0).get("id"), rows.get(0).get("link_id"));
            jdbc.update("""
                    insert into simulation_work(collector_id,attempt_id,result_id,planned_outcome,available_at)
                    values (?,?,?,'FAILURE',now()+interval '1 minute')
                    """, fixture.owner(), id, UUID.randomUUID());
            return id;
        });
        var created = confirm(fixture, first, cash);
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        var receipt = json.readTree(created.getBody());
        String payment = receipt.get("id").asText();
        assertThat(created.getHeaders().getLocation().toString()).isEqualTo(first + "/payments/" + payment);
        assertThat(receipt.get("amountPaise").isTextual()).isTrue();
        assertThat(receipt.get("amountPaise").asText()).isEqualTo(amount);
        assertThat(receipt.get("externalUpiReference").isNull()).isTrue();
        assertThat(receipt.get("paymentDate").asText()).isEqualTo("2019-01-01");
        assertThat(receipt.get("recordedBy").asText()).isEqualTo(Long.toString(fixture.owner()));
        assertThat(receipt.get("replayed").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("select status from payment_attempt where id=?", String.class, attempt)).isEqualTo("PENDING");
        var guest = json.readTree(guest(token, null).getBody());
        assertThat(guest.get("obligationStatus").asText()).isEqualTo("PAID");
        assertThat(guest.get("canStartNewAttempt").asBoolean()).isFalse();
        assertThat(guest.has("externalUpiReference")).isFalse();
        var replay = confirm(fixture, first, cash);
        assertThat(replay.getStatusCode().value()).isEqualTo(200);
        assertThat(json.readTree(replay.getBody()).get("id").asText()).isEqualTo(payment);
        assertThat(json.readTree(replay.getBody()).get("replayed").asBoolean()).isTrue();
        problem(confirm(fixture, first, manualCommand(request, "MANUAL_CASH", amount, "2019-01-02", null)), 409, "MANUAL_REQUEST_CONFLICT");
        problem(confirm(fixture, first, manualCommand(request, "MANUAL_CASH", "1", "2019-01-01", null)), 409, "MANUAL_REQUEST_CONFLICT");
        problem(confirm(fixture, first, manualCommand(request, "MANUAL_UPI", amount, "2019-01-01", null)), 409, "MANUAL_REQUEST_CONFLICT");
        problem(confirm(fixture, second, cash), 409, "MANUAL_REQUEST_CONFLICT");
        problem(confirm(fixture, first, manualCommand(UUID.randomUUID(), "MANUAL_CASH", amount, "2019-01-01", null)), 409, "ALREADY_PAID");

        UUID upiRequest = UUID.randomUUID();
        var upi = manualCommand(upiRequest, "MANUAL_UPI", amount, "2020-01-01", "  ABC123 　");
        var upiCreated = confirm(fixture, second, upi);
        assertThat(upiCreated.getStatusCode().value()).isEqualTo(201);
        var upiReceipt = json.readTree(upiCreated.getBody());
        String upiId = upiReceipt.get("id").asText();
        assertThat(upiReceipt.get("externalUpiReference").asText()).isEqualTo("ABC123");
        problem(confirm(fixture, third, manualCommand(UUID.randomUUID(), "MANUAL_UPI", amount, "2020-01-01", "ABC123")), 409, "DUPLICATE_UPI_REFERENCE");
        assertThat(confirm(fixture, third, manualCommand(UUID.randomUUID(), "MANUAL_UPI", amount, "2020-01-01", "abc123")).getStatusCode().value()).isEqualTo(201);
        assertThat(correct(fixture, fifth + "/cancel", "Fixture cancellation").getStatusCode().value()).isEqualTo(200);
        problem(confirm(fixture, fifth, withNewManualIdentity(cash)), 409, "OBLIGATION_CANCELLED");
        assertReport(fixture, "36028797018963972", "27021597764222979", amount, amount, amount, "75.00");

        var reversal = correct(fixture, second + "/payments/" + upiId + "/reverse", "Fixture correction");
        assertThat(reversal.getStatusCode().value()).isEqualTo(200);
        var reversedReceipt = json.readTree(reversal.getBody());
        for (String field : List.of("id", "obligationId", "channel", "amountPaise", "manualRequestId",
                "paymentDate", "externalUpiReference", "recordedBy", "recordedAt"))
            assertThat(reversedReceipt.get(field)).isEqualTo(upiReceipt.get(field));
        assertThat(reversedReceipt.get("reversal").get("reversedBy").asText()).isEqualTo(Long.toString(fixture.owner()));
        assertThat(reversedReceipt.get("status").asText()).isEqualTo("REVERSED");
        var reversedReplay = confirm(fixture, second, manualCommand(upiRequest, "MANUAL_UPI", amount, "2020-01-01", "ABC123"));
        assertThat(reversedReplay.getStatusCode().value()).isEqualTo(200);
        assertThat(json.readTree(reversedReplay.getBody()).get("status").asText()).isEqualTo("REVERSED");
        assertThat(json.readTree(reversedReplay.getBody()).get("id").asText()).isEqualTo(upiId);
        problem(confirm(fixture, second, manualCommand(upiRequest, "MANUAL_UPI", amount, "2020-01-01", "abc123")), 409, "MANUAL_REQUEST_CONFLICT");
        problem(confirm(fixture, fourth, upi), 409, "MANUAL_REQUEST_CONFLICT");
        assertThat(confirm(fixture, fourth, withNewManualIdentity(upi)).getStatusCode().value()).isEqualTo(201);
        assertThat(confirm(fixture, second, manualCommand(UUID.randomUUID(), "MANUAL_UPI", amount, "2020-01-01", null)).getStatusCode().value()).isEqualTo(201);
        var replayWhilePaid = confirm(fixture, second, upi);
        assertThat(replayWhilePaid.getStatusCode().value()).isEqualTo(200);
        assertThat(json.readTree(replayWhilePaid.getBody()).get("reversal")).isEqualTo(reversedReceipt.get("reversal"));
        var history = json.readTree(authHttp(second + "/payments?size=1&page=1", get, fixture.session(), null, null).getBody());
        assertThat(history.get("totalItems").asText()).isEqualTo("2");
        assertThat(history.get("items").get(0).get("id").asText()).isEqualTo(upiId);
        var historical = json.readTree(authHttp(second + "/payments/" + upiId, get, fixture.session(), null, null).getBody());
        assertThat(historical).isEqualTo(history.get("items").get(0));
        assertThat(historical.get("reversal").get("reason").asText()).isEqualTo("Fixture correction");
        problem(authHttp(first + "/payments/" + upiId, get, fixture.session(), null, null), 404, "RESOURCE_NOT_FOUND");
        problem(authHttp(first + "/payments?status=ACTIVE", get, fixture.session(), null, null), 400, "MALFORMED_REQUEST");
        problem(authHttp(first + "/payments?size=101", get, fixture.session(), null, null), 400, "MALFORMED_REQUEST");
        problem(authHttp(first + "/payments", get, null, null, null), 401, "AUTHENTICATION_REQUIRED");

        var other = activationFixture(2, amount, "2020-12-15");
        assertThat(activate(other, "0").getStatusCode().value()).isEqualTo(200);
        problem(authHttp(first + "/payments", get, other.session(), null, null), 404, "RESOURCE_NOT_FOUND");
        problem(authHttp(second + "/payments/" + upiId, get, other.session(), null, null), 404, "RESOURCE_NOT_FOUND");
        problem(confirm(other, second, upi), 404, "RESOURCE_NOT_FOUND");
        assertThat(confirm(other, debtPath(issuance(other).getFirst()), upi).getStatusCode().value()).isEqualTo(201);

        // A complete simulated-success fixture exercises the historical view's other channel shape.
        var simulated = issuance(other).get(1);
        new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            long simulatedAttempt = jdbc.queryForObject("""
                    insert into payment_attempt(collector_id,obligation_id,initiating_link_id,attempt_number,status,initiated_at,deadline_at,resolved_at)
                    values (?,?,?,1,'SUCCEEDED',now()-interval '1 minute',now()+interval '4 minutes',now()) returning id
                    """, Long.class, other.owner(), simulated.get("id"), simulated.get("link_id"));
            UUID resultIdentity = UUID.randomUUID();
            jdbc.update("""
                    insert into simulation_work(collector_id,attempt_id,result_id,planned_outcome,state,available_at,completed_at,claim_count)
                    values (?,?,?,'SUCCESS','COMPLETED',now()-interval '30 seconds',now(),1)
                    """, other.owner(), simulatedAttempt, resultIdentity);
            jdbc.update("""
                    insert into result_delivery(collector_id,attempt_id,result_id,received_outcome,classification,disposition,received_at,processed_at)
                    values (?,?,?,'SUCCESS','FIRST','ACCEPTED_SUCCESS',now(),now())
                    """, other.owner(), simulatedAttempt, resultIdentity);
            jdbc.update("""
                    insert into payment_record(collector_id,obligation_id,channel,amount_paise,attempt_id,simulated_reference,recorded_at)
                    values (?,?,'SIMULATED',?,?,gen_random_uuid(),now())
                    """, other.owner(), simulated.get("id"), Long.parseLong(amount), simulatedAttempt);
        });
        String simulatedPath = debtPath(simulated);
        var simulatedPayment = json.readTree(authHttp(simulatedPath + "/payments", get, other.session(), null, null).getBody()).get("items").get(0);
        assertThat(simulatedPayment.get("channel").asText()).isEqualTo("SIMULATED");
        assertThat(simulatedPayment.get("manualRequestId").isNull()).isTrue();
        assertThat(simulatedPayment.get("attemptId").isTextual()).isTrue();
        assertThat(simulatedPayment.get("simulatedReference").isTextual()).isTrue();
        assertThat(json.readTree(authHttp(simulatedPath + "/payments/" + simulatedPayment.get("id").asText(), get,
                other.session(), null, null).getBody())).isEqualTo(simulatedPayment);
        problem(confirm(other, simulatedPath, withNewManualIdentity(upi)), 409, "ALREADY_PAID");
        problem(correct(other, simulatedPath + "/payments/" + simulatedPayment.get("id").asText() + "/reverse",
                "Fictional correction"), 409, "PAYMENT_NOT_REVERSIBLE");
        assertReport(fixture, "36028797018963972", "36028797018963972", "0", "0", amount, "100.00");
    }

    private org.springframework.http.ResponseEntity<String> correct(ActivationFixture fixture, String path, String reason) throws Exception {
        return authHttp(path, org.springframework.http.HttpMethod.POST, fixture.session(), Map.of("reason", reason), origin());
    }

    @Test
    void cashReversalAndCancellationAuditGuestAndTotals() throws Exception {
        var fixture = activationFixture(2, "50000", "2020-01-01");
        var other = participantCollector();
        assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
        var rows = issuance(fixture);
        String first = debtPath(rows.get(0)), second = debtPath(rows.get(1));
        var get = org.springframework.http.HttpMethod.GET;
        var post = org.springframework.http.HttpMethod.POST;
        var cash = manualCommand(UUID.randomUUID(), "MANUAL_CASH", "50000", "2020-01-01", null);
        var creation = confirm(fixture, first, cash);
        assertThat(creation.getStatusCode().value()).isEqualTo(201);
        var original = json.readTree(creation.getBody());
        String reversal = first + "/payments/" + original.get("id").asText() + "/reverse";
        String cancellation = second + "/cancel";
        var reason = Map.of("reason", "Fictional correction");
        for (String command : List.of(reversal, cancellation)) {
            problem(authHttp(command, post, null, reason, origin()), 401, "AUTHENTICATION_REQUIRED");
            problem(authHttp(command, post, new BrowserSession(fixture.session().cookie(), null), reason, origin()), 403, "CSRF_INVALID");
            problem(authHttp(command, post, other, reason, origin()), 404, "RESOURCE_NOT_FOUND");
            problem(authHttp(command, post, fixture.session(), Map.of(), origin()), 422, "VALIDATION_FAILED");
            problem(correct(fixture, command, "\u00a0\u0085"), 422, "VALIDATION_FAILED");
            problem(correct(fixture, command, "😀".repeat(501)), 422, "VALIDATION_FAILED");
            problem(authHttp(command, post, fixture.session(), Map.of("reason", 123), origin()), 400, "MALFORMED_REQUEST");
            problem(authHttp(command, post, fixture.session(), Map.of("reason", "Reason", "actor", "1"), origin()), 400, "MALFORMED_REQUEST");
        }
        problem(correct(fixture, second + "/payments/" + original.get("id").asText() + "/reverse", "Wrong parent"), 404, "RESOURCE_NOT_FOUND");
        problem(correct(fixture, first + "/cancel", "Paid"), 409, "ALREADY_PAID");
        assertReport(fixture, "100000", "50000", "50000", "50000", "0", "50.00");
        var undone = correct(fixture, reversal, "Wrong receipt");
        assertThat(undone.getStatusCode().value()).isEqualTo(200);
        var reversed = json.readTree(undone.getBody());
        assertThat(reversed.get("reversal").get("reason").asText()).isEqualTo("Wrong receipt");
        assertThat(reversed.get("reversal").get("reversedBy").asText()).isEqualTo(Long.toString(fixture.owner()));
        assertThat(java.time.Instant.parse(reversed.get("reversal").get("reversedAt").asText()))
                .isAfterOrEqualTo(java.time.Instant.parse(original.get("recordedAt").asText()));
        problem(correct(fixture, reversal, "Second correction"), 409, "PAYMENT_ALREADY_REVERSED");
        var detail = json.readTree(authHttp(first, get, fixture.session(), null, null).getBody());
        assertThat(detail.get("status").asText()).isEqualTo("OVERDUE");
        assertThat(detail.get("activePayment").isNull()).isTrue();
        assertReport(fixture, "100000", "0", "100000", "100000", "0", "0.00");

        var token = credential(json.readTree(authHttp(second + "/payment-link", get, fixture.session(), null, null).getBody()));
        var pending = new org.springframework.transaction.support.TransactionTemplate(transactionManager).execute(tx -> {
            long id = jdbc.queryForObject("""
                    insert into payment_attempt(collector_id,obligation_id,initiating_link_id,attempt_number,initiated_at,deadline_at)
                    values (?,?,?,1,now(),now()+interval '5 minutes') returning id
                    """, Long.class, fixture.owner(), rows.get(1).get("id"), rows.get(1).get("link_id"));
            jdbc.update("""
                    insert into simulation_work(collector_id,attempt_id,result_id,planned_outcome,available_at)
                    values (?,?,?,'SUCCESS',now()+interval '1 minute')
                    """, fixture.owner(), id, UUID.randomUUID());
            return id;
        });
        var issued = json.readTree(authHttp(second, get, fixture.session(), null, null).getBody());
        var priorAttempt = jdbc.queryForMap("select * from payment_attempt where id=?", pending);
        var priorWork = jdbc.queryForMap("select * from simulation_work where attempt_id=?", pending);
        var cancelled = correct(fixture, cancellation, "Participant withdrew");
        assertThat(cancelled.getStatusCode().value()).isEqualTo(200);
        var cancelledBody = json.readTree(cancelled.getBody());
        assertThat(cancelledBody.get("status").asText()).isEqualTo("CANCELLED");
        assertThat(cancelledBody.get("cancellation").get("cancelledBy").asText()).isEqualTo(Long.toString(fixture.owner()));
        assertThat(cancelledBody.get("cancellation").get("reason").asText()).isEqualTo("Participant withdrew");
        assertThat(cancelledBody.get("participantNameAtIssue").asText()).isEqualTo(rows.get(1).get("participant_name_at_issue"));
        assertThat(cancelledBody.get("amountPaise").asText()).isEqualTo("50000");
        for (String field : List.of("id", "collectionId", "participantId", "participantNameAtIssue", "amountPaise", "currency", "dueDate", "issuedAt"))
            assertThat(cancelledBody.get(field)).isEqualTo(issued.get(field));
        assertThat(java.time.Instant.parse(cancelledBody.get("cancellation").get("cancelledAt").asText()))
                .isAfterOrEqualTo(java.time.Instant.parse(issued.get("issuedAt").asText()));
        assertThat(jdbc.queryForMap("select * from payment_attempt where id=?", pending)).isEqualTo(priorAttempt);
        assertThat(jdbc.queryForMap("select * from simulation_work where attempt_id=?", pending)).isEqualTo(priorWork);
        problem(correct(fixture, cancellation, "Different reason"), 409, "OBLIGATION_CANCELLED");
        assertThat(json.readTree(authHttp(second, get, fixture.session(), null, null).getBody()).get("cancellation"))
                .isEqualTo(cancelledBody.get("cancellation"));
        problem(confirm(fixture, second, withNewManualIdentity(cash)), 409, "OBLIGATION_CANCELLED");
        var guest = json.readTree(guest(token, null).getBody());
        assertThat(guest.get("obligationStatus").asText()).isEqualTo("CANCELLED");
        assertThat(guest.get("canStartNewAttempt").asBoolean()).isFalse();
        assertThat(guest.get("latestAttempt").get("status").asText()).isEqualTo("PENDING");
        assertThat(guest.has("cancellation")).isFalse();
        assertReport(fixture, "50000", "0", "50000", "50000", "50000", "0.00");
        assertThat(correct(fixture, first + "/cancel", "Close overdue obligation").getStatusCode().value()).isEqualTo(200);
        assertReport(fixture, "0", "0", "0", "0", "100000", null);
        var replay = confirm(fixture, first, cash);
        assertThat(replay.getStatusCode().value()).isEqualTo(200);
        assertThat(json.readTree(replay.getBody()).get("reversal")).isEqualTo(reversed.get("reversal"));
        assertThat(json.readTree(authHttp(first + "/payments/" + original.get("id").asText(), get, fixture.session(), null, null).getBody()))
                .isEqualTo(reversed);
    }

    @Test
    void correctionRacesSerializeBothWinningOrders() throws Exception {
        var fixture = activationFixture(3, "100", "2099-01-01");
        assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
        var rows = issuance(fixture);
        String first = debtPath(rows.get(0)), second = debtPath(rows.get(1)), third = debtPath(rows.get(2));
        var cash = manualCommand(UUID.randomUUID(), "MANUAL_CASH", "100", "2020-01-01", null);
        var paidWins = orderedCorrectionRace(fixture, rows.get(0).get("id"),
                () -> confirm(fixture, first, cash), () -> correct(fixture, first + "/cancel", "Race"));
        assertThat(paidWins.get(0).getStatusCode().value()).isEqualTo(201);
        problem(paidWins.get(1), 409, "ALREADY_PAID");
        var cancelledWins = orderedCorrectionRace(fixture, rows.get(1).get("id"),
                () -> correct(fixture, second + "/cancel", "Race"), () -> confirm(fixture, second, withNewManualIdentity(cash)));
        assertThat(cancelledWins.get(0).getStatusCode().value()).isEqualTo(200);
        problem(cancelledWins.get(1), 409, "OBLIGATION_CANCELLED");
        var created = confirm(fixture, third, withNewManualIdentity(cash));
        String reverse = third + "/payments/" + json.readTree(created.getBody()).get("id").asText() + "/reverse";
        var reversals = orderedCorrectionRace(fixture, rows.get(2).get("id"),
                () -> correct(fixture, reverse, "First"), () -> correct(fixture, reverse, "Second"));
        assertThat(reversals.get(0).getStatusCode().value()).isEqualTo(200);
        problem(reversals.get(1), 409, "PAYMENT_ALREADY_REVERSED");
        var get = org.springframework.http.HttpMethod.GET;
        assertThat(json.readTree(authHttp(third, get, fixture.session(), null, null).getBody()).get("status").asText()).isEqualTo("OUTSTANDING");
        String paidReverse = first + "/payments/" + json.readTree(paidWins.get(0).getBody()).get("id").asText() + "/reverse";
        var newPaymentWins = orderedCorrectionRace(fixture, rows.get(0).get("id"),
                () -> confirm(fixture, first, withNewManualIdentity(cash)), () -> correct(fixture, paidReverse, "Correction"));
        problem(newPaymentWins.get(0), 409, "ALREADY_PAID");
        assertThat(newPaymentWins.get(1).getStatusCode().value()).isEqualTo(200);
        var next = confirm(fixture, first, withNewManualIdentity(cash));
        String nextReverse = first + "/payments/" + json.readTree(next.getBody()).get("id").asText() + "/reverse";
        var reversalWins = orderedCorrectionRace(fixture, rows.get(0).get("id"),
                () -> correct(fixture, nextReverse, "Correction"), () -> confirm(fixture, first, withNewManualIdentity(cash)));
        assertThat(reversalWins.get(0).getStatusCode().value()).isEqualTo(200);
        assertThat(reversalWins.get(1).getStatusCode().value()).isEqualTo(201);
        assertThat(jdbc.queryForObject("select count(*) from payment_record where collector_id=? and reversed_at is null",
                Long.class, fixture.owner())).isEqualTo(1L);
        assertReport(fixture, "200", "100", "100", "0", "100", "50.00");
    }

    private <T> List<T> orderedCorrectionRace(ActivationFixture fixture, Object obligation,
            java.util.concurrent.Callable<T> first, java.util.concurrent.Callable<T> second) throws Exception {
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
             var gate = source(postgres.getDatabaseName(), MIGRATION, MIGRATION_PASSWORD).getConnection()) {
            gate.setAutoCommit(false);
            try (var lock = gate.prepareStatement("select id from payment_obligation where collector_id=? and id=? for update")) {
                lock.setLong(1, fixture.owner());
                lock.setLong(2, ((Number) obligation).longValue());
                lock.executeQuery().close();
            }
            try {
                var left = executor.submit(first);
                awaitFinancialWaiters("%payment_obligation%for%", 1);
                var right = executor.submit(second);
                awaitFinancialWaiters("%payment_obligation%for%", 2);
                gate.commit();
                return List.of(left.get(30, java.util.concurrent.TimeUnit.SECONDS), right.get(30, java.util.concurrent.TimeUnit.SECONDS));
            } finally { gate.rollback(); }
        }
    }

    private void awaitFinancialWaiters(String query, int expected) throws InterruptedException {
        long deadline = System.nanoTime() + java.time.Duration.ofSeconds(10).toNanos();
        int waiting = 0;
        while (waiting < expected && System.nanoTime() < deadline) {
            waiting = jdbc.queryForObject("""
                    select count(*) from pg_stat_activity where usename='test_runtime'
                        and wait_event_type='Lock' and query like ?
                    """, Integer.class, query);
            if (waiting < expected) Thread.sleep(20);
        }
        assertThat(waiting).isEqualTo(expected);
    }

    @Test
    void referenceReleaseAndCorrectionRollbackAreAtomic() throws Exception {
        var fixture = activationFixture(3, "100", "2020-01-01");
        assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
        var rows = issuance(fixture);
        String first = debtPath(rows.get(0)), second = debtPath(rows.get(1)), third = debtPath(rows.get(2));
        var reference = manualCommand(UUID.randomUUID(), "MANUAL_UPI", "100", "2020-01-01", "REF-REVERSAL");
        var created = confirm(fixture, first, reference);
        String reverse = first + "/payments/" + json.readTree(created.getBody()).get("id").asText() + "/reverse";
        problem(confirm(fixture, second, withNewManualIdentity(reference)), 409, "DUPLICATE_UPI_REFERENCE");
        var migration = migrationJdbc(postgres.getDatabaseName());
        migration.execute("""
                create function imp013_gate() returns trigger language plpgsql as $fixture$
                begin
                  perform pg_advisory_xact_lock(130013);
                  if new.reversal_reason='Rollback' then
                    raise exception 'Fictional reversal interruption' using errcode='23514';
                  end if;
                  return new;
                end $fixture$
                """);
        try {
            migration.execute("create trigger imp013_gate after update on payment_record for each row when (new.collector_id="
                    + fixture.owner() + ") execute function imp013_gate()");
            for (String reason : List.of("Rollback", "Commit")) {
                try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
                     var gate = source(postgres.getDatabaseName(), MIGRATION, MIGRATION_PASSWORD).getConnection()) {
                    gate.setAutoCommit(false);
                    try (var lock = gate.createStatement()) { lock.execute("select pg_advisory_xact_lock(130013)"); }
                    try {
                        var undo = executor.submit(() -> correct(fixture, reverse, reason));
                        awaitFinancialWaiters("%update payment_record%", 1);
                        var claim = executor.submit(() -> confirm(fixture, second, withNewManualIdentity(reference)));
                        awaitFinancialWaiters("%insert into payment_record%", 1);
                        gate.commit();
                        var result = undo.get(30, java.util.concurrent.TimeUnit.SECONDS);
                        var reuse = claim.get(30, java.util.concurrent.TimeUnit.SECONDS);
                        if (reason.equals("Rollback")) {
                            problem(result, 500, "INTERNAL_ERROR");
                            problem(reuse, 409, "DUPLICATE_UPI_REFERENCE");
                            assertReport(fixture, "300", "100", "200", "200", "0", "33.33");
                            assertThat(json.readTree(confirm(fixture, first, reference).getBody()).get("reversal").isNull()).isTrue();
                        } else {
                            assertThat(result.getStatusCode().value()).isEqualTo(200);
                            assertThat(reuse.getStatusCode().value()).isEqualTo(201);
                        }
                    } finally { gate.rollback(); }
                }
            }
        } finally {
            migration.execute("drop trigger if exists imp013_gate on payment_record");
            migration.execute("drop function imp013_gate()");
        }
        problem(confirm(fixture, third, withNewManualIdentity(reference)), 409, "DUPLICATE_UPI_REFERENCE");
        migration.execute("""
                create function imp013_fail_cancel() returns trigger language plpgsql as $fixture$
                begin
                  raise exception 'Fictional cancellation interruption' using errcode='23514';
                end $fixture$
                """);
        try {
            migration.execute("create trigger imp013_fail_cancel after update on payment_obligation for each row when (new.collector_id="
                    + fixture.owner() + ") execute function imp013_fail_cancel()");
            problem(correct(fixture, third + "/cancel", "Rollback"), 500, "INTERNAL_ERROR");
        } finally {
            migration.execute("drop trigger if exists imp013_fail_cancel on payment_obligation");
            migration.execute("drop function imp013_fail_cancel()");
        }
        assertThat(jdbc.queryForObject("select cancelled_at is null and cancelled_by is null and cancellation_reason is null from payment_obligation where id=?",
                Boolean.class, rows.get(2).get("id"))).isTrue();
        assertReport(fixture, "300", "100", "200", "200", "0", "33.33");
    }

    private Map<String, Object> withNewManualIdentity(Map<String, Object> original) {
        var input = new java.util.HashMap<>(original);
        input.put("manualRequestId", UUID.randomUUID().toString());
        return input;
    }

    @Test
    void manualPaymentRacesAndFreshCollisionTransactions() throws Exception {
        var fixture = activationFixture(5, "100", "2020-01-01");
        assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
        var rows = issuance(fixture);
        String first = debtPath(rows.get(0));
        var cash = manualCommand(UUID.randomUUID(), "MANUAL_CASH", "100", "2020-01-01", null);
        var replay = manualRace(fixture, first, cash, first, cash, rows.get(0).get("id"));
        assertThat(replay.stream().map(response -> response.getStatusCode().value()).toList()).containsExactlyInAnyOrder(201, 200);
        assertThat(json.readTree(replay.get(0).getBody()).get("id")).isEqualTo(json.readTree(replay.get(1).getBody()).get("id"));
        String second = debtPath(rows.get(1));
        var competing = manualRace(fixture, second, withNewManualIdentity(cash), second, withNewManualIdentity(cash), rows.get(1).get("id"));
        assertRaceConflict(competing, "ALREADY_PAID");

        // Hold a table SHARE lock so both independent commands pass obligation/replay checks
        // and reach their INSERT before either can commit. The unique indexes decide the winner.
        var reference = manualCommand(UUID.randomUUID(), "MANUAL_UPI", "100", "2020-01-01", "REF-RACE");
        var next = authHttp("/api/v1/collections", org.springframework.http.HttpMethod.POST, fixture.session(),
                Map.of("groupId", fixture.group(), "title", "Second issued cycle", "amountPaise", "100",
                        "dueDate", "2020-01-01"), origin());
        assertThat(next.getStatusCode().value()).isEqualTo(201);
        var nextCycle = new ActivationFixture(fixture.session(), fixture.owner(), fixture.group(), fixture.participants(),
                json.readTree(next.getBody()).get("id").asText());
        assertThat(activate(nextCycle, "0").getStatusCode().value()).isEqualTo(200);
        String third = debtPath(rows.get(2)), fourth = debtPath(issuance(nextCycle).getFirst());
        var refs = manualRace(fixture, third, reference, fourth, withNewManualIdentity(reference), null);
        assertRaceConflict(refs, "DUPLICATE_UPI_REFERENCE");
        String loser = refs.get(0).getStatusCode().value() == 409 ? third : fourth;
        String fifth = debtPath(rows.get(4));
        var sameUuidDifferentDebt = withNewManualIdentity(cash);
        var collisions = manualRace(fixture, loser, sameUuidDifferentDebt, fifth, sameUuidDifferentDebt, null);
        assertRaceConflict(collisions, "MANUAL_REQUEST_CONFLICT");
        assertThat(jdbc.queryForObject("select count(*) from payment_record where collector_id=?", Long.class, fixture.owner())).isEqualTo(4L);
        var get = org.springframework.http.HttpMethod.GET;
        var report1 = json.readTree(authHttp(fixture.path() + "/reconciliation", get, fixture.session(), null, null).getBody()).get("totals");
        var report2 = json.readTree(authHttp(nextCycle.path() + "/reconciliation", get, fixture.session(), null, null).getBody()).get("totals");
        assertThat(report1.get("expectedPaise").asText()).isEqualTo("500");
        assertThat(report2.get("expectedPaise").asText()).isEqualTo("500");
        assertThat(report1.get("collectedPaise").asInt() + report2.get("collectedPaise").asInt()).isEqualTo(400);
        assertThat(report1.get("outstandingPaise").asInt() + report2.get("outstandingPaise").asInt()).isEqualTo(600);
    }

    private List<org.springframework.http.ResponseEntity<String>> manualRace(ActivationFixture fixture,
            String first, Map<String, Object> a, String second, Map<String, Object> b, Object lockedObligation) throws Exception {
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
             var gate = source(postgres.getDatabaseName(), MIGRATION, MIGRATION_PASSWORD).getConnection()) {
            gate.setAutoCommit(false);
            if (lockedObligation != null) {
                try (var lock = gate.prepareStatement("select id from payment_obligation where collector_id=? and id=? for update")) {
                    lock.setLong(1, fixture.owner());
                    lock.setLong(2, ((Number) lockedObligation).longValue());
                    lock.executeQuery().close();
                }
            } else {
                try (var lock = gate.createStatement()) { lock.execute("lock table payment_record in share mode"); }
            }
            var left = executor.submit(() -> confirm(fixture, first, a));
            var right = executor.submit(() -> confirm(fixture, second, b));
            try {
                String query = lockedObligation != null ? "%payment_obligation%for%update%" : "%insert into payment_record%";
                long deadline = System.nanoTime() + java.time.Duration.ofSeconds(10).toNanos();
                int waiting = 0;
                while (waiting < 2 && System.nanoTime() < deadline) {
                    waiting = jdbc.queryForObject("""
                        select count(*) from pg_stat_activity where usename='test_runtime' and wait_event_type='Lock' and query like ?
                        """, Integer.class, query);
                    if (waiting < 2) Thread.sleep(20);
                }
                assertThat(waiting).isEqualTo(2);
            } finally { gate.commit(); }
            return List.of(left.get(30, java.util.concurrent.TimeUnit.SECONDS), right.get(30, java.util.concurrent.TimeUnit.SECONDS));
        }
    }

    private void assertRaceConflict(List<org.springframework.http.ResponseEntity<String>> results, String code) throws Exception {
        assertThat(results.stream().map(response -> response.getStatusCode().value()).toList()).containsExactlyInAnyOrder(201, 409);
        problem(results.stream().filter(response -> response.getStatusCode().value() == 409).findFirst().orElseThrow(), 409, code);
    }

    private static final String GUEST = "/api/v1/guest/payment-request";

    private org.springframework.http.ResponseEntity<String> guest(String credential, BrowserSession session) {
        var headers = new org.springframework.http.HttpHeaders();
        if (credential != null) headers.add("Authorization", "PaymentLink " + credential);
        if (session != null) headers.add("Cookie", session.cookie());
        return rest.exchange(origin() + GUEST, org.springframework.http.HttpMethod.GET,
                new org.springframework.http.HttpEntity<>(headers), String.class);
    }

    private String credential(com.fasterxml.jackson.databind.JsonNode link) {
        return java.net.URI.create(link.get("shareUrl").asText()).getFragment();
    }

    private org.springframework.http.ResponseEntity<String> initiate(String token, String body, BrowserSession session) {
        var headers = new org.springframework.http.HttpHeaders();
        headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
        if (token != null) headers.add("Authorization", "PaymentLink " + token);
        if (session != null) headers.add("Cookie", session.cookie());
        return rest.exchange(origin() + GUEST + "/attempts", org.springframework.http.HttpMethod.POST,
                new org.springframework.http.HttpEntity<>(body, headers), String.class);
    }

    private static final String FIRST_ATTEMPT = "{\"expectedLatestAttemptNumber\":null}";

    private String linkToken(ActivationFixture fixture, Map<String, Object> row) throws Exception {
        var response = authHttp(debtPath(row) + "/payment-link", org.springframework.http.HttpMethod.GET, fixture.session(), null, null);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        return credential(json.readTree(response.getBody()));
    }

    private Map<String,Object> attemptWork(Map<String,Object> row, int number) {
        return jdbc.queryForMap("""
                select a.id,a.initiated_at,a.deadline_at,a.status,a.failure_reason,a.resolved_at,
                    w.result_id,w.planned_outcome,w.available_at,w.state,w.claim_count,
                    w.claim_token,w.lease_until,w.last_error_code,w.last_error_at,w.completed_at,w.exhausted_at
                from payment_attempt a join simulation_work w on w.collector_id=a.collector_id and w.attempt_id=a.id
                where a.obligation_id=? and a.attempt_number=?
                """, row.get("id"), number);
    }

    private void expireAttempt(Map<String,Object> row, int number) {
        // Fixture-only aging; database constraint enforces the unchanged five-minute window.
        migrationJdbc(postgres.getDatabaseName()).update("""
                update payment_attempt set initiated_at=statement_timestamp()-interval '6 minutes',
                  deadline_at=statement_timestamp()-interval '1 minute'
                where obligation_id=? and attempt_number=?
                """, row.get("id"), number);
    }

    @Autowired com.anvaya.obligations.api.SimulationResults simulationResults;

    private com.anvaya.obligations.api.SimulationResults.Delivery delivery(ActivationFixture fixture, Map<String,Object> row, int number) {
        var work = attemptWork(row, number);
        var result = new com.anvaya.obligations.api.SimulationResults.Result((UUID)work.get("result_id"),
                com.anvaya.obligations.api.SimulationResults.Outcome.valueOf((String)work.get("planned_outcome")));
        return new com.anvaya.obligations.api.SimulationResults.Delivery(fixture.owner(), ((Number)work.get("id")).longValue(), result, result);
    }

    @Test
    void imp015QueueRecovery() throws Exception {
        var fixture = activationFixture(1, "100", "2099-01-01");
        assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
        var row = issuance(fixture).getFirst();
        assertThat(initiate(linkToken(fixture, row), FIRST_ATTEMPT, null).getStatusCode().value()).isEqualTo(202);
        com.anvaya.simulation.internal.QueueChecks.recover(serverContext, jdbc, delivery(fixture, row, 1).attempt(), simulationResults);
        assertReport(fixture, "100", "100", "0", "0", "0", "100.00");
    }

    @Test
    void imp015WorkerRetriesAtomicRollback() throws Exception {
        var fixture = activationFixture(1, "100", "2099-01-01");
        assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
        var row = issuance(fixture).getFirst();
        assertThat(initiate(linkToken(fixture, row), FIRST_ATTEMPT, null).getStatusCode().value()).isEqualTo(202);
        var original = attemptWork(row, 1);
        long attempt = delivery(fixture, row, 1).attempt();
        var migration = migrationJdbc(postgres.getDatabaseName());
        migration.execute("""
                create function imp015_worker_fail() returns trigger language plpgsql as $fixture$
                begin raise exception 'Fictional worker audit interruption' using errcode='23514'; end $fixture$
                """);
        try {
            migration.execute("create trigger imp015_worker_fail after insert on result_delivery for each row when (new.attempt_id="
                    + attempt + ") execute function imp015_worker_fail()");
            com.anvaya.simulation.internal.QueueChecks.processOnce(serverContext, jdbc, attempt);
            var failed = attemptWork(row, 1);
            assertThat(failed.get("status")).isEqualTo("PENDING");
            assertThat(failed.get("state")).isEqualTo("READY");
            assertThat(failed.get("last_error_code")).isEqualTo("PROCESSING_FAILURE");
            assertThat(jdbc.queryForObject("select count(*) from payment_record where attempt_id=?", Long.class, attempt)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from result_delivery where attempt_id=?", Long.class, attempt)).isZero();
        } finally {
            migration.execute("drop trigger if exists imp015_worker_fail on result_delivery");
            migration.execute("drop function imp015_worker_fail()");
        }
        com.anvaya.simulation.internal.QueueChecks.processOnce(serverContext, jdbc, attempt);
        var recovered = attemptWork(row, 1);
        assertThat(recovered.get("state")).isEqualTo("COMPLETED");
        assertThat(recovered.get("status")).isEqualTo("SUCCEEDED");
        assertThat(recovered.get("claim_count")).isEqualTo(2);
        assertThat(recovered.get("result_id")).isEqualTo(original.get("result_id"));
        assertThat(recovered.get("planned_outcome")).isEqualTo(original.get("planned_outcome"));
        assertThat(recovered.get("deadline_at")).isEqualTo(original.get("deadline_at"));
        assertReport(fixture, "100", "100", "0", "0", "0", "100.00");
    }

    @Test
    void imp015ConcurrentWorkerClaims() throws Exception {
        var fixture = activationFixture(2, "100", "2099-01-01");
        assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
        var rows = issuance(fixture);
        for (var row : rows) assertThat(initiate(linkToken(fixture, row), FIRST_ATTEMPT, null).getStatusCode().value()).isEqualTo(202);
        com.anvaya.simulation.internal.QueueChecks.concurrentClaims(serverContext, jdbc,
                delivery(fixture, rows.getFirst(), 1).attempt(), delivery(fixture, rows.getLast(), 1).attempt(), simulationResults);
        assertReport(fixture, "200", "200", "0", "0", "0", "100.00");
    }

    @Test
    void imp015ExhaustionAndRestart() throws Exception {
        var fixture = activationFixture(2, "100", "2099-01-01");
        assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
        var rows = issuance(fixture);
        for (var row : rows) assertThat(initiate(linkToken(fixture, row), FIRST_ATTEMPT, null).getStatusCode().value()).isEqualTo(202);
        var first = attemptWork(rows.getFirst(), 1);
        com.anvaya.simulation.internal.QueueChecks.exhaust(serverContext, jdbc, delivery(fixture, rows.getFirst(), 1).attempt());
        assertThat(attemptWork(rows.getFirst(), 1).get("deadline_at")).isEqualTo(first.get("deadline_at"));
        var second = attemptWork(rows.getLast(), 1);
        com.anvaya.simulation.internal.QueueChecks.abandon(serverContext, jdbc, delivery(fixture, rows.getLast(), 1).attempt());
        var properties = new java.util.HashMap<String,Object>();
        for (String key : List.of("spring.datasource.url", "spring.datasource.username", "spring.datasource.password",
                "spring.liquibase.user", "spring.liquibase.password", "anvaya.links.active-key-id", "anvaya.links.key-file"))
            properties.put(key, serverContext.getEnvironment().getRequiredProperty(key));
        properties.put("server.port", "0");
        properties.put("management.server.port", "0");
        properties.put("anvaya.simulation.worker-enabled", "true");
        properties.put("anvaya.simulation.poll-delay", "50ms");
        properties.put("anvaya.simulation.recovery-delay", "50ms");
        properties.put("anvaya.simulation.timeout-sweep-delay", "1h");
        try (var restarted = new org.springframework.boot.builder.SpringApplicationBuilder(AnvayaApplication.class)
                .profiles("test").initializers(context -> context.getEnvironment().getPropertySources().addFirst(
                        new org.springframework.core.env.MapPropertySource("isolated-worker-recovery", properties))).run()) {
            long end = System.nanoTime() + java.time.Duration.ofSeconds(15).toNanos();
            while (!"COMPLETED".equals(attemptWork(rows.getLast(), 1).get("state")) && System.nanoTime() < end) Thread.sleep(50);
            var recovered = attemptWork(rows.getLast(), 1);
            assertThat(recovered.get("state")).isEqualTo("COMPLETED");
            assertThat(recovered.get("status")).isEqualTo("SUCCEEDED");
            assertThat(recovered.get("deadline_at")).isEqualTo(second.get("deadline_at"));
            assertThat(recovered.get("result_id")).isEqualTo(second.get("result_id"));
        }
        assertReport(fixture, "200", "100", "100", "0", "0", "50.00");
    }

    @Test
    void imp015ResultDeadlineAndLateRetry() throws Exception {
        var fixture = activationFixture(3, "100", "2099-01-01");
        assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
        var rows = issuance(fixture);
        for (var row : rows) assertThat(initiate(linkToken(fixture, row), FIRST_ATTEMPT, null).getStatusCode().value()).isEqualTo(202);
        var first = rows.getFirst();
        var original = delivery(fixture, first, 1);
        var migration = migrationJdbc(postgres.getDatabaseName());
        migration.update("""
                update payment_attempt set initiated_at=statement_timestamp()-interval '297 seconds',
                    deadline_at=statement_timestamp()+interval '3 seconds' where id=?
                """, original.attempt());
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
             var gate = source(postgres.getDatabaseName(), MIGRATION, MIGRATION_PASSWORD).getConnection()) {
            gate.setAutoCommit(false);
            try (var lock = gate.prepareStatement("select id from payment_obligation where id=? for update")) {
                lock.setObject(1, first.get("id")); lock.executeQuery().close();
            }
            try {
                var pending = executor.submit(() -> simulationResults.deliver(original));
                awaitFinancialWaiters("%payment_obligation%for%update%", 1);
                assertThat(jdbc.queryForObject("select deadline_at>clock_timestamp() from payment_attempt where id=?", Boolean.class, original.attempt())).isTrue();
                while (jdbc.queryForObject("select deadline_at>clock_timestamp() from payment_attempt where id=?", Boolean.class, original.attempt())) Thread.sleep(20);
                gate.commit();
                assertThat(pending.get(30, java.util.concurrent.TimeUnit.SECONDS).name()).isEqualTo("TIMED_OUT");
            } finally { gate.rollback(); }
        }
        var second = rows.get(1);
        var secondOriginal = delivery(fixture, second, 1);
        expireAttempt(second, 1);
        String secondToken = linkToken(fixture, second);
        assertThat(json.readTree(guest(secondToken, null).getBody()).get("latestAttempt").get("failureReason").asText()).isEqualTo("TIMEOUT");
        assertThat(initiate(secondToken, "{\"expectedLatestAttemptNumber\":1}", null).getStatusCode().value()).isEqualTo(202);
        assertThat(simulationResults.deliver(delivery(fixture, second, 2)).name()).isEqualTo("ACCEPTED_SUCCESS");
        assertThat(simulationResults.deliver(secondOriginal).name()).isEqualTo("PRESERVED_TERMINAL");
        assertThat(jdbc.queryForObject("select classification from result_delivery where attempt_id=?", String.class, secondOriginal.attempt())).isEqualTo("LATE");
        var third = delivery(fixture, rows.getLast(), 1);
        migration.update("""
                update payment_attempt set initiated_at=statement_timestamp()-interval '296 seconds',
                    deadline_at=statement_timestamp()+interval '4 seconds' where id=?
                """, third.attempt());
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
             var gate = source(postgres.getDatabaseName(), MIGRATION, MIGRATION_PASSWORD).getConnection()) {
            gate.setAutoCommit(false);
            try (var lock = gate.createStatement()) { lock.execute("lock table result_delivery in share mode"); }
            try {
                var success = executor.submit(() -> simulationResults.deliver(third));
                awaitFinancialWaiters("%insert into result_delivery%", 1);
                assertThat(jdbc.queryForObject("select deadline_at>clock_timestamp() from payment_attempt where id=?", Boolean.class, third.attempt())).isTrue();
                while (jdbc.queryForObject("select deadline_at>clock_timestamp() from payment_attempt where id=?", Boolean.class, third.attempt())) Thread.sleep(20);
                gate.commit();
                assertThat(success.get(30, java.util.concurrent.TimeUnit.SECONDS).name()).isEqualTo("ACCEPTED_SUCCESS");
            } finally { gate.rollback(); }
        }
        assertThat(attemptWork(rows.getLast(), 1).get("status")).isEqualTo("SUCCEEDED");
        assertReport(fixture, "300", "200", "100", "0", "0", "66.67");
    }

    @Test
    void imp015FinancialWinningOrders() throws Exception {
        var fixture = activationFixture(7, "100", "2099-01-01");
        assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
        var rows = issuance(fixture);
        for (var row : rows) assertThat(initiate(linkToken(fixture, row), FIRST_ATTEMPT, null).getStatusCode().value()).isEqualTo(202);
        var cash = manualCommand(UUID.randomUUID(), "MANUAL_CASH", "100", "2020-01-01", null);
        for (int index = 0; index < 2; index++) {
            var row = rows.get(index);
            var result = delivery(fixture, row, 1);
            java.util.concurrent.Callable<String> payment = () -> Integer.toString(confirm(fixture, debtPath(row), withNewManualIdentity(cash)).getStatusCode().value());
            java.util.concurrent.Callable<String> simulated = () -> simulationResults.deliver(result).name();
            assertThat(orderedCorrectionRace(fixture, row.get("id"), index == 0 ? payment : simulated, index == 0 ? simulated : payment))
                    .containsExactlyElementsOf(index == 0 ? List.of("201", "REJECTED_PAID") : List.of("ACCEPTED_SUCCESS", "409"));
        }
        for (int index = 2; index < 4; index++) {
            var row = rows.get(index);
            var result = delivery(fixture, row, 1);
            java.util.concurrent.Callable<String> cancel = () -> Integer.toString(correct(fixture, debtPath(row) + "/cancel", "Fictional cancellation").getStatusCode().value());
            java.util.concurrent.Callable<String> simulated = () -> simulationResults.deliver(result).name();
            assertThat(orderedCorrectionRace(fixture, row.get("id"), index == 2 ? cancel : simulated, index == 2 ? simulated : cancel))
                    .containsExactlyElementsOf(index == 2 ? List.of("200", "REJECTED_CANCELLED") : List.of("ACCEPTED_SUCCESS", "409"));
        }
        for (int index = 4; index < 6; index++) {
            var row = rows.get(index);
            var result = delivery(fixture, row, 1);
            java.util.concurrent.Callable<String> revoke = () -> Integer.toString(authHttp(debtPath(row) + "/payment-links/" + row.get("link_id") + "/revoke",
                    org.springframework.http.HttpMethod.POST, fixture.session(), null, origin()).getStatusCode().value());
            java.util.concurrent.Callable<String> simulated = () -> simulationResults.deliver(result).name();
            assertThat(orderedCorrectionRace(fixture, row.get("id"), index == 4 ? revoke : simulated, index == 4 ? simulated : revoke))
                    .containsExactlyElementsOf(index == 4 ? List.of("200", "ACCEPTED_SUCCESS") : List.of("ACCEPTED_SUCCESS", "200"));
        }
        var last = rows.getLast();
        var manual = confirm(fixture, debtPath(last), withNewManualIdentity(cash));
        assertThat(manual.getStatusCode().value()).isEqualTo(201);
        String paymentId = json.readTree(manual.getBody()).get("id").asText();
        assertThat(correct(fixture, debtPath(last) + "/payments/" + paymentId + "/reverse", "Fictional reversal").getStatusCode().value()).isEqualTo(200);
        assertThat(simulationResults.deliver(delivery(fixture, last, 1)).name()).isEqualTo("ACCEPTED_SUCCESS");
        assertReport(fixture, "600", "600", "0", "0", "100", "100.00");
    }

    @Test
    void imp015ResultsAndAudit() throws Exception {
        var fixture = activationFixture(5, "100", "2020-01-01");
        assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
        var rows = issuance(fixture);
        for (var row : rows) assertThat(initiate(linkToken(fixture, row), FIRST_ATTEMPT, null).getStatusCode().value()).isEqualTo(202);
        var first = delivery(fixture, rows.get(0), 1);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
             var gate = source(postgres.getDatabaseName(), MIGRATION, MIGRATION_PASSWORD).getConnection()) {
            gate.setAutoCommit(false);
            try (var lock = gate.prepareStatement("select id from payment_obligation where id=? for update")) {
                lock.setObject(1, rows.get(0).get("id")); lock.executeQuery().close();
            }
            try {
                var a = executor.submit(() -> simulationResults.deliver(first));
                var b = executor.submit(() -> simulationResults.deliver(first));
                awaitFinancialWaiters("%payment_obligation%for%update%", 2);
                gate.commit();
                assertThat(List.of(a.get(30, java.util.concurrent.TimeUnit.SECONDS).name(), b.get(30, java.util.concurrent.TimeUnit.SECONDS).name()))
                        .containsExactlyInAnyOrder("ACCEPTED_SUCCESS", "PRESERVED_TERMINAL");
            } finally { gate.rollback(); }
        }
        var conflict = new com.anvaya.obligations.api.SimulationResults.Delivery(first.owner(), first.attempt(), first.canonical(),
                new com.anvaya.obligations.api.SimulationResults.Result(first.canonical().id(), com.anvaya.obligations.api.SimulationResults.Outcome.FAILURE));
        assertThat(simulationResults.deliver(conflict).name()).isEqualTo("PRESERVED_TERMINAL");
        String history = debtPath(rows.get(0)) + "/attempts/" + first.attempt() + "/deliveries";
        var get = org.springframework.http.HttpMethod.GET;
        var historyResponse = authHttp(history, get, fixture.session(), null, null);
        assertThat(historyResponse.getStatusCode().value()).isEqualTo(200);
        var page = json.readTree(historyResponse.getBody());
        assertThat(page.get("totalItems").asText()).isEqualTo("3");
        assertThat(page.get("items").get(0).get("classification").asText()).isEqualTo("CONFLICTING");
        assertThat(page.get("items").get(1).get("classification").asText()).isEqualTo("DUPLICATE");
        problem(authHttp(history, get, participantCollector(), null, null), 404, "RESOURCE_NOT_FOUND");
        problem(authHttp(history, get, null, null, null), 401, "AUTHENTICATION_REQUIRED");
        problem(authHttp(history, org.springframework.http.HttpMethod.POST, fixture.session(), Map.of(), origin()), 403, "FORBIDDEN");
        problem(authHttp(debtPath(rows.get(1)) + "/attempts/" + first.attempt() + "/deliveries", get, fixture.session(), null, null), 404, "RESOURCE_NOT_FOUND");
        problem(authHttp(history + "?size=101", get, fixture.session(), null, null), 400, "MALFORMED_REQUEST");
        var manual = manualCommand(UUID.randomUUID(), "MANUAL_CASH", "100", "2020-01-01", null);
        problem(confirm(fixture, debtPath(rows.get(0)), manual), 409, "ALREADY_PAID");
        assertThat(confirm(fixture, debtPath(rows.get(1)), withNewManualIdentity(manual)).getStatusCode().value()).isEqualTo(201);
        var paid = delivery(fixture, rows.get(1), 1);
        assertThat(simulationResults.deliver(paid).name()).isEqualTo("REJECTED_PAID");
        assertThat(simulationResults.deliver(paid).name()).isEqualTo("PRESERVED_TERMINAL");
        assertThat(jdbc.queryForObject("select classification from result_delivery where attempt_id=? order by id desc limit 1", String.class, paid.attempt())).isEqualTo("DUPLICATE");
        String acceptedId = jdbc.queryForObject("select id from payment_record where attempt_id=?", String.class, first.attempt());
        problem(correct(fixture, debtPath(rows.get(0)) + "/payments/" + acceptedId + "/reverse", "Fictional correction"), 409, "PAYMENT_NOT_REVERSIBLE");
        assertThat(correct(fixture, debtPath(rows.get(2)) + "/cancel", "Fictional cancellation").getStatusCode().value()).isEqualTo(200);
        assertThat(simulationResults.deliver(delivery(fixture, rows.get(2), 1)).name()).isEqualTo("REJECTED_CANCELLED");
        expireAttempt(rows.get(3), 1);
        var late = delivery(fixture, rows.get(3), 1);
        assertThat(simulationResults.deliver(late).name()).isEqualTo("TIMED_OUT");
        assertThat(initiate(linkToken(fixture, rows.get(3)), "{\"expectedLatestAttemptNumber\":1}", null).getStatusCode().value()).isEqualTo(202);
        assertThat(simulationResults.deliver(delivery(fixture, rows.get(3), 2)).name()).isEqualTo("ACCEPTED_SUCCESS");
        assertThat(simulationResults.deliver(late).name()).isEqualTo("PRESERVED_TERMINAL");
        var last = delivery(fixture, rows.get(4), 1);
        var migration = migrationJdbc(postgres.getDatabaseName());
        migration.execute("""
                create function imp015_fail_audit() returns trigger language plpgsql as $fixture$
                begin raise exception 'Fictional audit interruption' using errcode='23514'; end $fixture$
                """);
        try {
            migration.execute("create trigger imp015_fail_audit after insert on result_delivery for each row when (new.attempt_id="
                    + last.attempt() + ") execute function imp015_fail_audit()");
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> simulationResults.deliver(last)).isInstanceOf(DataAccessException.class);
            assertThat(attemptWork(rows.get(4), 1).get("status")).isEqualTo("PENDING");
            assertThat(jdbc.queryForObject("select count(*) from payment_record where attempt_id=?", Long.class, last.attempt())).isZero();
        } finally {
            migration.execute("drop trigger if exists imp015_fail_audit on result_delivery");
            migration.execute("drop function imp015_fail_audit()");
        }
        var failure = new com.anvaya.obligations.api.SimulationResults.Delivery(last.owner(), last.attempt(), last.canonical(),
                new com.anvaya.obligations.api.SimulationResults.Result(last.canonical().id(), com.anvaya.obligations.api.SimulationResults.Outcome.FAILURE));
        assertThat(simulationResults.deliver(failure).name()).isEqualTo("ACCEPTED_FAILURE");
        assertReport(fixture, "400", "300", "100", "100", "100", "75.00");
    }

    @Test
    void imp014InitiationReplayRetryAndFinancialInteractions() throws Exception {
        var fixture = activationFixture(3, "100", "2020-01-01");
        var other = participantCollector();
        assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
        var rows = issuance(fixture);
        var first = rows.get(0);
        var second = rows.get(1);
        var third = rows.get(2);
        String token = linkToken(fixture, first), token2 = linkToken(fixture, second), token3 = linkToken(fixture, third);
        var get = org.springframework.http.HttpMethod.GET;
        var post = org.springframework.http.HttpMethod.POST;
        problem(initiate(null, FIRST_ATTEMPT, fixture.session()), 404, "INVALID_PAYMENT_LINK");
        problem(initiate("invalid", FIRST_ATTEMPT, null), 404, "INVALID_PAYMENT_LINK");
        problem(initiate(token, "{\"expectedLatestAttemptNumber\":0}", null), 422, "VALIDATION_FAILED");
        problem(initiate(token, "{}", null), 422, "VALIDATION_FAILED");
        problem(initiate(token, "{\"expectedLatestAttemptNumber\":2147483648}", null), 422, "VALIDATION_FAILED");
        problem(initiate(token, "{\"expectedLatestAttemptNumber\":null,\"expectedLatestAttemptNumber\":null}", null),
                400, "MALFORMED_REQUEST");
        problem(initiate(token, "{\"expectedLatestAttemptNumber\":\"1\"}", null), 400, "MALFORMED_REQUEST");
        problem(initiate(token, "{\"expectedLatestAttemptNumber\":null,\"amountPaise\":\"1\"}", null), 400, "MALFORMED_REQUEST");
        problem(initiate(token, "{\"expectedLatestAttemptNumber\":null,\"outcome\":\"SUCCESS\"}", null), 400, "MALFORMED_REQUEST");
        for (String field : List.of("resultId", "simulatedReference", "acceptedAt", "obligationId")) {
            problem(initiate(token, "{\"expectedLatestAttemptNumber\":null,\"" + field + "\":\"fixture\"}", null),
                    400, "MALFORMED_REQUEST");
        }
        for (String header : List.of("Origin", "Referer", "Sec-Fetch-Site", "Sec-Fetch-Mode")) {
            String value = switch (header) {
                case "Origin", "Referer" -> "https://foreign.example";
                case "Sec-Fetch-Site" -> "cross-site";
                default -> "cors";
            };
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(GUEST + "/attempts")
                            .header("Authorization", "PaymentLink " + token).header(header, value)
                            .contentType("application/json").content(FIRST_ATTEMPT))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        }
        problem(initiate(token, "{\"expectedLatestAttemptNumber\":1}", null), 409, "ATTEMPT_STATE_CHANGED");
        var concurrent = orderedCorrectionRace(fixture, first.get("id"),
                () -> initiate(token, FIRST_ATTEMPT, fixture.session()), () -> initiate(token, FIRST_ATTEMPT, null));
        assertThat(concurrent.stream().map(r -> r.getStatusCode().value())).containsExactlyInAnyOrder(202, 200);
        var initial = json.readTree(concurrent.getFirst().getBody());
        assertThat(json.readTree(concurrent.getLast().getBody())).isEqualTo(initial);
        assertThat(initial.get("latestAttempt").get("attemptNumber").asInt()).isEqualTo(1);
        assertThat(initial.get("latestAttempt").get("status").asText()).isEqualTo("PENDING");
        assertThat(initial.get("latestAttempt").size()).isEqualTo(6);
        assertThat(initial.size()).isEqualTo(4);
        assertThat(concurrent.getFirst().getHeaders().getFirst("Set-Cookie")).isNull();
        var stored = attemptWork(first, 1);
        assertThat(stored.get("state")).isEqualTo("READY");
        assertThat(stored.get("claim_count")).isEqualTo(0);
        assertThat(stored.get("claim_token")).isNull();
        assertThat(stored.get("planned_outcome")).isEqualTo("SUCCESS");
        assertThat(stored.get("deadline_at")).isEqualTo(java.sql.Timestamp.from(((java.sql.Timestamp)stored.get("initiated_at")).toInstant().plusSeconds(300)));
        assertThat(json.readTree(initiate(token, FIRST_ATTEMPT, null).getBody())).isEqualTo(initial);
        assertThat(attemptWork(first, 1)).isEqualTo(stored);
        assertThat(jdbc.queryForObject("select count(*) from payment_attempt where obligation_id=?", Long.class, first.get("id"))).isEqualTo(1);
        assertThat(json.readTree(guest(token, null).getBody()).get("latestAttempt")).isEqualTo(initial.get("latestAttempt"));
        String history = debtPath(first) + "/attempts";
        problem(authHttp(history, get, other, null, null), 404, "RESOURCE_NOT_FOUND");
        problem(authHttp(history, get, null, null, null), 401, "AUTHENTICATION_REQUIRED");
        problem(authHttp(history + "?size=101", get, fixture.session(), null, null), 400, "MALFORMED_REQUEST");
        assertReport(fixture, "300", "0", "300", "300", "0", "0.00");

        expireAttempt(first, 1);
        problem(initiate(token, FIRST_ATTEMPT, null), 409, "ATTEMPT_STATE_CHANGED");
        var timedOut = attemptWork(first, 1);
        assertThat(timedOut.get("status")).isEqualTo("FAILED");
        assertThat(timedOut.get("failure_reason")).isEqualTo("TIMEOUT");
        assertThat(timedOut.get("result_id")).isEqualTo(stored.get("result_id"));
        var retry = initiate(token, "{\"expectedLatestAttemptNumber\":1}", null);
        assertThat(retry.getStatusCode().value()).isEqualTo(202);
        assertThat(json.readTree(retry.getBody()).get("latestAttempt").get("attemptNumber").asInt()).isEqualTo(2);
        assertThat(attemptWork(first, 2).get("result_id")).isNotEqualTo(stored.get("result_id"));
        assertThat(attemptWork(first, 1)).isEqualTo(timedOut);
        var page = json.readTree(authHttp(history + "?size=1", get, fixture.session(), null, null).getBody());
        assertThat(page.get("totalItems").asText()).isEqualTo("2");
        assertThat(page.get("items").get(0).get("attemptNumber").asInt()).isEqualTo(2);
        var older = json.readTree(authHttp(history + "?page=1&size=1", get, fixture.session(), null, null).getBody()).get("items").get(0);
        assertThat(older.get("failureReason").asText()).isEqualTo("TIMEOUT");
        assertThat(older.get("id").isTextual()).isTrue();
        assertThat(older.get("acceptedPaymentId").isNull()).isTrue();
        assertThat(older.size()).isEqualTo(9);
        assertReport(fixture, "300", "0", "300", "300", "0", "0.00");

        var pending = attemptWork(first, 2);
        String exact = debtPath(first) + "/payment-links/" + first.get("link_id");
        var replacement = authHttp(exact + "/regenerate", post, fixture.session(), null, origin());
        assertThat(replacement.getStatusCode().value()).isEqualTo(201);
        problem(initiate(token, FIRST_ATTEMPT, null), 404, "INVALID_PAYMENT_LINK");
        String replacementToken = credential(json.readTree(replacement.getBody()));
        assertThat(initiate(replacementToken, FIRST_ATTEMPT, null).getStatusCode().value()).isEqualTo(200);
        assertThat(attemptWork(first, 2)).isEqualTo(pending);
        assertThat(confirm(fixture, debtPath(first), manualCommand(UUID.randomUUID(), "MANUAL_CASH", "100", "2020-01-01", null))
                .getStatusCode().value()).isEqualTo(201);
        problem(initiate(replacementToken, FIRST_ATTEMPT, null), 409, "ALREADY_PAID");
        assertThat(attemptWork(first, 2)).isEqualTo(pending);
        // History itself resolves the expired attempt even after full manual fulfillment.
        expireAttempt(first, 2);
        var paidHistory = json.readTree(authHttp(history, get, fixture.session(), null, null).getBody());
        assertThat(paidHistory.get("totalItems").asText()).isEqualTo("2");
        assertThat(paidHistory.get("items").get(0).get("failureReason").asText()).isEqualTo("TIMEOUT");
        assertThat(paidHistory.get("items").get(0).get("acceptedPaymentId").isNull()).isTrue();
        assertThat(json.readTree(authHttp(debtPath(first), get, fixture.session(), null, null).getBody()).get("status").asText()).isEqualTo("PAID");
        assertThat(initiate(token2, FIRST_ATTEMPT, null).getStatusCode().value()).isEqualTo(202);
        assertThat(correct(fixture, debtPath(second) + "/cancel", "Fictional cancellation").getStatusCode().value()).isEqualTo(200);
        problem(initiate(token2, FIRST_ATTEMPT, null), 409, "OBLIGATION_CANCELLED");
        expireAttempt(second, 1);
        var cancelled = json.readTree(guest(token2, null).getBody());
        assertThat(cancelled.get("obligationStatus").asText()).isEqualTo("CANCELLED");
        assertThat(cancelled.get("latestAttempt").get("failureReason").asText()).isEqualTo("TIMEOUT");
        var cancelledHistory = json.readTree(authHttp(debtPath(second) + "/attempts", get, fixture.session(), null, null).getBody());
        assertThat(cancelledHistory.get("totalItems").asText()).isEqualTo("1");
        assertThat(cancelledHistory.get("items").get(0).get("failureReason").asText()).isEqualTo("TIMEOUT");
        assertReport(fixture, "200", "100", "100", "100", "100", "50.00");
        var revoked = authHttp(debtPath(third) + "/payment-links/" + third.get("link_id") + "/revoke", post, fixture.session(), null, origin());
        assertThat(revoked.getStatusCode().value()).isEqualTo(200);
        problem(initiate(token3, FIRST_ATTEMPT, null), 404, "INVALID_PAYMENT_LINK");
    }

    @Autowired com.anvaya.application.AttemptTimeoutSweep timeoutSweep;

    @Test
    void imp014AtomicFailureAndConcurrentTimeoutResolution() throws Exception {
        var fixture = activationFixture(3, "100", "2099-01-01");
        assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
        var rows = issuance(fixture);
        var first = rows.get(0); var second = rows.get(1); var third = rows.get(2);
        String token = linkToken(fixture, first), secondToken = linkToken(fixture, second), thirdToken = linkToken(fixture, third);
        var migration = migrationJdbc(postgres.getDatabaseName());
        migration.execute("""
                create function imp014_fail() returns trigger language plpgsql as $fixture$
                begin raise exception 'Fictional initiation failure' using errcode='23514'; end $fixture$
                """);
        try {
            for (String table : List.of("payment_attempt", "simulation_work")) {
                migration.execute("create trigger imp014_fail after insert on " + table + " for each row when (new.collector_id="
                        + fixture.owner() + ") execute function imp014_fail()");
                try {
                    problem(initiate(token, FIRST_ATTEMPT, null), 500, "INTERNAL_ERROR");
                    assertThat(jdbc.queryForObject("select count(*) from payment_attempt where collector_id=?", Long.class, fixture.owner())).isZero();
                    assertThat(jdbc.queryForObject("select count(*) from simulation_work where collector_id=?", Long.class, fixture.owner())).isZero();
                } finally { migration.execute("drop trigger imp014_fail on " + table); }
            }
        } finally { migration.execute("drop function imp014_fail()"); }
        assertThat(initiate(token, FIRST_ATTEMPT, null).getStatusCode().value()).isEqualTo(202);
        assertThat(initiate(secondToken, FIRST_ATTEMPT, null).getStatusCode().value()).isEqualTo(202);
        assertThat(initiate(thirdToken, FIRST_ATTEMPT, null).getStatusCode().value()).isEqualTo(202);
        expireAttempt(first, 1);
        expireAttempt(second, 1);
        var get = org.springframework.http.HttpMethod.GET;
        var aged = attemptWork(first, 1);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
             var gate = source(postgres.getDatabaseName(), MIGRATION, MIGRATION_PASSWORD).getConnection()) {
            gate.setAutoCommit(false);
            try (var lock = gate.prepareStatement("select id from payment_obligation where id=? for update")) {
                lock.setLong(1, ((Number)first.get("id")).longValue());
                lock.executeQuery().close();
            }
            try {
                var onAccess = executor.submit(() -> authHttp(debtPath(first), get, fixture.session(), null, null));
                awaitFinancialWaiters("%payment_obligation%for%update%", 1);
                var sweep = executor.submit(timeoutSweep::sweep);
                awaitFinancialWaiters("%payment_obligation%for%update%", 2);
                gate.commit();
                assertThat(json.readTree(onAccess.get(30, java.util.concurrent.TimeUnit.SECONDS).getBody()).get("latestAttempt").get("failureReason").asText()).isEqualTo("TIMEOUT");
                sweep.get(30, java.util.concurrent.TimeUnit.SECONDS);
            } finally { gate.rollback(); }
        }
        var terminal = attemptWork(first, 1);
        assertThat(terminal.get("deadline_at")).isEqualTo(aged.get("deadline_at"));
        assertThat(terminal.get("result_id")).isEqualTo(aged.get("result_id"));
        assertThat(attemptWork(second, 1).get("failure_reason")).isEqualTo("TIMEOUT");
        assertThat(attemptWork(third, 1).get("status")).isEqualTo("PENDING");
        timeoutSweep.sweep();
        assertThat(attemptWork(first, 1)).isEqualTo(terminal);
        assertReport(fixture, "300", "0", "300", "0", "0", "0.00");

        // Set up a near-deadline fixture, then prove the access waits for the business lock
        // before sampling time. The database itself controls the wait until its deadline.
        migration.update("""
                update payment_attempt set initiated_at=statement_timestamp()-interval '5 minutes'+interval '5 seconds',
                  deadline_at=statement_timestamp()+interval '5 seconds' where obligation_id=?
                """, third.get("id"));
        var crossing = attemptWork(third, 1);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
             var gate = source(postgres.getDatabaseName(), MIGRATION, MIGRATION_PASSWORD).getConnection()) {
            gate.setAutoCommit(false);
            try (var lock = gate.prepareStatement("select id from payment_obligation where id=? for update")) {
                lock.setLong(1, ((Number)third.get("id")).longValue());
                lock.executeQuery().close();
            }
            try {
                var waiting = executor.submit(() -> guest(thirdToken, null));
                awaitFinancialWaiters("%payment_obligation%for%update%", 1);
                assertThat(jdbc.queryForObject("select clock_timestamp()<deadline_at from payment_attempt where obligation_id=?",
                        Boolean.class, third.get("id"))).isTrue();
                jdbc.query("select pg_sleep(greatest(0,extract(epoch from deadline_at-clock_timestamp()))) from payment_attempt where obligation_id=?",
                        (r,n) -> true, third.get("id"));
                gate.commit();
                assertThat(json.readTree(waiting.get(30, java.util.concurrent.TimeUnit.SECONDS).getBody())
                        .get("latestAttempt").get("failureReason").asText()).isEqualTo("TIMEOUT");
            } finally { gate.rollback(); }
        }
        assertThat(attemptWork(third, 1).get("deadline_at")).isEqualTo(crossing.get("deadline_at"));
        assertReport(fixture, "300", "0", "300", "0", "0", "0.00");
    }

    @Test
    void imp014RevocationWinningOrdersAndCreationAdmission() throws Exception {
        var fixture = activationFixture(3, "100", "2099-01-01");
        assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
        var rows = issuance(fixture);
        var first = rows.get(0); var second = rows.get(1); var third = rows.get(2);
        String token = linkToken(fixture, first), secondToken = linkToken(fixture, second), thirdToken = linkToken(fixture, third);
        var post = org.springframework.http.HttpMethod.POST;
        String firstRevoke = debtPath(first) + "/payment-links/" + first.get("link_id") + "/revoke";
        String secondRevoke = debtPath(second) + "/payment-links/" + second.get("link_id") + "/revoke";
        var revokeWins = orderedCorrectionRace(fixture, first.get("id"),
                () -> authHttp(firstRevoke, post, fixture.session(), null, origin()),
                () -> initiate(token, FIRST_ATTEMPT, null));
        assertThat(revokeWins.getFirst().getStatusCode().value()).isEqualTo(200);
        problem(revokeWins.getLast(), 404, "INVALID_PAYMENT_LINK");
        assertThat(jdbc.queryForObject("select count(*) from payment_attempt where obligation_id=?", Long.class, first.get("id"))).isZero();
        var initiateWins = orderedCorrectionRace(fixture, second.get("id"),
                () -> initiate(secondToken, FIRST_ATTEMPT, null),
                () -> authHttp(secondRevoke, post, fixture.session(), null, origin()));
        assertThat(initiateWins.getFirst().getStatusCode().value()).isEqualTo(202);
        assertThat(initiateWins.getLast().getStatusCode().value()).isEqualTo(200);
        var preserved = attemptWork(second, 1);
        problem(guest(secondToken, null), 404, "INVALID_PAYMENT_LINK");
        String regenerate = secondRevoke.replace("/revoke", "/regenerate");
        var next = authHttp(regenerate, post, fixture.session(), null, origin());
        assertThat(next.getStatusCode().value()).isEqualTo(201);
        var reopened = guest(credential(json.readTree(next.getBody())), null);
        assertThat(json.readTree(reopened.getBody()).get("latestAttempt"))
                .isEqualTo(json.readTree(initiateWins.getFirst().getBody()).get("latestAttempt"));
        assertThat(attemptWork(second, 1)).isEqualTo(preserved);
        for (int number = 1; number <= 5; number++) {
            String expected = number == 1 ? FIRST_ATTEMPT : "{\"expectedLatestAttemptNumber\":" + (number - 1) + "}";
            assertThat(initiate(thirdToken, expected, null).getStatusCode().value()).isEqualTo(202);
            assertThat(initiate(thirdToken, expected, null).getStatusCode().value()).isEqualTo(200);
            // Trusted terminal failure fixture; asynchronous result processing is deferred.
            jdbc.update("""
                    update payment_attempt set status='FAILED',resolved_at=clock_timestamp(),failure_reason='SIMULATED_FAILURE'
                    where obligation_id=? and attempt_number=?
                    """, third.get("id"), number);
            problem(initiate(thirdToken, expected, null), 409, "ATTEMPT_STATE_CHANGED");
        }
        var fifth = attemptWork(third, 5);
        var limited = initiate(thirdToken, "{\"expectedLatestAttemptNumber\":5}", null);
        problem(limited, 429, "RATE_LIMIT_EXCEEDED");
        assertThat(limited.getHeaders().getFirst("Retry-After")).isNotBlank();
        assertThat(attemptWork(third, 5)).isEqualTo(fifth);
        assertThat(jdbc.queryForObject("select count(*) from payment_attempt where obligation_id=?", Long.class, third.get("id"))).isEqualTo(5);
        assertThat(jdbc.queryForObject("""
                select count(*) from simulation_work w join payment_attempt a on a.id=w.attempt_id
                where a.obligation_id=?
                """, Long.class, third.get("id"))).isEqualTo(5);
        assertReport(fixture, "300", "0", "300", "0", "0", "0.00");
    }

    @Test
    void imp014IndependentContextRecoversPersistedDeadlineWithScheduledSweep() throws Exception {
        var fixture = activationFixture(1, "100", "2099-01-01");
        assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
        var row = issuance(fixture).getFirst();
        String token = linkToken(fixture, row);
        assertThat(initiate(token, FIRST_ATTEMPT, null).getStatusCode().value()).isEqualTo(202);
        expireAttempt(row, 1);
        var original = attemptWork(row, 1);
        assertThat(original.get("status")).isEqualTo("PENDING");
        var env = serverContext.getEnvironment();
        var properties = new java.util.HashMap<String,Object>();
        for (String key : List.of("spring.datasource.url", "spring.datasource.username", "spring.datasource.password",
                "spring.liquibase.user", "spring.liquibase.password", "anvaya.links.active-key-id", "anvaya.links.key-file"))
            properties.put(key, env.getRequiredProperty(key));
        properties.put("server.port", "0");
        properties.put("management.server.port", "0");
        properties.put("anvaya.simulation.timeout-sweep-delay", "100ms");
        try (var restarted = new org.springframework.boot.builder.SpringApplicationBuilder(AnvayaApplication.class)
                .profiles("test").initializers(context -> context.getEnvironment().getPropertySources().addFirst(
                        new org.springframework.core.env.MapPropertySource("isolated-recovery", properties))).run()) {
            long end = System.nanoTime() + java.time.Duration.ofSeconds(10).toNanos();
            while ("PENDING".equals(attemptWork(row, 1).get("status")) && System.nanoTime() < end)
                Thread.sleep(20);
            var recovered = attemptWork(row, 1);
            assertThat(recovered.get("status")).isEqualTo("FAILED");
            assertThat(recovered.get("failure_reason")).isEqualTo("TIMEOUT");
            assertThat(recovered.get("initiated_at")).isEqualTo(original.get("initiated_at"));
            assertThat(recovered.get("deadline_at")).isEqualTo(original.get("deadline_at"));
            assertThat(recovered.get("result_id")).isEqualTo(original.get("result_id"));
            assertThat(recovered.get("state")).isEqualTo("READY");
        }
        assertReport(fixture, "100", "0", "100", "0", "0", "0.00");
    }

    private org.springframework.http.ResponseEntity<String> reminder(ActivationFixture fixture, Map<String,Object> row,
            Object reviewed) throws Exception {
        return authHttp(debtPath(row) + (reviewed == null ? "/reminder/prepare" : "/reminder/authorize-copy"),
                org.springframework.http.HttpMethod.POST, fixture.session(),
                reviewed == null ? null : Map.of("reviewedLinkId", reviewed.toString()), origin());
    }

    @Test
    void reminderContentEligibilityAndStaleContract() throws Exception {
        var fixture = activationFixture(6, "9007199254740993", "2020-12-15");
        var other = participantCollector();
        var post = org.springframework.http.HttpMethod.POST;
        assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
        var rows = issuance(fixture);
        var first = rows.getFirst();
        String base = debtPath(first);
        var prepared = reminder(fixture, first, null);
        assertThat(prepared.getStatusCode().value()).isEqualTo(200);
        assertThat(prepared.getHeaders().getCacheControl()).isEqualTo("no-store");
        var body = json.readTree(prepared.getBody());
        assertThat(body.size()).isEqualTo(4);
        assertThat(body.get("obligationId").asText()).isEqualTo(first.get("id").toString());
        assertThat(body.get("linkId").asText()).isEqualTo(first.get("link_id").toString());
        assertThat(body.get("message").asText().contains("₹90071992547409.93")).isTrue();
        assertThat(body.get("message").asText().contains("15 December 2020")).isTrue();
        var link = json.readTree(authHttp(base + "/payment-link", org.springframework.http.HttpMethod.GET,
                fixture.session(), null, null).getBody());
        assertThat(body.get("message").asText().endsWith(link.get("shareUrl").asText())).isTrue();
        var before = jdbc.queryForObject("select count(*) from payment_record where collector_id=?", Long.class, fixture.owner());
        var authorized = reminder(fixture, first, first.get("link_id"));
        assertThat(authorized.getStatusCode().value()).isEqualTo(200);
        var fresh = json.readTree(authorized.getBody());
        assertThat(fresh.get("message").equals(body.get("message"))).isTrue();
        assertThat(java.time.Instant.parse(fresh.get("validatedAt").asText()))
                .isAfterOrEqualTo(java.time.Instant.parse(body.get("validatedAt").asText()));
        assertThat(jdbc.queryForObject("select count(*) from payment_record where collector_id=?", Long.class, fixture.owner())).isEqualTo(before);
        for (String operation : List.of("prepare", "authorize-copy")) {
            Object input = operation.equals("prepare") ? null : Map.of("reviewedLinkId", first.get("link_id").toString());
            String path = base + "/reminder/" + operation;
            problem(authHttp(path, post, null, input, origin()), 401, "AUTHENTICATION_REQUIRED");
            problem(authHttp(path, post, other, input, origin()), 404, "RESOURCE_NOT_FOUND");
            problem(authHttp(path, post, new BrowserSession(fixture.session().cookie(), null), input, origin()), 403, "CSRF_INVALID");
        }
        problem(reminder(fixture, first, rows.get(1).get("link_id")), 404, "RESOURCE_NOT_FOUND");
        problem(authHttp(base + "/reminder/authorize-copy", post, fixture.session(), Map.of(), origin()), 422, "VALIDATION_FAILED");
        problem(authHttp(base + "/reminder/authorize-copy", post, fixture.session(), Map.of("reviewedLinkId", 1), origin()), 400, "MALFORMED_REQUEST");
        problem(authHttp(base + "/reminder/prepare", post, fixture.session(), Map.of(), origin()), 400, "MALFORMED_REQUEST");

        var payment = confirm(fixture, base, manualCommand(UUID.randomUUID(), "MANUAL_CASH", "9007199254740993", "2020-01-01", null));
        assertThat(payment.getStatusCode().value()).isEqualTo(201);
        problem(reminder(fixture, first, first.get("link_id")), 409, "OBLIGATION_NOT_PAYABLE");
        problem(reminder(fixture, first, null), 409, "OBLIGATION_NOT_PAYABLE");
        assertThat(correct(fixture, base + "/payments/" + json.readTree(payment.getBody()).get("id").asText() + "/reverse",
                "Fictional correction").getStatusCode().value()).isEqualTo(200);
        assertThat(reminder(fixture, first, null).getStatusCode().value()).isEqualTo(200);
        assertThat(reminder(fixture, first, first.get("link_id")).getStatusCode().value()).isEqualTo(200);

        var second = rows.get(1);
        assertThat(reminder(fixture, second, null).getStatusCode().value()).isEqualTo(200);
        assertThat(correct(fixture, debtPath(second) + "/cancel", "Fictional cancellation").getStatusCode().value()).isEqualTo(200);
        problem(reminder(fixture, second, second.get("link_id")), 409, "OBLIGATION_NOT_PAYABLE");
        problem(reminder(fixture, second, null), 409, "OBLIGATION_NOT_PAYABLE");

        var third = rows.get(2);
        assertThat(reminder(fixture, third, null).getStatusCode().value()).isEqualTo(200);
        String exact = debtPath(third) + "/payment-links/" + third.get("link_id");
        assertThat(authHttp(exact + "/revoke", post, fixture.session(), null, origin()).getStatusCode().value()).isEqualTo(200);
        problem(reminder(fixture, third, third.get("link_id")), 409, "PAYMENT_LINK_NOT_VALID");
        problem(reminder(fixture, third, null), 409, "PAYMENT_LINK_NOT_VALID");
        var successor = authHttp(exact + "/regenerate", post, fixture.session(), null, origin());
        assertThat(successor.getStatusCode().value()).isEqualTo(201);
        problem(reminder(fixture, third, third.get("link_id")), 409, "STALE_PAYMENT_LINK");
        var replacement = reminder(fixture, third, null);
        assertThat(replacement.getStatusCode().value()).isEqualTo(200);
        assertThat(json.readTree(replacement.getBody()).get("linkId")).isEqualTo(json.readTree(successor.getBody()).get("id"));

        var fourth = rows.get(3);
        assertThat(reminder(fixture, fourth, null).getStatusCode().value()).isEqualTo(200);
        assertThat(initiate(linkToken(fixture, fourth), FIRST_ATTEMPT, null).getStatusCode().value()).isEqualTo(202);
        assertThat(reminder(fixture, fourth, fourth.get("link_id")).getStatusCode().value()).isEqualTo(200);
        assertThat(simulationResults.deliver(delivery(fixture, fourth, 1)).name()).isEqualTo("ACCEPTED_SUCCESS");
        problem(reminder(fixture, fourth, fourth.get("link_id")), 409, "OBLIGATION_NOT_PAYABLE");

        var fifth = rows.get(4);
        assertThat(initiate(linkToken(fixture, fifth), FIRST_ATTEMPT, null).getStatusCode().value()).isEqualTo(202);
        expireAttempt(fifth, 1);
        var expired = attemptWork(fifth, 1);
        assertThat(reminder(fixture, fifth, null).getStatusCode().value()).isEqualTo(200);
        assertThat(reminder(fixture, fifth, fifth.get("link_id")).getStatusCode().value()).isEqualTo(200);
        assertThat(attemptWork(fifth, 1)).isEqualTo(expired);
        assertThat(simulationResults.deliver(delivery(fixture, fifth, 1)).name()).isEqualTo("TIMED_OUT");
        assertThat(reminder(fixture, fifth, fifth.get("link_id")).getStatusCode().value()).isEqualTo(200);

        // Fault injection in the isolated migration-owned database only.
        var sixth = rows.get(5);
        var migration = migrationJdbc(postgres.getDatabaseName());
        migration.update("update payment_link set encryption_key_id=? where id=?", "unavailable-test-key", sixth.get("link_id"));
        problem(reminder(fixture, sixth, null), 503, "LINK_CREDENTIAL_UNAVAILABLE");
        problem(reminder(fixture, sixth, sixth.get("link_id")), 503, "LINK_CREDENTIAL_UNAVAILABLE");
        migration.update("delete from payment_link where id=?", sixth.get("link_id"));
        problem(reminder(fixture, sixth, null), 409, "PAYMENT_LINK_NOT_VALID");
        problem(reminder(fixture, sixth, sixth.get("link_id")), 409, "PAYMENT_LINK_NOT_VALID");
    }

    @Test
    void reminderAuthorizationSerializesWithFinancialMutations() throws Exception {
        var fixture = activationFixture(10, "100", "2099-01-01");
        assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
        var rows = issuance(fixture);
        for (int index = 0; index < rows.size(); index++) {
            var row = rows.get(index);
            assertThat(reminder(fixture, row, null).getStatusCode().value()).isEqualTo(200);
            String base = debtPath(row);
            String exact = base + "/payment-links/" + row.get("link_id");
            var post = org.springframework.http.HttpMethod.POST;
            java.util.concurrent.Callable<String> copy = () -> Integer.toString(reminder(fixture, row, row.get("link_id")).getStatusCode().value());
            java.util.concurrent.Callable<String> mutation;
            String expected;
            switch (index / 2) {
                case 0 -> {
                    mutation = () -> Integer.toString(confirm(fixture, base,
                            manualCommand(UUID.randomUUID(), "MANUAL_CASH", "100", "2020-01-01", null)).getStatusCode().value());
                    expected = "201";
                }
                case 1 -> {
                    assertThat(initiate(linkToken(fixture, row), FIRST_ATTEMPT, null).getStatusCode().value()).isEqualTo(202);
                    var result = delivery(fixture, row, 1);
                    mutation = () -> simulationResults.deliver(result).name();
                    expected = "ACCEPTED_SUCCESS";
                }
                case 2 -> {
                    mutation = () -> Integer.toString(correct(fixture, base + "/cancel", "Fictional cancellation").getStatusCode().value());
                    expected = "200";
                }
                case 3 -> {
                    mutation = () -> Integer.toString(authHttp(exact + "/revoke", post, fixture.session(), null, origin()).getStatusCode().value());
                    expected = "200";
                }
                default -> {
                    mutation = () -> Integer.toString(authHttp(exact + "/regenerate", post, fixture.session(), null, origin()).getStatusCode().value());
                    expected = "201";
                }
            }
            boolean mutationFirst = index % 2 == 0;
            assertThat(orderedCorrectionRace(fixture, row.get("id"), mutationFirst ? mutation : copy, mutationFirst ? copy : mutation))
                    .containsExactlyElementsOf(mutationFirst ? List.of(expected, "409") : List.of("200", expected));
        }
    }

    @Test
    void linkManagementAndGuestContract() throws Exception {
        var fixture = activationFixture(3, "9007199254740993", "2020-12-15");
        var other = participantCollector();
        var get = org.springframework.http.HttpMethod.GET;
        var post = org.springframework.http.HttpMethod.POST;
        assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
        var rows = issuance(fixture);
        var first = rows.getFirst();
        assertThat(authHttp("/api/v1/participants/" + first.get("participant_id"), org.springframework.http.HttpMethod.PUT,
                fixture.session(), Map.of("name", "Private fixture profile", "contactEmail", "fixture-private@example.test",
                        "contactPhone", "+91 00000 00000"), origin()).getStatusCode().value()).isEqualTo(200);
        String base = "/api/v1/obligations/" + first.get("id");
        String exact = base + "/payment-links/" + first.get("link_id");
        var retrieved = authHttp(base + "/payment-link", get, fixture.session(), null, null);
        assertThat(retrieved.getStatusCode().value()).isEqualTo(200);
        assertThat(retrieved.getHeaders().getCacheControl()).isEqualTo("no-store");
        var link = json.readTree(retrieved.getBody());
        assertThat(link.size()).isEqualTo(7);
        assertThat(link.get("status").asText()).isEqualTo("VALID");
        assertThat(link.get("previousLinkId").isNull()).isTrue();
        assertThat(java.net.URI.create(link.get("shareUrl").asText()).getHost()).isEqualTo("example.invalid");
        String token = credential(link);
        problem(authHttp(base + "/payment-link", get, other, null, null), 404, "RESOURCE_NOT_FOUND");
        problem(authHttp(exact + "/revoke", post, other, null, origin()), 404, "RESOURCE_NOT_FOUND");
        problem(authHttp(exact + "/regenerate", post, other, null, origin()), 404, "RESOURCE_NOT_FOUND");
        problem(authHttp(base + "/payment-links/" + rows.get(1).get("link_id") + "/revoke", post,
                fixture.session(), null, origin()), 404, "RESOURCE_NOT_FOUND");
        problem(authHttp(exact + "/revoke", post, new BrowserSession(fixture.session().cookie(), null),
                null, origin()), 403, "CSRF_INVALID");
        problem(guest(null, fixture.session()), 404, "INVALID_PAYMENT_LINK");
        problem(guest("invalid", null), 404, "INVALID_PAYMENT_LINK");
        problem(guest(java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]), null),
                404, "INVALID_PAYMENT_LINK");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(GUEST)
                .header("Authorization", "PaymentLink " + token, "PaymentLink " + token))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
        var guestResponse = guest(token, null);
        assertThat(guestResponse.getStatusCode().value()).isEqualTo(200);
        assertThat(guestResponse.getHeaders().getFirst("Set-Cookie")).isNull();
        assertThat(guestResponse.getHeaders().getFirst("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(guestResponse.getHeaders().getCacheControl()).isEqualTo("no-store");
        var projected = json.readTree(guestResponse.getBody());
        assertThat(projected.properties().stream().map(Map.Entry::getKey).toList()).containsExactlyInAnyOrder(
                "collectorDisplayName", "participantLabel", "collectionTitle", "amountPaise", "currency",
                "dueDate", "obligationStatus", "canStartNewAttempt", "latestAttempt", "pollAfterSeconds");
        assertThat(projected.get("participantLabel").asText()).isEqualTo("M.");
        assertThat(guestResponse.getBody().contains("fixture-private@example.test")).isFalse();
        assertThat(guestResponse.getBody().contains("+91 00000 00000")).isFalse();
        assertThat(guestResponse.getBody().contains("Private fixture profile")).isFalse();
        assertThat(projected.get("amountPaise").asText()).isEqualTo("9007199254740993");
        assertThat(projected.get("obligationStatus").asText()).isEqualTo("OVERDUE");
        assertThat(projected.get("canStartNewAttempt").asBoolean()).isTrue();
        var server = (org.springframework.boot.web.embedded.tomcat.TomcatWebServer) serverContext.getWebServer();
        var servletContext = (org.apache.catalina.Context) server.getTomcat().getHost().findChild("");
        String sessionId = fixture.session().cookie().split("=", 2)[1];
        var collectorSession = servletContext.getManager().findSession(sessionId);
        long lastAccess = collectorSession.getLastAccessedTime();
        var withCookie = guest(token, fixture.session());
        assertThat(withCookie.getStatusCode().value()).isEqualTo(200);
        assertThat(withCookie.getHeaders().getFirst("Set-Cookie")).isNull();
        assertThat(collectorSession.getLastAccessedTime()).isEqualTo(lastAccess);
        assertThat(json.readTree(withCookie.getBody())).isEqualTo(projected);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(GUEST)
                .header("Authorization", "PaymentLink " + token).header("Origin", "https://foreign.example"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        assertThat(authHttp("me", get, fixture.session(), null, null).getStatusCode().value()).isEqualTo(200);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(base + "/payment-link")
                .header("Authorization", "PaymentLink " + token))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized());

        // Pending work remains attached to the original link and retains its original deadline.
        long attempt = new org.springframework.transaction.support.TransactionTemplate(transactionManager).execute(tx -> {
            Long id = jdbc.queryForObject("""
                    insert into payment_attempt(collector_id,obligation_id,initiating_link_id,attempt_number,initiated_at,deadline_at)
                    values (?,?,?,1,now(),now()+interval '5 minutes') returning id
                    """, Long.class, fixture.owner(), first.get("id"), first.get("link_id"));
            jdbc.update("""
                    insert into simulation_work(collector_id,attempt_id,result_id,planned_outcome,available_at)
                    values (?,?,?,'FAILURE',now()+interval '1 minute')
                    """, fixture.owner(), id, UUID.randomUUID());
            return id;
        });
        var before = jdbc.queryForMap("select status,initiated_at,deadline_at,initiating_link_id from payment_attempt where id=?", attempt);
        var revoked = authHttp(exact + "/revoke", post, fixture.session(), null, origin());
        assertThat(revoked.getStatusCode().value()).isEqualTo(200);
        var revokedLink = json.readTree(revoked.getBody());
        assertThat(revokedLink.get("status").asText()).isEqualTo("REVOKED");
        assertThat(revokedLink.get("shareUrl").isNull()).isTrue();
        assertThat(jdbc.queryForObject("""
                select token_ciphertext is null and encryption_key_id is null and octet_length(token_digest)=32
                from payment_link where id=?
                """, Boolean.class, first.get("link_id"))).isTrue();
        problem(guest(token, null), 404, "INVALID_PAYMENT_LINK");
        assertThat(json.readTree(authHttp(exact + "/revoke", post, fixture.session(), null, origin()).getBody())).isEqualTo(revokedLink);
        assertThat(json.readTree(authHttp(base + "/payment-link", get, fixture.session(), null, null).getBody())).isEqualTo(revokedLink);

        var replacement = authHttp(exact + "/regenerate", post, fixture.session(), null, origin());
        assertThat(replacement.getStatusCode().value()).isEqualTo(201);
        var successor = json.readTree(replacement.getBody());
        assertThat(successor.get("previousLinkId").asText()).isEqualTo(first.get("link_id").toString());
        assertThat(token.equals(credential(successor))).isFalse();
        assertThat(jdbc.queryForMap("select status,initiated_at,deadline_at,initiating_link_id from payment_attempt where id=?", attempt)).isEqualTo(before);
        var pending = json.readTree(guest(credential(successor), null).getBody());
        assertThat(pending.get("latestAttempt").get("status").asText()).isEqualTo("PENDING");
        assertThat(pending.get("canStartNewAttempt").asBoolean()).isFalse();
        assertThat(pending.get("pollAfterSeconds").asInt()).isEqualTo(3);
        problem(authHttp(exact + "/regenerate", post, fixture.session(), null, origin()), 409, "STALE_PAYMENT_LINK");
        assertThat(json.readTree(authHttp(exact + "/revoke", post, fixture.session(), null, origin()).getBody())).isEqualTo(revokedLink);
        assertThat(guest(credential(successor), null).getStatusCode().value()).isEqualTo(200);
        // Two prior regeneration requests have consumed admissions; exhaust the per-obligation limit.
        for (int i = 0; i < 3; i++)
            problem(authHttp(exact + "/regenerate", post, fixture.session(), null, origin()), 409, "STALE_PAYMENT_LINK");
        problem(authHttp(exact + "/regenerate", post, fixture.session(), null, origin()), 429, "RATE_LIMIT_EXCEEDED");

        var paid = rows.get(1);
        jdbc.update("""
                insert into payment_record(collector_id,obligation_id,channel,amount_paise,manual_request_id,payment_date,recorded_by,recorded_at)
                values (?,?,'MANUAL_CASH',9007199254740993,?,(now() at time zone 'Asia/Kolkata')::date,?,now())
                """, fixture.owner(), paid.get("id"), UUID.randomUUID(), fixture.owner());
        var cancelled = rows.get(2);
        jdbc.update("update payment_obligation set cancelled_at=now(),cancelled_by=?,cancellation_reason='Fictional reason' where id=?",
                fixture.owner(), cancelled.get("id"));
        for (var row : List.of(paid, cancelled)) {
            String path = "/api/v1/obligations/" + row.get("id");
            var valid = authHttp(path + "/payment-link", get, fixture.session(), null, null);
            assertThat(valid.getStatusCode().value()).isEqualTo(200);
            var view = json.readTree(guest(credential(json.readTree(valid.getBody())), null).getBody());
            boolean isPaid = row == paid;
            assertThat(view.get("obligationStatus").asText()).isEqualTo(isPaid ? "PAID" : "CANCELLED");
            assertThat(view.get("canStartNewAttempt").asBoolean()).isFalse();
            assertThat(view.size()).isEqualTo(10);
            problem(authHttp(path + "/payment-links/" + row.get("link_id") + "/regenerate", post,
                    fixture.session(), null, origin()), 409, isPaid ? "ALREADY_PAID" : "OBLIGATION_CANCELLED");
        }
    }

    @Test
    void guestPreAuthenticationIpLimitIsBounded() throws Exception {
        for (int i = 0; i < 180; i++) {
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(GUEST)
                    .with(request -> { request.setRemoteAddr("192.0.2.82"); return request; })
                    .header("X-Forwarded-For", "198.51.100." + i))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code").value("INVALID_PAYMENT_LINK"));
        }
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(GUEST)
                .with(request -> { request.setRemoteAddr("192.0.2.82"); return request; })
                .header("X-Forwarded-For", "203.0.113.1"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isTooManyRequests())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().exists("Retry-After"));
    }

    @Test
    void concurrentRegenerationHasOneSuccessor() throws Exception {
        var fixture = activationFixture(1);
        assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
        var row = issuance(fixture).getFirst();
        String base = "/api/v1/obligations/" + row.get("id");
        String path = base + "/payment-links/" + row.get("link_id") + "/regenerate";
        var get = org.springframework.http.HttpMethod.GET;
        var post = org.springframework.http.HttpMethod.POST;
        String original = credential(json.readTree(authHttp(base + "/payment-link", get, fixture.session(), null, null).getBody()));
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
             var gate = source(postgres.getDatabaseName(), RUNTIME, RUNTIME_PASSWORD).getConnection()) {
            gate.setAutoCommit(false);
            try (var lock = gate.prepareStatement("select id from payment_obligation where collector_id=? and id=? for update")) {
                lock.setLong(1, fixture.owner());
                lock.setLong(2, ((Number) row.get("id")).longValue());
                lock.executeQuery().close();
            }
            var first = executor.submit(() -> authHttp(path, post, fixture.session(), null, origin()));
            var second = executor.submit(() -> authHttp(path, post, fixture.session(), null, origin()));
            try {
                long deadline = System.nanoTime() + java.time.Duration.ofSeconds(10).toNanos();
                int waiting = 0;
                while (waiting < 2 && System.nanoTime() < deadline) {
                    waiting = jdbc.queryForObject("""
                            select count(*) from pg_stat_activity where usename='test_runtime' and wait_event_type='Lock'
                            and query like '%payment_obligation%' and query like '%for%update%'
                            """, Integer.class);
                    if (waiting < 2) Thread.sleep(20);
                }
                assertThat(waiting).isEqualTo(2);
            } finally { gate.commit(); }
            var a = first.get(30, java.util.concurrent.TimeUnit.SECONDS);
            var b = second.get(30, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(List.of(a.getStatusCode().value(), b.getStatusCode().value())).containsExactlyInAnyOrder(201,409);
            problem(a.getStatusCode().value() == 409 ? a : b, 409, "STALE_PAYMENT_LINK");
            var successor = json.readTree((a.getStatusCode().value() == 201 ? a : b).getBody());
            assertThat(successor.get("previousLinkId").asText()).isEqualTo(row.get("link_id").toString());
            assertThat(jdbc.queryForObject("select count(*) from payment_link where obligation_id=?", Long.class, row.get("id"))).isEqualTo(2);
            assertThat(jdbc.queryForObject("select count(*) from payment_link where obligation_id=? and revoked_at is null", Long.class, row.get("id"))).isEqualTo(1);
            problem(guest(original, null), 404, "INVALID_PAYMENT_LINK");
            String replacementToken = credential(successor);
            for (int i = 0; i < 60; i++)
                assertThat(guest(replacementToken, null).getStatusCode().value()).isEqualTo(200);
            var limited = guest(replacementToken, null);
            problem(limited, 429, "RATE_LIMIT_EXCEEDED");
            assertThat(limited.getHeaders().getFirst("Retry-After")).isNotNull();
        }
    }

    private void assertReport(ActivationFixture fixture, String expected, String collected, String outstanding,
                              String overdue, String cancelled, String completion) throws Exception {
        var get = org.springframework.http.HttpMethod.GET;
        var response = authHttp(fixture.path() + "/reconciliation", get, fixture.session(), null, null);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        var totals = json.readTree(response.getBody()).get("totals");
        assertThat(totals.get("expectedPaise").asText()).isEqualTo(expected);
        assertThat(totals.get("collectedPaise").asText()).isEqualTo(collected);
        assertThat(totals.get("outstandingPaise").asText()).isEqualTo(outstanding);
        assertThat(totals.get("overduePaise").asText()).isEqualTo(overdue);
        assertThat(totals.get("cancelledPaise").asText()).isEqualTo(cancelled);
        if (completion == null) assertThat(totals.get("completionPercentDisplay").isNull()).isTrue();
        else assertThat(totals.get("completionPercentDisplay").asText()).isEqualTo(completion);
        assertThat(json.readTree(authHttp(fixture.path(), get, fixture.session(), null, null).getBody()).get("totals")).isEqualTo(totals);
        var page = json.readTree(authHttp("/api/v1/collections?status=ACTIVATED", get, fixture.session(), null, null).getBody());
        assertThat(page.get("items").get(0).get("totals")).isEqualTo(totals);
    }

    @Autowired com.anvaya.obligations.api.ObligationReads obligationReads;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;

    @Test
    void db035And036RepeatableReadAndDueDateBoundary() throws Exception {
        var fixture = activationFixture(2, "50000", "2026-12-26");
        assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
        long cycle = Long.parseLong(fixture.cycle());
        var beforeMidnight = java.time.Instant.parse("2026-12-26T18:29:59.999999Z");
        var zone = java.time.ZoneId.of("Asia/Kolkata");
        var dueDay = beforeMidnight.atZone(zone).toLocalDate();
        var followingDay = beforeMidnight.plusNanos(1000).atZone(zone).toLocalDate();
        assertThat(obligationReads.list(fixture.owner(), cycle, 0, 25, "OUTSTANDING", dueDay).totalItems()).isEqualTo("2");
        assertThat(obligationReads.list(fixture.owner(), cycle, 0, 25, "OVERDUE", followingDay).totalItems()).isEqualTo("2");

        var rows = issuance(fixture);
        var row = rows.getFirst();
        var pending = rows.getLast();
        var write = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        write.executeWithoutResult(transaction -> {
            Long attempt = jdbc.queryForObject("""
                insert into payment_attempt(collector_id,obligation_id,initiating_link_id,attempt_number,initiated_at,deadline_at)
                values (?,?,?,1,now(),now()+interval '5 minutes') returning id
                """, Long.class, fixture.owner(), pending.get("id"), pending.get("link_id"));
            jdbc.update("""
                insert into simulation_work(collector_id,attempt_id,result_id,planned_outcome,available_at)
                values (?,?,?,'FAILURE',now()+interval '1 minute')
                """, fixture.owner(), attempt, UUID.randomUUID());
        });
        var pendingDetail = obligationReads.detail(fixture.owner(), ((Number) pending.get("id")).longValue(), dueDay).orElseThrow();
        assertThat(pendingDetail.obligation().status()).isEqualTo("OUTSTANDING");
        assertThat(pendingDetail.latestAttempt().status()).isEqualTo("PENDING");
        assertThat(pendingDetail.activePayment()).isNull();
        var tx = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        tx.setReadOnly(true);
        tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            tx.executeWithoutResult(transaction -> {
                var before = obligationReads.summary(fixture.owner(), cycle, followingDay);
                assertThat(before.totals().outstandingPaise()).isEqualTo("100000");
                try {
                    executor.submit(() -> jdbc.update("""
                        insert into payment_record(collector_id,obligation_id,channel,amount_paise,manual_request_id,payment_date,recorded_by,recorded_at)
                        values (?,?,'MANUAL_CASH',50000,?,(now() at time zone 'Asia/Kolkata')::date,?,now())
                        """, fixture.owner(), row.get("id"), UUID.randomUUID(), fixture.owner())).get(10, java.util.concurrent.TimeUnit.SECONDS);
                } catch (Exception failure) {
                    throw new AssertionError("Concurrent fixture write failed", failure);
                }
                assertThat(obligationReads.summary(fixture.owner(), cycle, followingDay)).isEqualTo(before);
                assertThat(obligationReads.list(fixture.owner(), cycle, 0, 25, "OVERDUE", followingDay).totalItems()).isEqualTo("2");
            });
        }
        var after = obligationReads.summary(fixture.owner(), cycle, followingDay);
        assertThat(after.totals().collectedPaise()).isEqualTo("50000");
        assertThat(after.totals().outstandingPaise()).isEqualTo("50000");
        assertThat(after.totals().overduePaise()).isEqualTo("50000");
        assertThat(after.counts().paid()).isEqualTo(1);
    }

    @Test
    void db038ActivatedAggregateBeyondBigint() throws Exception {
        var fixture = activationFixture(2, Long.toString(Long.MAX_VALUE), "2020-12-15");
        assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
        assertReport(fixture, "18446744073709551614", "0", "18446744073709551614", "18446744073709551614", "0", "0.00");
    }

    @Test
    void db003AndDb041ConcurrentActivationAndHistoricalReplay() throws Exception {
        var fixture = activationFixture(10);
        var post = org.springframework.http.HttpMethod.POST;
        var put = org.springframework.http.HttpMethod.PUT;
        var delete = org.springframework.http.HttpMethod.DELETE;
        var get = org.springframework.http.HttpMethod.GET;
        var review = json.readTree(authHttp(fixture.path() + "/preview", get, fixture.session(), null, null).getBody());
        assertThat(review.get("participantCount").asInt()).isEqualTo(10);
        assertNoIssuance(fixture);
        var barrier = new java.util.concurrent.CyclicBarrier(2);
        com.fasterxml.jackson.databind.JsonNode original;
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Future<org.springframework.http.ResponseEntity<String>> first, second;
            try (var gate = source(postgres.getDatabaseName(), MIGRATION, MIGRATION_PASSWORD).getConnection()) {
                lockFixtureGroup(gate, fixture);
                first = executor.submit(() -> { barrier.await(); return activate(fixture, "0"); });
                second = executor.submit(() -> { barrier.await(); return activate(fixture, "0"); });
                awaitGroupLockWaiters(2);
                assertNoIssuance(fixture);
                gate.commit();
            }
            var a = first.get(30, java.util.concurrent.TimeUnit.SECONDS);
            var b = second.get(30, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(a.getStatusCode().value()).isEqualTo(200);
            assertThat(b.getStatusCode().value()).isEqualTo(200);
            var x = json.readTree(a.getBody());
            var y = json.readTree(b.getBody());
            assertThat(List.of(x.get("replayed").asBoolean(), y.get("replayed").asBoolean())).containsExactlyInAnyOrder(false, true);
            original = x.get("replayed").asBoolean() ? y : x;
            var replay = (com.fasterxml.jackson.databind.node.ObjectNode) (x.get("replayed").asBoolean() ? x : y);
            replay.put("replayed", false);
            assertThat(replay).isEqualTo(original);
        }
        assertThat(original.size()).isEqualTo(6);
        assertThat(original.get("status").asText()).isEqualTo("ACTIVATED");
        assertThat(original.get("collectionId").asText()).isEqualTo(fixture.cycle());
        assertThat(original.get("draftVersion").asText()).isEqualTo("0");
        assertThat(original.get("issuedObligationCount").asInt()).isEqualTo(10);
        var rows = issuance(fixture);
        assertThat(rows).hasSize(10);
        assertThat(rows.stream().map(row -> row.get("id")).distinct()).hasSize(10);
        assertThat(rows.stream().map(row -> row.get("link_id")).distinct()).hasSize(10);
        for (int i = 0; i < 10; i++) {
            assertThat(rows.get(i).get("participant_id").toString()).isEqualTo(fixture.participants().get(i));
            assertThat(rows.get(i).get("participant_name_at_issue")).isEqualTo("Member " + i);
            assertThat(rows.get(i).get("amount_paise")).isEqualTo(9007199254740993L);
            assertThat(rows.get(i).get("due_date").toString()).isEqualTo("2020-12-15");
        }
        assertThat(jdbc.queryForObject("""
                select count(*) from payment_link where collector_id=? and previous_link_id is null and revoked_at is null
                  and octet_length(token_digest)=32 and token_ciphertext is not null and encryption_key_id is not null
                """, Long.class, fixture.owner())).isEqualTo(10);
        var edit = Map.of("expectedDraftVersion", "0", "title", "Changed", "amountPaise", "1", "dueDate", "2020-12-16",
                "participantIds", List.of(fixture.participants().get(0)));
        problem(authHttp(fixture.path() + "/draft", put, fixture.session(), edit, origin()), 409, "COLLECTION_ACTIVATED");
        problem(authHttp(fixture.path() + "/preview", get, fixture.session(), null, null), 409, "COLLECTION_ACTIVATED");
        String removed = fixture.participants().get(0), renamed = fixture.participants().get(1);
        assertThat(authHttp("/api/v1/participants/" + renamed, put, fixture.session(), json.createObjectNode().put("name", "Updated name").putNull("contactEmail").putNull("contactPhone"), origin()).getStatusCode().value()).isEqualTo(200);
        assertThat(authHttp("/api/v1/groups/" + fixture.group() + "/members/" + removed, delete, fixture.session(), null, origin()).getStatusCode().value()).isEqualTo(204);
        var replay = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(activate(fixture, "999").getBody());
        assertThat(replay.get("replayed").asBoolean()).isTrue();
        replay.put("replayed", false);
        assertThat(replay).isEqualTo(original);
        assertThat(issuance(fixture)).isEqualTo(rows);
        var next = authHttp("/api/v1/collections", post, fixture.session(), Map.of("groupId", fixture.group(), "title", "Following cycle",
                "amountPaise", "123", "dueDate", "2027-01-15"), origin());
        assertThat(next.getStatusCode().value()).isEqualTo(201);
        var following = new ActivationFixture(fixture.session(), fixture.owner(), fixture.group(), fixture.participants(), json.readTree(next.getBody()).get("id").asText());
        assertThat(activate(following, "0").getStatusCode().value()).isEqualTo(200);
        var followingRows = issuance(following);
        assertThat(followingRows).hasSize(9);
        assertThat(followingRows.getFirst().get("participant_name_at_issue")).isEqualTo("Updated name");
        assertThat(followingRows.getFirst().get("amount_paise")).isEqualTo(123L);
        assertThat(issuance(fixture)).isEqualTo(rows);
    }

    @Test
    void db007ActivationValidationAndMembershipRace() throws Exception {
        var fixture = activationFixture(2);
        var other = participantCollector();
        var post = org.springframework.http.HttpMethod.POST;
        var put = org.springframework.http.HttpMethod.PUT;
        var request = Map.of("reviewedDraftVersion", "0");
        problem(authHttp(fixture.activation(), post, null, request, origin()), 401, "AUTHENTICATION_REQUIRED");
        problem(authHttp(fixture.activation(), post, new BrowserSession(fixture.session().cookie(), null), request, origin()), 403, "CSRF_INVALID");
        problem(authHttp(fixture.activation(), post, other, request, origin()), 404, "RESOURCE_NOT_FOUND");
        problem(authHttp(fixture.activation(), post, fixture.session(), Map.of("reviewedDraftVersion", 0), origin()), 400, "MALFORMED_REQUEST");
        problem(authHttp(fixture.activation(), post, fixture.session(), Map.of(), origin()), 422, "VALIDATION_FAILED");
        problem(activate(fixture, "01"), 422, "VALIDATION_FAILED");
        problem(activate(fixture, "1"), 409, "STALE_DRAFT_VERSION");
        assertNoIssuance(fixture);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Future<org.springframework.http.ResponseEntity<String>> waiting;
            try (var connection = source(postgres.getDatabaseName(), MIGRATION, MIGRATION_PASSWORD).getConnection()) {
                lockFixtureGroup(connection, fixture);
                waiting = executor.submit(() -> activate(fixture, "0"));
                awaitGroupLockWaiters(1);
                try (var remove = connection.prepareStatement("delete from group_membership where collector_id=? and group_id=? and participant_id=?")) {
                    remove.setLong(1, fixture.owner());
                    remove.setLong(2, Long.parseLong(fixture.group()));
                    remove.setLong(3, Long.parseLong(fixture.participants().getFirst()));
                    assertThat(remove.executeUpdate()).isEqualTo(1);
                }
                connection.commit();
            }
            problem(waiting.get(30, java.util.concurrent.TimeUnit.SECONDS), 409, "ROSTER_CHANGED");
        }
        assertNoIssuance(fixture);
        var empty = Map.of("expectedDraftVersion", "0", "title", "Empty", "amountPaise", "100", "dueDate", "2020-01-01", "participantIds", List.of());
        assertThat(authHttp(fixture.path() + "/draft", put, fixture.session(), empty, origin()).getStatusCode().value()).isEqualTo(200);
        problem(activate(fixture, "0"), 409, "STALE_DRAFT_VERSION");
        problem(activate(fixture, "1"), 422, "EMPTY_PARTICIPANT_SELECTION");
        assertNoIssuance(fixture);
    }

    @Test
    void db004ActivationRollsBackPartialObligationsAndLinksAndRetriesTransientFailure() throws Exception {
        var fixture = activationFixture(3);
        var migration = migrationJdbc(postgres.getDatabaseName());
        // Test-only triggers interrupt the second write in each owning module. The runtime role performs the real command.
        for (String table : List.of("payment_obligation", "payment_link")) {
            migration.execute("""
                    create function imp009_fail() returns trigger language plpgsql as $fixture$
                    begin
                      if (select count(*) from %s where collector_id=new.collector_id) > 0 then
                        raise exception 'Fictional issuance interruption' using errcode='23514';
                      end if;
                      return new;
                    end $fixture$
                    """.formatted(table));
            try {
                migration.execute("create trigger imp009_fail before insert on " + table
                        + " for each row when (new.collector_id=" + fixture.owner() + ") execute function imp009_fail()");
                var result = activate(fixture, "0");
                problem(result, table.equals("payment_link") ? 503 : 500, table.equals("payment_link") ? "TEMPORARY_FAILURE" : "INTERNAL_ERROR");
                assertNoIssuance(fixture);
            } finally {
                migration.execute("drop trigger if exists imp009_fail on " + table);
                migration.execute("drop function imp009_fail()");
            }
        }
        // Force a real conflict on the selected participant uniqueness constraint inside the command.
        migration.execute("""
                create function imp009_fail() returns trigger language plpgsql as $fixture$
                begin
                  if pg_trigger_depth()=1 and exists(select 1 from payment_obligation where collector_id=new.collector_id) then
                    insert into payment_obligation(collector_id, cycle_id, participant_id, participant_name_at_issue, issued_at)
                    values (new.collector_id, new.cycle_id, new.participant_id, new.participant_name_at_issue, new.issued_at);
                  end if;
                  return new;
                end $fixture$
                """);
        try {
            migration.execute("create trigger imp009_fail before insert on payment_obligation for each row when (new.collector_id="
                    + fixture.owner() + ") execute function imp009_fail()");
            problem(activate(fixture, "0"), 503, "TEMPORARY_FAILURE");
            assertNoIssuance(fixture);
        } finally {
            migration.execute("drop trigger if exists imp009_fail on payment_obligation");
            migration.execute("drop function imp009_fail()");
        }

        // The nontransactional sequence makes a single serialization failure occur after a link was written.
        migration.execute("create sequence imp009_failure_sequence");
        migration.execute("grant usage on sequence imp009_failure_sequence to test_runtime");
        migration.execute("""
                create function imp009_fail() returns trigger language plpgsql as $fixture$
                begin
                  if nextval('imp009_failure_sequence') = 2 then
                    raise exception 'Fictional serialization failure' using errcode='40001';
                  end if;
                  return new;
                end $fixture$
                """);
        try {
            migration.execute("create trigger imp009_fail before insert on payment_link for each row when (new.collector_id="
                    + fixture.owner() + ") execute function imp009_fail()");
            assertThat(activate(fixture, "0").getStatusCode().value()).isEqualTo(200);
            assertThat(migration.queryForObject("select last_value from imp009_failure_sequence", Long.class)).isEqualTo(5);
            assertThat(issuance(fixture)).hasSize(3);
            assertThat(jdbc.queryForObject("select count(*) from payment_obligation where collector_id=?", Long.class, fixture.owner())).isEqualTo(3);
            assertThat(jdbc.queryForObject("select count(*) from payment_link where collector_id=?", Long.class, fixture.owner())).isEqualTo(3);
        } finally {
            migration.execute("drop trigger if exists imp009_fail on payment_link");
            migration.execute("drop function imp009_fail()");
            migration.execute("drop sequence imp009_failure_sequence");
        }
    }

    @Test
    void collectionDraftContractsAndExactProjection() throws Exception {
        var get = org.springframework.http.HttpMethod.GET;
        var post = org.springframework.http.HttpMethod.POST;
        var put = org.springframework.http.HttpMethod.PUT;
        var delete = org.springframework.http.HttpMethod.DELETE;
        String path = "/api/v1/collections";
        var owner = participantCollector();
        var other = participantCollector();
        var noCsrf = new BrowserSession(owner.cookie(), null);
        String group = json.readTree(authHttp("/api/v1/groups", post, owner, Map.of("name", "Collection roster"), origin()).getBody()).get("id").asText();
        String foreignGroup = json.readTree(authHttp("/api/v1/groups", post, other, Map.of("name", "Foreign roster"), origin()).getBody()).get("id").asText();
        String participants = "/api/v1/participants";
        String a = json.readTree(authHttp(participants, post, owner, Map.of("name", "First"), origin()).getBody()).get("id").asText();
        String b = json.readTree(authHttp(participants, post, owner, Map.of("name", "Second"), origin()).getBody()).get("id").asText();
        String c = json.readTree(authHttp(participants, post, owner, Map.of("name", "New"), origin()).getBody()).get("id").asText();
        String foreign = json.readTree(authHttp(participants, post, other, Map.of("name", "Foreign"), origin()).getBody()).get("id").asText();
        String members = "/api/v1/groups/" + group + "/members/";
        for (String id : List.of(a, b)) assertThat(authHttp(members + id, put, owner, null, origin()).getStatusCode().value()).isEqualTo(201);
        var input = new java.util.HashMap<String, Object>(Map.of("groupId", group, "title", "First cycle",
                "amountPaise", Long.toString(Long.MAX_VALUE), "dueDate", "2020-02-29"));
        problem(authHttp(path, get, null, null, null), 401, "AUTHENTICATION_REQUIRED");
        problem(authHttp(path, post, noCsrf, input, origin()), 403, "CSRF_INVALID");
        var invalid = new java.util.HashMap<>(input);
        invalid.put("groupId", foreignGroup);
        problem(authHttp(path, post, owner, invalid, origin()), 404, "RESOURCE_NOT_FOUND");
        invalid = new java.util.HashMap<>(input);
        for (Object amount : List.of("01", "0", "1.2", "9223372036854775808", 100)) {
            invalid.put("amountPaise", amount);
            problem(authHttp(path, post, owner, invalid, origin()), amount instanceof Number ? 400 : 422,
                    amount instanceof Number ? "MALFORMED_REQUEST" : "VALIDATION_FAILED");
        }
        invalid = new java.util.HashMap<>(input);
        invalid.put("participantIds", List.of(a, a));
        problem(authHttp(path, post, owner, invalid, origin()), 422, "INVALID_PARTICIPANT_SELECTION");
        for (String id : List.of(c, foreign)) {
            invalid.put("participantIds", List.of(id));
            problem(authHttp(path, post, owner, invalid, origin()), 404, "RESOURCE_NOT_FOUND");
        }
        var created = authHttp(path, post, owner, input, origin());
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        var draft = json.readTree(created.getBody());
        String id = draft.get("id").asText();
        String detail = path + "/" + id;
        assertThat(created.getHeaders().getLocation().toString()).isEqualTo(detail);
        assertThat(draft.get("draftVersion").asText()).isEqualTo("0");
        assertThat(draft.get("projectedExpectedPaise").asText()).isEqualTo("18446744073709551614");
        assertThat(draft.get("selectedParticipantCount").asInt()).isEqualTo(2);
        assertThat(draft.get("totals").isNull()).isTrue();
        assertThat(draft.get("activatedAt").isNull()).isTrue();
        assertThat(json.readTree(authHttp(detail, get, owner, null, null).getBody())).isEqualTo(draft);
        var first = json.readTree(authHttp(detail + "/preview", get, owner, null, null).getBody());
        assertThat(first.get("canActivate").asBoolean()).isTrue();
        assertThat(first.get("projectedExpectedPaise").asText()).isEqualTo("18446744073709551614");
        assertThat(first.get("participants").get(0).size()).isEqualTo(3);
        assertThat(authHttp(members + a, delete, owner, null, origin()).getStatusCode().value()).isEqualTo(204);
        assertThat(authHttp(members + c, put, owner, null, origin()).getStatusCode().value()).isEqualTo(201);
        var changed = json.readTree(authHttp(detail + "/preview", get, owner, null, null).getBody());
        assertThat(changed.get("canActivate").asBoolean()).isFalse();
        assertThat(changed.get("participantCount").asInt()).isEqualTo(2);
        assertThat(changed.get("participants").get(0).get("id").asText()).isEqualTo(a);
        assertThat(changed.get("participants").get(0).get("currentGroupMember").asBoolean()).isFalse();
        assertThat(changed.get("validationIssues").get(0).get("code").asText()).isEqualTo("ROSTER_CHANGED");
        assertThat(changed.get("draftVersion").asText()).isEqualTo("0");
        var repeat = authHttp(path, post, owner, input, origin());
        assertThat(repeat.getStatusCode().value()).isEqualTo(201);
        var repeatDraft = json.readTree(repeat.getBody());
        assertThat(repeatDraft.get("id").asText()).isNotEqualTo(id);
        var repeatPreview = json.readTree(authHttp(path + "/" + repeatDraft.get("id").asText() + "/preview", get, owner, null, null).getBody());
        assertThat(repeatPreview.get("participants").get(1).get("id").asText()).isEqualTo(c);
        input.put("participantIds", List.of(c));
        var subset = authHttp(path, post, owner, input, origin());
        assertThat(subset.getStatusCode().value()).isEqualTo(201);
        assertThat(json.readTree(subset.getBody()).get("selectedParticipantCount").asInt()).isEqualTo(1);
        var update = new java.util.HashMap<String, Object>(Map.of("expectedDraftVersion", "0", "title", "Edited",
                "amountPaise", "9007199254740993", "dueDate", "2020-01-01", "participantIds", List.of(b)));
        problem(authHttp(detail, get, other, null, null), 404, "RESOURCE_NOT_FOUND");
        problem(authHttp(detail + "/preview", get, other, null, null), 404, "RESOURCE_NOT_FOUND");
        problem(authHttp(detail + "/draft", put, other, update, origin()), 404, "RESOURCE_NOT_FOUND");
        problem(authHttp(detail + "/draft", put, noCsrf, update, origin()), 403, "CSRF_INVALID");
        var edited = authHttp(detail + "/draft", put, owner, update, origin());
        assertThat(edited.getStatusCode().value()).isEqualTo(200);
        assertThat(json.readTree(edited.getBody()).get("draftVersion").asText()).isEqualTo("1");
        assertThat(json.readTree(edited.getBody()).get("projectedExpectedPaise").asText()).isEqualTo("9007199254740993");
        problem(authHttp(detail + "/draft", put, owner, update, origin()), 409, "STALE_DRAFT_VERSION");
        update.put("expectedDraftVersion", "1");
        update.put("participantIds", List.of());
        assertThat(authHttp(detail + "/draft", put, owner, update, origin()).getStatusCode().value()).isEqualTo(200);
        var empty = json.readTree(authHttp(detail + "/preview", get, owner, null, null).getBody());
        assertThat(empty.get("participantCount").asInt()).isZero();
        assertThat(empty.get("projectedExpectedPaise").asText()).isEqualTo("0");
        assertThat(empty.get("canActivate").asBoolean()).isFalse();
        assertThat(empty.get("validationIssues").get(0).get("code").asText()).isEqualTo("EMPTY_PARTICIPANT_SELECTION");
        assertThat(json.readTree(authHttp(path + "?status=DRAFT", get, owner, null, null).getBody()).get("totalItems").asText()).isEqualTo("3");
        assertThat(json.readTree(authHttp(path, get, other, null, null).getBody()).get("totalItems").asText()).isEqualTo("0");
        assertThat(jdbc.queryForObject("select count(*) from cycle_selection where cycle_id=?", Long.class, Long.parseLong(id))).isZero();
        long collector = Long.parseLong(json.readTree(authHttp("me", get, owner, null, null).getBody()).get("id").asText());
        assertThat(jdbc.queryForObject("select count(*) from payment_obligation where collector_id=?", Long.class, collector)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from payment_link where collector_id=?", Long.class, collector)).isZero();

        // Two concurrent edits of version 2 must serialize on the group/cycle locks.
        update.put("expectedDraftVersion", "2");
        update.put("participantIds", List.of(b));
        var gate = new java.util.concurrent.CyclicBarrier(2);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var firstEdit = executor.submit(() -> { gate.await(); return authHttp(detail + "/draft", put, owner, update, origin()); });
            var secondEdit = executor.submit(() -> { gate.await(); return authHttp(detail + "/draft", put, owner, update, origin()); });
            var firstResult = firstEdit.get(30, java.util.concurrent.TimeUnit.SECONDS);
            var secondResult = secondEdit.get(30, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(List.of(firstResult.getStatusCode().value(), secondResult.getStatusCode().value())).containsExactlyInAnyOrder(200, 409);
            problem(firstResult.getStatusCode().value() == 409 ? firstResult : secondResult, 409, "STALE_DRAFT_VERSION");
        }
        assertThat(json.readTree(authHttp(detail + "/preview", get, owner, null, null).getBody()).get("draftVersion").asText()).isEqualTo("3");

        // Use the migration role to create a fictional ID above JavaScript's safe integer range.
        long large = 9007199254740993L;
        migrationJdbc(postgres.getDatabaseName()).update(
                "insert into participant(id,collector_id,name) overriding system value values (?,?,'Large ID fixture')", large, collector);
        assertThat(authHttp(members + large, put, owner, null, origin()).getStatusCode().value()).isEqualTo(201);
        input.put("participantIds", List.of(Long.toString(large)));
        var largeDraft = authHttp(path, post, owner, input, origin());
        assertThat(largeDraft.getStatusCode().value()).isEqualTo(201);
        String largeCycle = json.readTree(largeDraft.getBody()).get("id").asText();
        var largePreview = json.readTree(authHttp(path + "/" + largeCycle + "/preview", get, owner, null, null).getBody());
        assertThat(largePreview.get("participants").get(0).get("id").asText()).isEqualTo(Long.toString(large));
        jdbc.update("""
                with generated as (
                    insert into participant(collector_id, name)
                    select ?, 'Bounded roster fixture' from generate_series(1, 498) returning id
                )
                insert into group_membership(collector_id, group_id, participant_id)
                select ?, ?, id from generated
                """, collector, collector, Long.parseLong(group));
        input.remove("participantIds");
        problem(authHttp(path, post, owner, input, origin()), 422, "INVALID_PARTICIPANT_SELECTION");
        input.put("participantIds", List.of(b));
        assertThat(authHttp(path, post, owner, input, origin()).getStatusCode().value()).isEqualTo(201);

        // A membership removal committing while an edit waits for the group lock
        // must be seen by the edit's fresh READ COMMITTED validation.
        update.put("expectedDraftVersion", "3");
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Future<org.springframework.http.ResponseEntity<String>> waitingEdit;
            try (var connection = source(postgres.getDatabaseName(), MIGRATION, MIGRATION_PASSWORD).getConnection()) {
                connection.setAutoCommit(false);
                try (var lock = connection.prepareStatement("select id from participant_group where id=? for update")) {
                    lock.setLong(1, Long.parseLong(group));
                    lock.executeQuery().close();
                }
                waitingEdit = executor.submit(() -> authHttp(detail + "/draft", put, owner, update, origin()));
                long deadline = System.nanoTime() + java.time.Duration.ofSeconds(10).toNanos();
                int waiting = 0;
                while (waiting == 0 && System.nanoTime() < deadline) {
                    waiting = jdbc.queryForObject("""
                            select count(*) from pg_stat_activity where usename = 'test_runtime'
                            and wait_event_type = 'Lock' and query like '%participant_group%' and query like '%for%update%'
                            """, Integer.class);
                    if (waiting == 0) Thread.sleep(20);
                }
                assertThat(waiting).isPositive();
                try (var remove = connection.prepareStatement(
                        "delete from group_membership where collector_id=? and group_id=? and participant_id=?")) {
                    remove.setLong(1, collector);
                    remove.setLong(2, Long.parseLong(group));
                    remove.setLong(3, Long.parseLong(b));
                    assertThat(remove.executeUpdate()).isEqualTo(1);
                }
                connection.commit();
            }
            problem(waitingEdit.get(30, java.util.concurrent.TimeUnit.SECONDS), 404, "RESOURCE_NOT_FOUND");
        }
        var unchanged = json.readTree(authHttp(detail + "/preview", get, owner, null, null).getBody());
        assertThat(unchanged.get("draftVersion").asText()).isEqualTo("3");
        assertThat(unchanged.get("participants").get(0).get("currentGroupMember").asBoolean()).isFalse();
    }

    @Test
    void concurrentRegistrationAndSessionLifecycleThroughRealHttp() throws Exception {
        var post = org.springframework.http.HttpMethod.POST;
        var get = org.springframework.http.HttpMethod.GET;
        String email = "identity-" + UUID.randomUUID() + "@example.test";
        String password = " a fictional " + UUID.randomUUID() + " é ";
        var first = bootstrap(null);
        var second = bootstrap(null);
        var barrier = new java.util.concurrent.CyclicBarrier(2);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Future<org.springframework.http.ResponseEntity<String>> a;
            java.util.concurrent.Future<org.springframework.http.ResponseEntity<String>> b;
            // Block both INSERT statements at PostgreSQL before releasing them to compete on uniqueness.
            try (var gate = source(postgres.getDatabaseName(), MIGRATION, MIGRATION_PASSWORD).getConnection()) {
                gate.setAutoCommit(false);
                try (var statement = gate.createStatement()) { statement.execute("LOCK TABLE collector IN SHARE MODE"); }
                a = executor.submit(() -> { barrier.await(); return authHttp("register", post, first,
                        Map.of("email", email.toUpperCase(java.util.Locale.ROOT), "displayName", "Fictional A", "password", password), origin()); });
                b = executor.submit(() -> { barrier.await(); return authHttp("register", post, second,
                        Map.of("email", "  " + email + " ", "displayName", "Fictional B", "password", password), origin()); });
                long deadline = System.nanoTime() + java.time.Duration.ofSeconds(10).toNanos();
                int waiting = 0;
                while (waiting < 2 && System.nanoTime() < deadline) {
                    waiting = jdbc.queryForObject("select count(*) from pg_locks where relation='collector'::regclass and mode='RowExclusiveLock' and not granted", Integer.class);
                    if (waiting < 2) Thread.sleep(20);
                }
                assertThat(waiting).isEqualTo(2);
                gate.commit();
            }
            var responses = List.of(a.get(30, java.util.concurrent.TimeUnit.SECONDS), b.get(30, java.util.concurrent.TimeUnit.SECONDS));
            assertThat(responses.stream().map(response -> response.getStatusCode().value()).toList()).containsExactlyInAnyOrder(201, 409);
            problem(responses.stream().filter(response -> response.getStatusCode().value() == 409).findFirst().orElseThrow(), 409, "EMAIL_ALREADY_REGISTERED");
            var created = json.readTree(responses.stream().filter(response -> response.getStatusCode().value() == 201).findFirst().orElseThrow().getBody());
            assertThat(created.size()).isEqualTo(3);
            assertThat(created.get("id").asText()).matches("[1-9][0-9]*");
            assertThat(created.get("email").asText()).isEqualTo(email);
        }
        assertThat(jdbc.queryForObject("select count(*) from collector where email=?", Integer.class, email)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select password_hash like '{argon2id-v1}$argon2id$%' from collector where email=?", Boolean.class, email)).isTrue();
        problem(authHttp("me", get, first, null, null), 401, "AUTHENTICATION_REQUIRED");
        problem(authHttp("sign-out", post, first, null, origin()), 401, "AUTHENTICATION_REQUIRED");
        problem(authHttp("sign-in", post, new BrowserSession(first.cookie(), null), Map.of("email", email, "password", password), origin()), 403, "CSRF_INVALID");
        problem(authHttp("sign-in", post, first, Map.of("email", email, "password", password), "https://foreign.example"), 403, "FORBIDDEN");
        problem(authHttp("sign-in", post, first, Map.of("email", email, "password", "wrong"), origin()), 401, "INVALID_CREDENTIALS");
        problem(authHttp("sign-in", post, first, Map.of("email", "unknown-" + UUID.randomUUID() + "@example.test", "password", "wrong"), origin()), 401, "INVALID_CREDENTIALS");
        var signedIn = authHttp("sign-in", post, first, Map.of("email", email, "password", java.text.Normalizer.normalize(password, java.text.Normalizer.Form.NFD)), origin());
        assertThat(signedIn.getStatusCode().value()).isEqualTo(200);
        String rotated = signedIn.getHeaders().getFirst("Set-Cookie").split(";", 2)[0];
        assertThat(!rotated.equals(first.cookie())).isTrue();
        problem(authHttp("me", get, first, null, null), 401, "AUTHENTICATION_REQUIRED");
        var active = new BrowserSession(rotated, first.csrf());
        assertThat(authHttp("me", get, active, null, null).getStatusCode().value()).isEqualTo(200);
        problem(authHttp("sign-out", post, active, null, origin()), 403, "CSRF_INVALID");
        active = bootstrap(rotated);
        var logout = authHttp("sign-out", post, active, null, origin());
        assertThat(logout.getStatusCode().value()).isEqualTo(204);
        assertThat(logout.getHeaders().getFirst("Set-Cookie").contains("Max-Age=0")).isTrue();
        problem(authHttp("me", get, active, null, null), 401, "AUTHENTICATION_REQUIRED");
        var fresh = bootstrap(null);
        var reauthenticated = authHttp("sign-in", post, fresh, Map.of("email", email, "password", password), origin());
        assertThat(reauthenticated.getStatusCode().value()).isEqualTo(200);
        String cookie = reauthenticated.getHeaders().getFirst("Set-Cookie").split(";", 2)[0];
        // Shorten only this actual Tomcat session after verifying the configured 30-minute timeout.
        var server = (org.springframework.boot.web.embedded.tomcat.TomcatWebServer) serverContext.getWebServer();
        var servletContext = (org.apache.catalina.Context) server.getTomcat().getHost().findChild("");
        var idle = servletContext.getManager().findSession(cookie.substring(cookie.indexOf('=') + 1));
        assertThat(idle.getMaxInactiveInterval()).isEqualTo(1800);
        idle.setMaxInactiveInterval(1);
        Thread.sleep(1200);
        problem(authHttp("me", get, new BrowserSession(cookie, null), null, null), 401, "AUTHENTICATION_REQUIRED");
    }

    @Test
    void loginThrottlingIsCanonicalAndForwardedIpCannotBypassBudget() throws Exception {
        var post = org.springframework.http.HttpMethod.POST;
        String email = "rate-" + UUID.randomUUID() + "@example.test";
        var session = bootstrap(null);
        for (int i = 0; i < 5; i++) {
            problem(authHttp("sign-in", post, session,
                    Map.of("email", i % 2 == 0 ? email : email.toUpperCase(java.util.Locale.ROOT), "password", "invalid"), origin()),
                    401, "INVALID_CREDENTIALS");
        }
        var throttled = authHttp("sign-in", post, session, Map.of("email", email, "password", "invalid"), origin());
        problem(throttled, 429, "RATE_LIMIT_EXCEEDED");
        assertThat(Long.parseLong(throttled.getHeaders().getFirst("Retry-After"))).isBetween(1L, 900L);
        // Isolated IP fixture; exhaust the configured integration-test registration budget.
        // Arbitrary forwarded headers must not create new buckets.
        int registrationBudget = serverContext.getEnvironment().getRequiredProperty("anvaya.security.register-ip-limit", Integer.class);
        for (int i = 0; i < registrationBudget; i++) {
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(AUTH + "register")
                    .with(request -> { request.setRemoteAddr("192.0.2.41"); return request; })
                    .header("Origin", "http://localhost").header("X-Forwarded-For", "198.51.100." + i))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        }
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(AUTH + "register")
                .with(request -> { request.setRemoteAddr("192.0.2.41"); return request; })
                .header("Origin", "http://localhost").header("X-Forwarded-For", "203.0.113.1"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isTooManyRequests())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().exists("Retry-After"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code").value("RATE_LIMIT_EXCEEDED"));
    }

    @Test
    void validationAndAbsoluteExpiryWithRealPersistence() throws Exception {
        var post = org.springframework.http.HttpMethod.POST;
        var session = bootstrap(null);
        var email = "expiry-" + UUID.randomUUID() + "@example.test";
        String password = "Fictional " + UUID.randomUUID();
        problem(authHttp("register", post, session, Map.of("email", "a..b@example.test", "password", password, "displayName", "Name"), origin()), 422, "VALIDATION_FAILED");
        problem(authHttp("register", post, session, Map.of("email", email, "password", "passwordpassword", "displayName", "Name"), origin()), 422, "PASSWORD_POLICY_VIOLATION");
        problem(authHttp("register", post, session, Map.of("email", 7, "password", password, "displayName", "Name"), origin()), 400, "MALFORMED_REQUEST");
        assertThat(authHttp("register", post, session, Map.of("email", email, "password", password, "displayName", "Name"), origin()).getStatusCode().value()).isEqualTo(201);
        var csrf = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(AUTH + "csrf"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andReturn();
        var mockSession = (org.springframework.mock.web.MockHttpSession) csrf.getRequest().getSession(false);
        var token = json.readTree(csrf.getResponse().getContentAsString()).get("token").asText();
        var result = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(AUTH + "sign-in")
                .session(mockSession).header("Origin", "http://localhost").header("X-CSRF-TOKEN", token)
                .contentType("application/json").content(json.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andReturn();
        var authenticated = (org.springframework.mock.web.MockHttpSession) result.getRequest().getSession(false);
        String otherEmail = "other-" + UUID.randomUUID() + "@example.test";
        var other = bootstrap(null);
        assertThat(authHttp("register", post, other, Map.of("email", otherEmail, "password", password, "displayName", "Other"), origin()).getStatusCode().value()).isEqualTo(201);
        var otherLogin = authHttp("sign-in", post, other, Map.of("email", otherEmail, "password", password), origin());
        assertThat(otherLogin.getStatusCode().value()).isEqualTo(200);
        var otherCookie = otherLogin.getHeaders().getFirst("Set-Cookie").split(";", 2)[0];
        var otherMe = authHttp("me", org.springframework.http.HttpMethod.GET, new BrowserSession(otherCookie, null), null, null);
        assertThat(json.readTree(otherMe.getBody()).get("email").asText()).isEqualTo(otherEmail);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(AUTH + "me").session(authenticated))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.email").value(email));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(AUTH + "me").session(authenticated).queryParam("collectorId", "1"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        authenticated.setAttribute(com.anvaya.security.AuthRequestFilter.AUTHENTICATED_AT, java.time.Instant.now().minusSeconds(43200));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(AUTH + "sign-out").session(authenticated).header("Origin", "http://localhost"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
        assertThat(authenticated.isInvalid()).isTrue();
    }

    @Test
    void freshMigrationAndRestrictedRuntimeContext() {
        assertThat(jdbc.queryForObject("select current_user", String.class)).isEqualTo(RUNTIME);
        assertThat(jdbc.queryForObject("show server_version_num", String.class)).isEqualTo("170012");
        assertSchema(migrationJdbc(postgres.getDatabaseName()));
        var response = rest.getForEntity("http://127.0.0.1:" + managementPort + "/actuator/health", String.class);
        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(response.getBody()).contains("\"status\":\"UP\"");
    }

    @Test
    void repeatMigrationPreservesHistoryAndReleasesLock() throws Exception {
        var migration = migrationJdbc(postgres.getDatabaseName());
        var before = history(migration);
        migrate(source(postgres.getDatabaseName(), MIGRATION, MIGRATION_PASSWORD), MASTER);
        assertThat(history(migration)).isEqualTo(before);
        assertSchema(migration);
    }

    @Test
    void upgradesRealMetadataOnlyBaselineAndReapplies() throws Exception {
        String database = "imp001_baseline";
        var admin = source(postgres.getDatabaseName(), postgres.getUsername(), postgres.getPassword());
        new JdbcTemplate(admin).execute("CREATE DATABASE " + database);
        var baseline = source(database, postgres.getUsername(), postgres.getPassword());
        migrate(baseline, "classpath:db/imp001-baseline.yaml");
        var baselineJdbc = new JdbcTemplate(baseline);
        assertThat(baselineJdbc.queryForList("select tablename from pg_tables where schemaname='public'", String.class))
                .containsExactlyInAnyOrder("databasechangelog", "databasechangeloglock");
        assertThat(history(baselineJdbc)).isEmpty();
        provision(database);
        var migration = source(database, MIGRATION, MIGRATION_PASSWORD);
        migrate(migration, MASTER);
        var upgraded = new JdbcTemplate(migration);
        assertSchema(upgraded);
        var before = history(upgraded);
        provision(database);
        migrate(migration, MASTER);
        assertThat(history(upgraded)).isEqualTo(before);
        assertThat(new JdbcTemplate(source(database, RUNTIME, RUNTIME_PASSWORD)).queryForObject("select count(*) from collector", Integer.class)).isZero();
    }

    private static List<Map<String, Object>> history(JdbcTemplate db) {
        return db.queryForList("select id, author, filename, dateexecuted, orderexecuted, md5sum from databasechangelog order by orderexecuted");
    }

    private static void assertSchema(JdbcTemplate db) {
        assertThat(db.queryForList("select tablename from pg_tables where schemaname='public'", String.class))
                .containsExactlyInAnyOrderElementsOf(java.util.stream.Stream.concat(DOMAIN.stream(), java.util.stream.Stream.of("databasechangelog", "databasechangeloglock")).toList());
        assertThat(history(db)).hasSize(11);
        assertThat(db.queryForObject("select locked from databasechangeloglock", Boolean.class)).isFalse();
        assertThat(db.queryForList("select distinct tableowner from pg_tables where schemaname='public'", String.class)).containsExactly(MIGRATION);
    }

    @Test
    void catalogHasApprovedColumnsAndIdentityTypes() {
        var migration = migrationJdbc(postgres.getDatabaseName());
        Map<String, String> columns = Map.ofEntries(
                Map.entry("collector", "id:i email:t display_name:t password_hash:t created_at:z updated_at:z"),
                Map.entry("participant", "id:i collector_id:b name:t contact_phone:t? contact_email:t? created_at:z updated_at:z"),
                Map.entry("participant_group", "id:i collector_id:b name:t created_at:z updated_at:z"),
                Map.entry("group_membership", "collector_id:b group_id:b participant_id:b joined_at:z"),
                Map.entry("collection_cycle", "id:i collector_id:b group_id:b title:t amount_paise:b due_date:d draft_version:b activated_at:z? created_at:z updated_at:z"),
                Map.entry("cycle_selection", "collector_id:b cycle_id:b participant_id:b selected_at:z"),
                Map.entry("payment_obligation", "id:i collector_id:b cycle_id:b participant_id:b participant_name_at_issue:t issued_at:z cancelled_at:z? cancelled_by:b? cancellation_reason:t?"),
                Map.entry("payment_link", "id:i collector_id:b obligation_id:b token_digest:x token_ciphertext:x? encryption_key_id:t? previous_link_id:b? issued_at:z revoked_at:z? revoked_by:b?"),
                Map.entry("payment_attempt", "id:i collector_id:b obligation_id:b initiating_link_id:b attempt_number:n status:t initiated_at:z deadline_at:z resolved_at:z? failure_reason:t?"),
                Map.entry("payment_record", "id:i collector_id:b obligation_id:b channel:t amount_paise:b attempt_id:b? simulated_reference:u? manual_request_id:u? external_upi_reference:t? payment_date:d? recorded_by:b? recorded_at:z reversed_at:z? reversed_by:b? reversal_reason:t?"),
                Map.entry("result_delivery", "id:i collector_id:b attempt_id:b result_id:u received_outcome:t classification:t disposition:t reason_code:t? received_at:z processed_at:z"),
                Map.entry("simulation_work", "id:i collector_id:b attempt_id:b result_id:u planned_outcome:t state:t available_at:z claim_token:u? lease_until:z? claim_count:n last_error_code:t? last_error_at:z? completed_at:z? exhausted_at:z? created_at:z updated_at:z"));
        columns.forEach((table, expected) -> assertThat(migration.queryForList("""
                select column_name || ':' || case when identity_generation='ALWAYS' then 'i'
                    when data_type='bigint' then 'b' when data_type='integer' then 'n'
                    when data_type='text' then 't' when data_type='timestamp with time zone' then 'z'
                    when data_type='date' then 'd' when data_type='uuid' then 'u' when data_type='bytea' then 'x'
                    else data_type end || case when is_nullable='YES' then '?' else '' end
                from information_schema.columns where table_schema='public' and table_name=? order by ordinal_position
                """, String.class, table)).as(table).containsExactly(expected.split(" ")));
        assertThat(migration.queryForList("select table_name || '.' || column_name from information_schema.columns where table_schema='public' and collation_name='C'", String.class))
                .containsExactlyInAnyOrder("collector.email", "payment_record.external_upi_reference");
        assertThat(migration.queryForList("select indexname from pg_indexes where schemaname='public' and indexdef like '% WHERE %'", String.class))
                .containsExactlyInAnyOrder("ix_cycle_activated_due", "ix_obligation_cancelled_by", "uq_current_link", "uq_initial_link", "uq_link_successor", "ix_link_revoked_by", "uq_pending_attempt", "ix_attempt_pending_deadline", "uq_active_payment", "uq_active_upi_reference", "uq_manual_request", "ix_payment_recorded_by", "ix_payment_reversed_by", "ix_work_ready", "ix_work_claimed");
        assertThat(migration.queryForList("select table_name || '.' || column_name from information_schema.columns where table_schema='public' and column_default='clock_timestamp()'", String.class))
                .containsExactlyInAnyOrder("collector.created_at", "collector.updated_at", "participant.created_at", "participant.updated_at",
                        "participant_group.created_at", "participant_group.updated_at", "group_membership.joined_at", "collection_cycle.created_at",
                        "collection_cycle.updated_at", "cycle_selection.selected_at", "simulation_work.created_at", "simulation_work.updated_at");
        assertThat(migration.queryForList("select indexname from pg_indexes where schemaname='public' and indexname like 'ix_%'", String.class))
                .containsExactlyInAnyOrder("ix_membership_participant", "ix_cycle_group", "ix_cycle_created", "ix_cycle_activated_due",
                        "ix_selection_participant", "ix_obligation_participant", "ix_obligation_cancelled_by", "ix_link_history", "ix_link_revoked_by",
                        "ix_attempt_pending_deadline", "ix_attempt_link", "ix_payment_history", "ix_payment_recorded_by", "ix_payment_reversed_by",
                        "ix_delivery_history", "ix_delivery_classification", "ix_delivery_result", "ix_work_ready", "ix_work_claimed");
        assertThat(migration.queryForObject("select count(*) from pg_trigger where tgname='trg_activated_cycle_immutable' and not tgisinternal", Integer.class)).isEqualTo(1);
    }
    // All integrity tests use independent transactions and roll back their fictional fixtures.
    private static final class Fixture implements AutoCloseable {
        final Connection connection;
        final JdbcTemplate db;
        final long owner, other, participant, foreignParticipant, group, foreignGroup, cycle, obligation, second, foreignObligation, link, foreignLink;

        Fixture(String user, String password) throws Exception {
            connection = source(postgres.getDatabaseName(), user, password).getConnection();
            connection.setAutoCommit(false);
            db = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            owner = collector();
            other = collector();
            participant = id("insert into participant(collector_id,name) values (?, 'Fixture participant') returning id", owner);
            foreignParticipant = id("insert into participant(collector_id,name) values (?, 'Other participant') returning id", other);
            group = id("insert into participant_group(collector_id,name) values (?, 'Fixture group') returning id", owner);
            foreignGroup = id("insert into participant_group(collector_id,name) values (?, 'Other group') returning id", other);
            cycle = cycle(owner, group);
            long secondParticipant = id("insert into participant(collector_id,name) values (?, 'Second participant') returning id", owner);
            obligation = obligation(owner, cycle, participant);
            second = obligation(owner, cycle, secondParticipant);
            foreignObligation = obligation(other, cycle(other, foreignGroup), foreignParticipant);
            link = link(owner, obligation, null);
            foreignLink = link(other, foreignObligation, null);
        }

        long id(String sql, Object... args) { return db.queryForObject(sql, Long.class, args); }
        long collector() {
            return id("insert into collector(email,display_name,password_hash) values (?, 'Fixture collector', 'fictional hash') returning id", UUID.randomUUID() + "@example.invalid");
        }
        long cycle(long owner, long group) {
            return id("insert into collection_cycle(collector_id,group_id,title,amount_paise,due_date) values (?,?,'Fixture cycle',100,date '2026-12-20') returning id", owner, group);
        }
        long obligation(long owner, long cycle, long participant) {
            db.update("insert into cycle_selection(collector_id,cycle_id,participant_id) values (?,?,?)", owner, cycle, participant);
            return id("insert into payment_obligation(collector_id,cycle_id,participant_id,participant_name_at_issue,issued_at) values (?,?,?,'Issued name',now()) returning id", owner, cycle, participant);
        }
        long link(long owner, long obligation, Long previous) {
            return id("insert into payment_link(collector_id,obligation_id,token_digest,token_ciphertext,encryption_key_id,previous_link_id,issued_at) values (?,?,sha256(uuid_send(gen_random_uuid())),decode('01','hex'),'fixture-key',?,now()) returning id", owner, obligation, previous);
        }
        long attempt(long owner, long obligation, long link, int number) {
            return id("insert into payment_attempt(collector_id,obligation_id,initiating_link_id,attempt_number,initiated_at,deadline_at) values (?,?,?,?,now(),now()+interval '5 minutes') returning id", owner, obligation, link, number);
        }
        long manual(long owner, long obligation, UUID request, String reference) {
            return id("insert into payment_record(collector_id,obligation_id,channel,amount_paise,manual_request_id,external_upi_reference,payment_date,recorded_by,recorded_at) values (?,?,'MANUAL_UPI',100,?,?,date '2026-12-20',?,now()) returning id", owner, obligation, request, reference, owner);
        }
        void reject(String state, String constraint, String sql, Object... args) throws Exception {
            var savepoint = connection.setSavepoint();
            try {
                var error = catchThrowableOfType(() -> db.update(sql, args), DataAccessException.class);
                assertThat(error).as(constraint).isNotNull();
                assertThat(error.getMostSpecificCause()).isInstanceOf(PSQLException.class);
                var pgError = (PSQLException) error.getMostSpecificCause();
                assertThat(pgError.getSQLState()).as(constraint).isEqualTo(state);
                if (constraint != null) assertThat(pgError.getServerErrorMessage().getConstraint()).isEqualTo(constraint);
            } finally {
                connection.rollback(savepoint);
                connection.releaseSavepoint(savepoint);
            }
        }
        @Override public void close() throws Exception {
            connection.rollback();
            connection.close();
        }
    }

    private Fixture fixture() throws Exception { return new Fixture(MIGRATION, MIGRATION_PASSWORD); }

    @Test
    void db001CanonicalIdentityUniquenessAndRequiredText() throws Exception {
        try (var f = fixture()) {
            f.reject("23505", "uq_collector_email", "insert into collector(email,display_name,password_hash) select email,'Duplicate','fictional hash' from collector where id=?", f.owner);
            f.reject("23514", "ck_collector_display_name", "update collector set display_name=chr(160) where id=?", f.owner);
            f.reject("23514", "ck_participant_phone", "update participant set contact_phone=chr(12288) where id=?", f.participant);
            f.reject("23514", "ck_group_name", "update participant_group set name=chr(9) where id=?", f.group);
            f.reject("23503", null, "delete from collector where id=?", f.owner);
        }
    }

    @Test
    void db002And032MembershipAndOwnerAssociations() throws Exception {
        try (var f = fixture()) {
            f.db.update("insert into group_membership(collector_id,group_id,participant_id) values (?,?,?)", f.owner, f.group, f.participant);
            f.reject("23505", "group_membership_pkey", "insert into group_membership(collector_id,group_id,participant_id) values (?,?,?)", f.owner, f.group, f.participant);
            long anotherGroup = f.id("insert into participant_group(collector_id,name) values (?,'Another') returning id", f.owner);
            f.db.update("insert into group_membership(collector_id,group_id,participant_id) values (?,?,?)", f.owner, anotherGroup, f.participant);
            f.reject("23503", "fk_membership_participant", "insert into group_membership(collector_id,group_id,participant_id) values (?,?,?)", f.owner, f.group, f.foreignParticipant);
            f.reject("23503", "fk_membership_group", "insert into group_membership(collector_id,group_id,participant_id) values (?,?,?)", f.owner, f.foreignGroup, f.participant);
            f.reject("23503", "fk_cycle_group", "update collection_cycle set group_id=? where id=?", f.foreignGroup, f.cycle);
            f.reject("23503", "fk_selection_participant", "insert into cycle_selection(collector_id,cycle_id,participant_id) values (?,?,?)", f.owner, f.cycle, f.foreignParticipant);
            f.reject("23503", "fk_obligation_selection", "update payment_obligation set participant_id=? where id=?", f.foreignParticipant, f.obligation);
            f.reject("23505", "uq_obligation_selection", "insert into payment_obligation(collector_id,cycle_id,participant_id,participant_name_at_issue,issued_at) values (?,?,?,'Duplicate',now())", f.owner, f.cycle, f.participant);
            f.reject("23503", "fk_link_obligation", "update payment_link set collector_id=? where id=?", f.other, f.link);
            f.reject("23503", "fk_attempt_link", "insert into payment_attempt(collector_id,obligation_id,initiating_link_id,attempt_number,initiated_at,deadline_at) values (?,?,?,1,now(),now()+interval '5 minutes')", f.owner, f.obligation, f.foreignLink);
            long foreignAttempt = f.attempt(f.other, f.foreignObligation, f.foreignLink, 1);
            f.reject("23503", "fk_payment_attempt", "insert into payment_record(collector_id,obligation_id,channel,amount_paise,attempt_id,simulated_reference,recorded_at) values (?,?,'SIMULATED',100,?,gen_random_uuid(),now())", f.owner, f.obligation, foreignAttempt);
            f.reject("23503", "fk_work_attempt", "insert into simulation_work(collector_id,attempt_id,result_id,planned_outcome,available_at) values (?,?,gen_random_uuid(),'SUCCESS',now())", f.owner, foreignAttempt);
            f.reject("23503", "fk_delivery_attempt", "insert into result_delivery(collector_id,attempt_id,result_id,received_outcome,classification,disposition,received_at,processed_at) values (?,?,gen_random_uuid(),'SUCCESS','FIRST','ACCEPTED_SUCCESS',now(),now())", f.owner, foreignAttempt);
        }
    }

    @Test
    void db005ActivatedTermsAndHistoricalAssociations() throws Exception {
        try (var f = fixture()) {
            f.db.update("update collection_cycle set amount_paise=200, draft_version=1 where id=?", f.cycle);
            f.db.update("update collection_cycle set activated_at=now() where id=?", f.cycle);
            for (String assignment : List.of("id=default", "title='Changed'", "amount_paise=201", "due_date=due_date+1", "draft_version=2", "created_at=created_at+interval '1 second'", "activated_at=null", "group_id=group_id+1", "collector_id=collector_id+1")) {
                f.reject("23514", "ck_activated_cycle_immutable", "update collection_cycle set " + assignment + " where id=?", f.cycle);
            }
            f.reject("23514", "ck_activated_cycle_immutable", "delete from collection_cycle where id=?", f.cycle);
            f.db.update("update collection_cycle set updated_at=now() where id=?", f.cycle);
            f.reject("23503", "fk_obligation_selection", "delete from cycle_selection where collector_id=? and cycle_id=? and participant_id=?", f.owner, f.cycle, f.participant);
            f.db.update("insert into group_membership(collector_id,group_id,participant_id) values (?,?,?)", f.owner, f.group, f.participant);
            f.db.update("delete from group_membership where collector_id=? and group_id=? and participant_id=?", f.owner, f.group, f.participant);
            f.db.update("update participant set name='Updated name' where id=?", f.participant);
            assertThat(f.db.queryForObject("select participant_name_at_issue from payment_obligation where id=?", String.class, f.obligation)).isEqualTo("Issued name");
        }
    }

    @Test
    void financialBoundsPendingAndResolutionShape() throws Exception {
        try (var f = fixture()) {
            f.reject("23514", "ck_cycle_amount", "update collection_cycle set amount_paise=0 where id=?", f.cycle);
            f.reject("23514", "ck_cycle_amount", "update collection_cycle set amount_paise=-1 where id=?", f.cycle);
            f.reject("22003", null, "update collection_cycle set amount_paise=9223372036854775808 where id=?", f.cycle);
            f.db.update("update collection_cycle set amount_paise=? where id=?", Long.MAX_VALUE, f.cycle);
            long anotherCycle = f.cycle(f.owner, f.group);
            f.db.update("update collection_cycle set amount_paise=? where id=?", Long.MAX_VALUE, anotherCycle);
            assertThat(f.db.queryForObject("select sum(amount_paise) from collection_cycle where id in (?,?)", java.math.BigDecimal.class, f.cycle, anotherCycle))
                    .isEqualByComparingTo(java.math.BigDecimal.valueOf(Long.MAX_VALUE).multiply(java.math.BigDecimal.valueOf(2)));
            long attempt = f.attempt(f.owner, f.obligation, f.link, 1);
            f.reject("23505", "uq_pending_attempt", "insert into payment_attempt(collector_id,obligation_id,initiating_link_id,attempt_number,initiated_at,deadline_at) values (?,?,?,2,now(),now()+interval '5 minutes')", f.owner, f.obligation, f.link);
            f.reject("23514", "ck_attempt_deadline", "update payment_attempt set deadline_at=deadline_at+interval '1 second' where id=?", attempt);
            f.reject("23514", "ck_attempt_resolution", "update payment_attempt set status='SUCCEEDED', resolved_at=deadline_at where id=?", attempt);
            f.reject("23514", "ck_attempt_resolution", "update payment_attempt set status='FAILED', resolved_at=initiated_at, failure_reason='TIMEOUT' where id=?", attempt);
            f.reject("23514", "ck_attempt_resolution", "update payment_attempt set status='FAILED', resolved_at=deadline_at, failure_reason='ALREADY_PAID' where id=?", attempt);
            f.db.update("update payment_attempt set status='FAILED', resolved_at=deadline_at, failure_reason='TIMEOUT' where id=?", attempt);
            f.attempt(f.owner, f.obligation, f.link, 2);
            f.reject("23514", "ck_obligation_cancellation", "update payment_obligation set cancelled_at=now() where id=?", f.obligation);
            f.reject("23514", "ck_obligation_cancellation", "update payment_obligation set cancelled_at=now(),cancelled_by=?,cancellation_reason='Correction' where id=?", f.other, f.obligation);
            f.reject("23514", "ck_obligation_cancellation", "update payment_obligation set cancelled_at=now(),cancelled_by=?,cancellation_reason=chr(160) where id=?", f.owner, f.obligation);
        }
    }

    @Test
    void db016To018And044ReferenceAndDurableRequestConstraints() throws Exception {
        try (var f = fixture()) {
            UUID request = UUID.randomUUID();
            long payment = f.manual(f.owner, f.obligation, request, "ABC");
            String insert = "insert into payment_record(collector_id,obligation_id,channel,amount_paise,manual_request_id,external_upi_reference,payment_date,recorded_by,recorded_at) values (?,?,'MANUAL_UPI',100,?,?,date '2026-12-20',?,now())";
            f.reject("23505", "uq_active_payment", insert, f.owner, f.obligation, UUID.randomUUID(), "other", f.owner);
            f.reject("23505", "uq_active_upi_reference", insert, f.owner, f.second, UUID.randomUUID(), "ABC", f.owner);
            for (int cp : new int[]{9,10,11,12,13,32,0x85,0xa0,0x1680,0x2000,0x2001,0x2002,0x2003,0x2004,0x2005,0x2006,0x2007,0x2008,0x2009,0x200a,0x2028,0x2029,0x202f,0x205f,0x3000}) {
                String ws = Character.toString(cp);
                for (String ref : List.of(ws + "ABC", "ABC" + ws, ws)) {
                    f.reject("23514", "ck_payment_reference", insert, f.owner, f.second, UUID.randomUUID(), ref, f.owner);
                }
            }
            f.reject("23514", "ck_payment_reference", insert, f.owner, f.second, UUID.randomUUID(), "", f.owner);
            f.manual(f.other, f.foreignObligation, request, "ABC");
            long caseDistinct = f.manual(f.owner, f.second, UUID.randomUUID(), "abc");
            f.reject("23514", "ck_payment_reversal", "update payment_record set reversed_at=now(),reversed_by=? where id=?", f.owner, payment);
            f.db.update("update payment_record set reversed_at=now(),reversed_by=?,reversal_reason='Correction' where id in (?,?)", f.owner, payment, caseDistinct);
            f.reject("23505", "uq_manual_request", insert, f.owner, f.second, request, "new", f.owner);
            assertThat(f.db.queryForObject("select external_upi_reference from payment_record where id=?", String.class, payment)).isEqualTo("ABC");
            f.manual(f.owner, f.second, UUID.randomUUID(), "ABC");
            f.manual(f.owner, f.obligation, UUID.randomUUID(), "\u200bA B\ufeff");
        }
    }

    @Test
    void db037SimulatedReferencesAreIndependentOfTimestamps() throws Exception {
        try (var f = fixture()) {
            long secondLink = f.link(f.owner, f.second, null);
            long firstAttempt = f.attempt(f.owner, f.obligation, f.link, 1);
            long secondAttempt = f.attempt(f.owner, f.second, secondLink, 1);
            UUID reference = UUID.randomUUID();
            String insert = "insert into payment_record(collector_id,obligation_id,channel,amount_paise,attempt_id,simulated_reference,recorded_at) values (?,?,'SIMULATED',100,?,?,now())";
            f.db.update(insert, f.owner, f.obligation, firstAttempt, reference);
            f.reject("23505", "uq_payment_simulated_reference", insert, f.owner, f.second, secondAttempt, reference);
            f.db.update(insert, f.owner, f.second, secondAttempt, UUID.randomUUID());
            assertThat(f.db.queryForObject("select count(distinct recorded_at) from payment_record where collector_id=?", Integer.class, f.owner)).isEqualTo(1);
            assertThat(f.db.queryForObject("select count(distinct simulated_reference) from payment_record where collector_id=?", Integer.class, f.owner)).isEqualTo(2);
        }
    }

    @Test
    void db038PaymentShapeAndRollback() throws Exception {
        try (var f = fixture()) {
            long attempt = f.attempt(f.owner, f.obligation, f.link, 1);
            long payment = f.id("insert into payment_record(collector_id,obligation_id,channel,amount_paise,attempt_id,simulated_reference,recorded_at) values (?,?,'SIMULATED',100,?,gen_random_uuid(),now()) returning id", f.owner, f.obligation, attempt);
            f.reject("23514", "ck_payment_amount", "update payment_record set amount_paise=-1 where id=?", payment);
            f.reject("23514", "ck_payment_amount", "update payment_record set amount_paise=0 where id=?", payment);
            f.reject("23514", "ck_payment_channel", "update payment_record set manual_request_id=gen_random_uuid() where id=?", payment);
            f.reject("23514", "ck_payment_reversal", "update payment_record set reversed_at=now(),reversed_by=?,reversal_reason='Correction' where id=?", f.owner, payment);
            // A failed transaction stays aborted until rolled back, including preceding successful writes.
            var point = f.connection.setSavepoint();
            f.db.update("update collection_cycle set amount_paise=200 where id=?", f.cycle);
            assertThat(catchThrowableOfType(() -> f.db.update("update collection_cycle set amount_paise=0 where id=?", f.cycle), DataAccessException.class)).isNotNull();
            try (var statement = f.connection.createStatement()) {
                var aborted = catchThrowableOfType(() -> statement.executeQuery("select 1"), java.sql.SQLException.class);
                assertThat(aborted.getSQLState()).isEqualTo("25P02");
            }
            f.connection.rollback(point);
            assertThat(f.db.queryForObject("select amount_paise from collection_cycle where id=?", Long.class, f.cycle)).isEqualTo(100L);
        }
    }

    @Test
    void db046CredentialRevocationAndLineage() throws Exception {
        try (var f = fixture()) {
            f.reject("23505", "uq_current_link", "insert into payment_link(collector_id,obligation_id,token_digest,token_ciphertext,encryption_key_id,previous_link_id,issued_at) values (?,?,sha256(uuid_send(gen_random_uuid())),decode('01','hex'),'fixture-key',?,now())", f.owner, f.obligation, f.link);
            f.reject("23505", "uq_initial_link", "insert into payment_link(collector_id,obligation_id,token_digest,issued_at,revoked_at,revoked_by) values (?,?,sha256(uuid_send(gen_random_uuid())),now(),now(),?)", f.owner, f.obligation, f.owner);
            f.reject("23514", "ck_link_digest", "update payment_link set token_digest=decode('01','hex') where id=?", f.link);
            f.reject("23514", "ck_link_revocation", "update payment_link set token_ciphertext=null where id=?", f.link);
            f.reject("23514", "ck_link_revocation", "update payment_link set revoked_at=now(),revoked_by=? where id=?", f.owner, f.link);
            f.reject("23514", "ck_link_previous", "update payment_link set previous_link_id=id where id=?", f.link);
            f.reject("23503", "fk_link_previous", "update payment_link set previous_link_id=? where id=?", f.foreignLink, f.link);
            var point = f.connection.setSavepoint();
            String revoke = "update payment_link set revoked_at=now(),revoked_by=?,token_ciphertext=null,encryption_key_id=null where id=?";
            f.db.update(revoke, f.owner, f.link);
            long successor = f.link(f.owner, f.obligation, f.link);
            f.reject("23505", "uq_link_successor", "insert into payment_link(collector_id,obligation_id,token_digest,previous_link_id,issued_at,revoked_at,revoked_by) values (?,?,sha256(uuid_send(gen_random_uuid())),?,now(),now(),?)", f.owner, f.obligation, f.link, f.owner);
            assertThat(f.db.queryForObject("select token_ciphertext is null and encryption_key_id is null and octet_length(token_digest)=32 from payment_link where id=?", Boolean.class, f.link)).isTrue();
            assertThat(f.db.queryForObject("select previous_link_id from payment_link where id=?", Long.class, successor)).isEqualTo(f.link);
            f.connection.rollback(point);
            assertThat(f.db.queryForObject("select revoked_at is null and token_ciphertext is not null from payment_link where id=?", Boolean.class, f.link)).isTrue();
        }
    }

    @Test
    void db045WorkAndDeliveryStructuralIntegrity() throws Exception {
        try (var f = fixture()) {
            long attempt = f.attempt(f.owner, f.obligation, f.link, 1);
            UUID result = UUID.randomUUID();
            long work = f.id("insert into simulation_work(collector_id,attempt_id,result_id,planned_outcome,available_at) values (?,?,?,'SUCCESS',now()) returning id", f.owner, attempt, result);
            f.reject("23505", "uq_work_attempt", "insert into simulation_work(collector_id,attempt_id,result_id,planned_outcome,available_at) values (?,?,gen_random_uuid(),'SUCCESS',now())", f.owner, attempt);
            long another = f.attempt(f.other, f.foreignObligation, f.foreignLink, 1);
            f.reject("23505", "uq_work_result", "insert into simulation_work(collector_id,attempt_id,result_id,planned_outcome,available_at) values (?,?,?,'SUCCESS',now())", f.other, another, result);
            f.reject("23514", "ck_work_claim", "update simulation_work set state='CLAIMED' where id=?", work);
            f.reject("23514", "ck_work_completed", "update simulation_work set state='COMPLETED' where id=?", work);
            f.reject("23514", "ck_work_exhausted", "update simulation_work set state='EXHAUSTED' where id=?", work);
            f.reject("23514", "ck_work_error", "update simulation_work set last_error_code='ERROR' where id=?", work);
            f.reject("23514", "ck_work_claim_count", "update simulation_work set claim_count=-1 where id=?", work);
            String delivery = "insert into result_delivery(collector_id,attempt_id,result_id,received_outcome,classification,disposition,reason_code,received_at,processed_at) values (?,?,?,?,?,?,?,now(),now())";
            f.db.update(delivery, f.owner, attempt, result, "SUCCESS", "FIRST", "REJECTED_PAID", "ALREADY_PAID");
            f.db.update(delivery, f.owner, attempt, result, "SUCCESS", "DUPLICATE", "PRESERVED_TERMINAL", null);
            f.db.update(delivery, f.owner, attempt, result, "FAILURE", "CONFLICTING", "PRESERVED_TERMINAL", null);
            f.db.update(delivery, f.owner, attempt, UUID.randomUUID(), "FAILURE", "CONFLICTING", "TIMED_OUT", "TIMEOUT");
            f.reject("23514", "ck_delivery_classification", delivery, f.owner, attempt, result, "SUCCESS", "DUPLICATE", "ACCEPTED_SUCCESS", null);
            f.reject("23514", "ck_delivery_reason", delivery, f.owner, attempt, result, "SUCCESS", "FIRST", "REJECTED_PAID", null);
            f.reject("23514", "ck_delivery_disposition", delivery, f.owner, attempt, result, "FAILURE", "FIRST", "ACCEPTED_SUCCESS", null);
            assertThat(f.db.queryForObject("select count(*) from result_delivery where attempt_id=?", Integer.class, attempt)).isEqualTo(4);
        }
    }

    @Test
    void runtimeCanPerformApprovedWritesButCannotAlterSchemaOrHistory() throws Exception {
        try (var f = new Fixture(RUNTIME, RUNTIME_PASSWORD)) {
            f.db.update("update participant set name='Edited' where id=?", f.participant);
            f.db.queryForObject("select id from payment_obligation where id=? for update", Long.class, f.obligation);
            long payment = f.manual(f.owner, f.obligation, UUID.randomUUID(), null);
            f.db.update("update payment_record set reversed_at=now(),reversed_by=?,reversal_reason='Correction' where id=?", f.owner, payment);
            f.reject("42501", null, "update payment_record set amount_paise=200 where id=?", payment);
            f.reject("42501", null, "delete from payment_record where id=?", payment);
            f.reject("42501", null, "update payment_link set previous_link_id=null where id=?", f.link);
            f.reject("42501", null, "delete from result_delivery");
            f.reject("42501", null, "update result_delivery set reason_code='changed'");
            f.reject("42501", null, "update databasechangeloglock set locked=true");
            f.reject("42501", null, "create table forbidden_table (id bigint)");
            f.reject("42501", null, "alter table collector add column forbidden_column text");
            f.reject("42501", null, "truncate payment_record");
        }
    }
}
