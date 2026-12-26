package dev.apna.financial;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import java.security.interfaces.RSAPublicKey;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.bean.override.convention.TestBean;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.*;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "spring.liquibase.change-log=classpath:db/changelog/db.changelog-master.sql",
    "spring.liquibase.contexts=local-demo"
})
class SubmissionTest {
    static final Path ROOT = Path.of("../..");
    static final ObjectMapper JSON = new ObjectMapper();
    static final String PASSWORD = UUID.randomUUID().toString();
    static final RSAKey SIGNER;
    static final String MEMBER;
    static final String OUTSIDER;
    static final String SERVICE = UUID.randomUUID().toString();
    static final GenericContainer<?> PG = new GenericContainer<>("postgres:17")
        .withEnv("POSTGRES_PASSWORD", PASSWORD)
        .withCopyFileToContainer(MountableFile.forHostPath(ROOT.resolve("infrastructure/postgres/init.sh")),
                                 "/docker-entrypoint-initdb.d/10-services.sh")
        .withExposedPorts(5432)
        .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*", 2));
    static final AtomicInteger accessStatus = new AtomicInteger(200);
    static final HttpServer fund;
    static final JsonNode seed;

    static {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
        try {
            seed = JSON.readTree(ROOT.resolve("contracts/seed.json").toFile());
            SIGNER = new RSAKeyGenerator(2048).keyID("fixture").generate();
            MEMBER = token("memberId", "apna-api");
            OUTSIDER = token("outsiderId", "apna-api");
            var active = JSON.readTree(ROOT.resolve("contracts/internal-v1.json").toFile())
                .at("/paths/~1funds~1{fundId}~1access/get/responses/200/content/application~1json/examples/member/value");
            fund = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            fund.createContext("/internal/v1/funds/" + value("fundId") + "/access", exchange -> {
                String query = exchange.getRequestURI().getQuery();
                int status = 400;
                if (("Bearer " + SERVICE).equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                    if (query.equals("actorId=" + value("memberId") + "&on=" + value("paidOn")))
                        status = accessStatus.get();
                    if (query.equals("actorId=" + value("outsiderId") + "&on=" + value("paidOn")))
                        status = 404;
                }
                byte[] body = JSON.writeValueAsBytes(status == 200 ? active : Map.of());
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            fund.start();
        } catch (IOException | com.nimbusds.jose.JOSEException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    static String value(String name) { return seed.get(name).asText(); }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry props) {
        for (String service : new String[]{"IDENTITY", "FUND", "FINANCIAL", "NOTIFICATION"}) {
            PG.withEnv(service + "_RUNTIME_PASSWORD", PASSWORD);
            PG.withEnv(service + "_MIGRATION_PASSWORD", PASSWORD);
        }
        PG.start();
        props.add("spring.datasource.url", () -> "jdbc:postgresql://" + PG.getHost() + ":" +
                  PG.getMappedPort(5432) + "/financial_db");
        props.add("spring.datasource.password", () -> PASSWORD);
        props.add("spring.liquibase.user", () -> "financial_migration");
        props.add("spring.liquibase.password", () -> PASSWORD);
        props.add("fund.url", () -> "http://127.0.0.1:" + fund.getAddress().getPort());
        props.add("fund.token", () -> SERVICE);
    }

    @AfterAll
    static void stop() {
        fund.stop(0);
        PG.stop();
    }

    @TestConfiguration
    static class Fixture {
        @Bean @Primary
        Clock fixedClock() {
            return Clock.fixed(Instant.parse("2026-12-10T06:30:00Z"), ZoneId.of("Asia/Kolkata"));
        }

    }

    @TestBean
    RSAPublicKey identityKey;

    static RSAPublicKey identityKey() throws Exception {
        return SIGNER.toRSAPublicKey();
    }

    static String token(String actor, String audience) {
        var encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new com.nimbusds.jose.jwk.JWKSet(SIGNER)));
        var claims = JwtClaimsSet.builder().issuer("apna-identity").subject(value(actor))
            .audience(java.util.List.of(audience)).issuedAt(Instant.now())
            .expiresAt(Instant.now().plusSeconds(600)).build();
        return encoder.encode(JwtEncoderParameters.from(claims)).getTokenValue();
    }

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate db;

    ResponseEntity<JsonNode> submit(String token, String key, String amount) {
        return post(token, key, Map.of("amountPaise", amount));
    }

    ResponseEntity<JsonNode> post(String token, String key, Map<String, Object> overrides) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(token);
        if (key != null) headers.set("Idempotency-Key", key);
        headers.set("X-Actor-Id", value("adminId"));
        var body = new HashMap<String, Object>(Map.of("amountPaise", "70000", "method", "UPI", "purpose", "DUES",
                          "upiRef", value("reference"), "paidOn", value("paidOn")));
        body.putAll(overrides);
        return http.postForEntity("/api/v1/funds/" + value("fundId") + "/payments",
                                  new HttpEntity<>(body, headers), JsonNode.class);
    }

