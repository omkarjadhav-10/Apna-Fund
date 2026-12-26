package dev.apna.financial;

import static dev.apna.financial.SubmissionTest.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.*;

/** Two independent Fund access fixtures sharing the same Financial HTTP server and database. */
final class TwoFundFixture implements AutoCloseable {
    private final SubmissionTest test;
    // Deliberately reuse every intent key across both funds.
    private final UUID createKey = UUID.randomUUID(), entryKey = UUID.randomUUID();
    private final UUID memberKey = UUID.randomUUID(), adminKey = UUID.randomUUID(), sealKey = UUID.randomUUID();
    final Group a;
    final Group b;

    TwoFundFixture(SubmissionTest test) {
        this.test = test;
        a = new Group(1, Person.create("memberId", MEMBER, "0012"), Person.create("adminId", ADMIN, "0013"),
            400000, 600000, 70000);
        // A's Admin is a regular member here. B's Admin has no access to A.
        b = new Group(7, Person.create("adminId", ADMIN, "0022"), Person.create("outsiderId", OUTSIDER, "0023"),
            250000, 0, 50000);
    }

    @Override public void close() {
        fund.removeContext(a.context);
        fund.removeContext(b.context);
    }

    private record Person(String actor, String token, String membership) {
        static Person create(String actor, String token, String suffix) {
            return new Person(actor, token, UUID.randomUUID().toString().substring(0, 32) + suffix);
        }
    }

    static JsonNode ok(ResponseEntity<JsonNode> response) {
        assertThat(response.getStatusCode().is2xxSuccessful()).as("HTTP %s", response.getStatusCode()).isTrue();
        return response.getBody();
    }

    final class Group {
        final UUID id = UUID.randomUUID();
        private final HttpContext context;
        private final Person member, admin;
        private final int roster;
        private final long cash, principal, due;
        private volatile boolean live;
        volatile boolean unavailable;
        private java.time.LocalDate startDate;
        String batch;
        JsonNode receipt;

        Group(int roster, Person member, Person admin, long cash, long principal, long due) {
            this.roster = roster;
            this.member = member;
            this.admin = admin;
            this.cash = cash;
            this.principal = principal;
            this.due = due;
            context = fund.createContext("/internal/v1/funds/" + id + "/access", this::access);
        }

        private void access(HttpExchange exchange) throws IOException {
            if (live && liveFund != null && !unavailable) {
                liveFund.forward(exchange);
                return;
            }
            var headers = exchange.getRequestHeaders();
            String jwt = headers.getFirst("X-Actor-Token");
            Person caller = admin.token().equals(jwt) ? admin : member.token().equals(jwt) ? member : null;
            int status = 200;
            if (!("Bearer " + SERVICE).equals(headers.getFirst("Authorization"))) status = 401;
            else if (caller == null || !("actorId=" + value(caller.actor()) + "&on=2026-12-11")
                    .equals(exchange.getRequestURI().getQuery())) status = 404;
            else if (unavailable) status = 503;
            var result = status == 200 ? Map.of("membershipId", caller.membership(),
                "role", caller == admin ? "ADMIN" : "MEMBER", "status", "ACTIVE",
                "fundStatus", live ? "LIVE" : "SETUP", "rosterVersion", roster,
                "effectiveRoster", List.of(member.membership(), admin.membership())) : Map.of();
            byte[] bytes = JSON.writeValueAsBytes(result);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        }

        void prepare() throws IOException {
            var setup = (ObjectNode) test.setupRequest();
            // Exercise the published Fund creation fields at the Financial boundary.
            if (this == b) {
                var creation = JSON.readTree(ROOT.resolve("contracts/setup-v1.json").toFile());
                for (String field : List.of("startDate", "contributionPeriods", "rules"))
                    setup.set(field, creation.required(field));
            }
            setup.put("actorId", value(admin.actor())).put("rosterVersion", roster);
            var account = ok(test.bootstrap(id, createKey, setup, INBOUND, admin.token()));
            assertThat(account.path("fundId").asText()).isEqualTo(id.toString());
            batch = account.get("openingBatchId").asText();
            startDate = java.time.LocalDate.parse(setup.get("startDate").asText());
            assertThat(test.db.queryForObject("select start_date from opening_batches where fund_id=?",
                java.time.LocalDate.class, id)).isEqualTo(startDate);
            assertThat(test.db.queryForList("select contribution from fund_rules where fund_id=? order by version",
                Long.class, id)).containsExactly(50000L, 70000L);
            var entry = test.opening(batch, 1).put("rosterVersion", roster).put("cashPaise", Long.toString(cash));
            var payer = (ObjectNode) entry.at("/members/0");
            var officer = (ObjectNode) entry.at("/members/1");
            payer.put("membershipId", member.membership()).set("joinedOn", setup.get("startDate"));
            officer.put("membershipId", admin.membership()).set("joinedOn", setup.get("startDate"));
            if (principal == 0) {
                payer.put("contributionsPaise", "120000").putArray("loans");
                officer.put("contributionsPaise", "110000");
            }
            var saved = ok(test.openingRequest(id, "", admin.token(), entryKey, entry));
            assertThat(saved.path("differencePaise").asText()).isEqualTo("0");
            assertThat(saved.path("outstandingPrincipalPaise").asText()).isEqualTo(Long.toString(principal));
        }