    @Test
    void rejectsInvalidValuesBeforeCallingFund() {
        String key = UUID.randomUUID().toString();
        assertThat(submit(MEMBER, null, "70000").getStatusCode().value()).isEqualTo(422);
        assertThat(submit(MEMBER, "invalid", "70000").getStatusCode().value()).isEqualTo(422);
        Map<String, Object> invalid = Map.of("amountPaise", 70000, "method", "CASH", "purpose", "LOAN",
                "paidOn", "2026-12-11", "upiRef", " ", "actorId", value("adminId"));
        invalid.forEach((field, input) -> {
            var response = post(MEMBER, key, Map.of(field, input));
            assertThat(response.getStatusCode().value()).as(field).isEqualTo(422);
            assertThat(response.getBody().get("code").asText()).isEqualTo("INVALID_PAYMENT");
        });
        assertThat(submit(MEMBER, key, "9223372036854775808").getStatusCode().value()).isEqualTo(422);
        assertThat(submit(MEMBER, key, "700.00").getStatusCode().value()).isEqualTo(422);
    }

    @Test
    void t11() {
        String key = value("submitKey");
        assertThat(db.queryForObject("select current_user", String.class)).isEqualTo("financial_runtime");
        assertThat(db.queryForObject("select cash from fund_accounts", Long.class)).isZero();
        assertThat(submit(token("memberId", "other"), key, "70000").getStatusCode().value()).isEqualTo(401);
        assertThat(submit("unknown", key, "70000").getStatusCode().value()).isEqualTo(401);
        assertThat(submit(OUTSIDER, key, "70000").getStatusCode().value()).isEqualTo(404);
        assertThat(submit(MEMBER, key, "0").getStatusCode().value()).isEqualTo(422);
        accessStatus.set(503);
        assertThat(submit(MEMBER, key, "70000").getStatusCode().value()).isEqualTo(503);
        accessStatus.set(200);
        assertThat(db.queryForObject("select count(*) from operations", Integer.class)).isZero();

        var concurrent = CompletableFuture.supplyAsync(() -> submit(MEMBER, key, "70000"));
        var first = submit(MEMBER, key, "70000");
        assertThat(first.getStatusCode().value()).isEqualTo(201);
        var payment = first.getBody();
        UUID id = UUID.fromString(payment.get("id").asText());
        assertThat(payment.get("status").asText()).isEqualTo("SUBMITTED");
        assertThat(payment.get("amountPaise").textValue()).isEqualTo("70000");
        var parallel = concurrent.join();
        assertThat(parallel.getStatusCode().value()).isEqualTo(201);
        assertThat(parallel.getBody()).isEqualTo(payment);
        var retry = submit(MEMBER, key, "70000");
        assertThat(retry.getStatusCode().value()).isEqualTo(201);
        assertThat(retry.getBody()).isEqualTo(payment);

        var changed = submit(MEMBER, key, "70001");
        assertThat(changed.getStatusCode().value()).isEqualTo(409);
        assertThat(changed.getBody().get("code").asText()).isEqualTo("KEY_CONFLICT");
        assertThat(changed.getBody().hasNonNull("traceId")).isTrue();
        assertThat(changed.getBody().toString()).doesNotContain(value("reference"));
        assertThat(post(MEMBER, key, Map.of("upiRef", "261210000124")).getStatusCode().value()).isEqualTo(409);
        accessStatus.set(503);
        assertThat(submit(MEMBER, key, "70000").getStatusCode().value()).isEqualTo(503);
        accessStatus.set(200);
        assertThat(submit(MEMBER, UUID.randomUUID().toString(), "70000").getStatusCode().value()).isEqualTo(409);
        assertThat(submit(OUTSIDER, key, "70000").getStatusCode().value()).isEqualTo(404);
        assertThat(db.queryForObject("select count(*) from operations", Integer.class)).isOne();
        assertThat(db.queryForObject("select id from payments", UUID.class)).isEqualTo(id);
        assertThat(db.queryForObject("select recorded_by from payments", UUID.class).toString()).isEqualTo(value("memberId"));
        assertThat(db.queryForObject("select paid_on::text from payments", String.class)).isEqualTo(value("paidOn"));
        assertThat(db.queryForObject("select membership_id::text from payments", String.class))
            .isEqualTo("00000000-0000-0000-0000-000000000012");
        assertThat(db.queryForObject("select amount from payments where status='SUBMITTED'", Long.class)).isEqualTo(70000L);
        assertThat(db.queryForObject("select cash from fund_accounts", Long.class)).isZero();
        assertThat(db.queryForObject("select count(*) from ledger_entries", Integer.class)).isZero();
        assertThat(db.queryForObject("select amount-paid_amount-waived_amount from charges", Long.class)).isEqualTo(70000L);
    }
}