        private ObjectNode versions() {
            return JSON.createObjectNode().put("batchVersion", 2).put("rosterVersion", roster);
        }

        ResponseEntity<JsonNode> agree(String target, String token, UUID key) {
            return test.openingRequest(id, "/" + target + "/confirm", token, key, versions());
        }

        ResponseEntity<JsonNode> seal(String target, String token, UUID key) {
            return test.openingRequest(id, "/" + target + "/seal", token, key, versions());
        }

        void finishReview() {
            assertThat(ok(agree(batch, member.token(), memberKey)).get("membershipId").asText())
                .isEqualTo(member.membership());
            assertThat(ok(agree(batch, admin.token(), adminKey)).get("membershipId").asText())
                .isEqualTo(admin.membership());
            receipt = ok(seal(batch, admin.token(), sealKey));
            assertThat(receipt.get("openingNetPaise").asText()).isEqualTo(Long.toString(cash + principal));
            assertThat(ok(verify(receipt))).isEqualTo(receipt);
        }

        ResponseEntity<JsonNode> verify(JsonNode candidate) {
            return test.verify(id, candidate.get("sealId").asText() + "?openingBatchId=" + batch
                + "&batchVersion=2&rosterVersion=" + roster, INBOUND);
        }

        void activate() throws Exception {
            prepare();
            finishReview();
            startLive();
        }

        void startLive() throws Exception {
            assertThat(ok(verify(receipt))).isEqualTo(receipt);
            // No monthly job in B1. Seed exactly one December obligation in Financial.
            test.db.update("""
                INSERT INTO charges(fund_id,membership_id,type,cycle_month,charge_date,amount)
                VALUES (?,?,'CONTRIBUTION','2026-12-01','2026-12-01',?)
                """, id, UUID.fromString(member.membership()), due);
            if (liveFund != null) {
                liveFund.seed(id, roster, startDate, UUID.fromString(member.membership()), UUID.fromString(value(member.actor())),
                    UUID.fromString(admin.membership()), UUID.fromString(value(admin.actor())));
            }
            live = true;
        }

        ResponseEntity<JsonNode> get(String token, String path) {
            var headers = new HttpHeaders();
            headers.setBearerAuth(token);
            return test.http.exchange("/api/v1/funds/" + id + "/" + path, HttpMethod.GET,
                new HttpEntity<>(headers), JsonNode.class);
        }

        ResponseEntity<JsonNode> submit(long amount) {
            return submitAs(member.token(), amount);
        }

        ResponseEntity<JsonNode> submitAs(String token, long amount) {
            var headers = new HttpHeaders();
            headers.setBearerAuth(token);
            headers.set("Idempotency-Key", value("submitKey"));
            var body = Map.of("method", "UPI", "purpose", "DUES", "amountPaise", Long.toString(amount),
                "paidOn", "2026-12-11", "upiRef", value("reference"));
            return test.http.postForEntity("/api/v1/funds/" + id + "/payments",
                new HttpEntity<>(body, headers), JsonNode.class);
        }

        ResponseEntity<JsonNode> confirm(String payment) {
            return test.confirm(admin.token(), id.toString(), payment, value("confirmKey"));
        }

        void assertBalances(boolean paid) {
            long contribution = paid ? due : 0;
            var dashboard = ok(get(member.token(), "dashboard"));
            assertThat(dashboard.path("cashPaise").asText()).isEqualTo(Long.toString(cash + contribution));
            assertThat(dashboard.path("totalPaise").asText()).isEqualTo(Long.toString(cash + principal + contribution));
            assertThat(dashboard.path("duesPaise").asText()).isEqualTo(Long.toString(due - contribution));
            var ledger = ok(get(member.token(), "ledger")).get("items");
            assertThat(ledger.size()).isEqualTo(paid ? 2 : 1);
            assertThat(ledger.at("/0/entryType").asText()).isEqualTo("OPENING");
            assertThat(ledger.at("/0/amountPaise").asText()).isEqualTo(Long.toString(cash + principal));
            if (paid) {
                assertThat(ledger.at("/1/entryType").asText()).isEqualTo("CONTRIBUTION");
                assertThat(ledger.at("/1/amountPaise").asText()).isEqualTo(Long.toString(due));
            }
            assertThat(test.db.queryForObject("""
                SELECT cash=? AND outstanding_principal=? AND opening_net=? AND version=?
                    AND reserved=0 AND waiting_exits=0 AND residual=0
                    AND cash+outstanding_principal=opening_net+
                        (SELECT coalesce(sum(amount),0) FROM payment_allocations WHERE fund_id=a.fund_id)
                FROM fund_accounts a WHERE fund_id=?
                """, Boolean.class, cash + contribution, principal, cash + principal, paid ? 2 : 1, id)).isTrue();
        }
    }
}
