package dev.apna.fund;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Service
class OpeningBootstrap {
    record Receipt(UUID fundId, UUID accountId, UUID openingBatchId, int batchVersion,
                   String cashPaise, String outstandingPrincipalPaise) {
        boolean validFor(UUID fund) {
            return fund.equals(fundId) && accountId != null && openingBatchId != null && batchVersion == 1
                    && "0".equals(cashPaise) && "0".equals(outstandingPrincipalPaise);
        }
    }

    static class Failure extends RuntimeException {
        final int status;
        Failure(int status) { this.status = status; }
    }

    private final JdbcClient db;
    private final RestClient client;

    OpeningBootstrap(JdbcClient db, SslBundles bundles, @Value("${FINANCIAL_URL:}") String url,
                     @Value("${FINANCIAL_BOOTSTRAP_TOKEN:}") String token) {
        this.db = db;
        if (url.isBlank() || token.isBlank()) {
            client = null;
            return;
        }
        if (!url.startsWith("https://")) throw new IllegalArgumentException("Financial requires TLS");
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
                .sslContext(bundles.getBundle("financial").createSslContext())
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(10000);
        client = RestClient.builder().baseUrl(url).requestFactory(factory)
                .defaultHeader("Authorization", "Bearer " + token).build();
    }

    Receipt prepare(UUID fund, UUID actor, String jwt, LocalDate today) {
        long version = db.sql("""
                SELECT f.roster_version FROM funds f
                JOIN setup_requests s ON s.fund_id = f.id
                JOIN memberships m ON m.fund_id = f.id AND m.user_id = s.actor_id
                WHERE f.id = :fund AND s.actor_id = :actor AND f.status = 'SETUP'
                  AND m.role = 'ADMIN' AND m.status = 'ACTIVE'
                  AND m.active_from <= :today AND (m.ended_on IS NULL OR m.ended_on > :today)
                """).param("fund", fund).param("actor", actor).param("today", today)
                .query(Long.class).optional().orElseThrow(FundController.Missing::new);
        if (client == null) throw new Failure(503);

        // Commit before Financial calls back to Fund. Concurrent submissions share the winning key.
        db.sql("INSERT INTO opening_requests(fund_id, actor_id, roster_version) VALUES (?, ?, ?) ON CONFLICT (fund_id) DO NOTHING")
                .params(fund, actor, version).update();
        UUID key = db.sql("SELECT request_key FROM opening_requests WHERE fund_id = ? AND actor_id = ? AND roster_version = ?")
                .params(fund, actor, version).query(UUID.class).optional().orElseThrow(() -> new Failure(409));
        try {
            var result = client.post().uri("/internal/v1/funds/{id}/bootstrap", fund)
                    .header("X-Actor-Token", jwt).header("Idempotency-Key", key.toString())
                    .body(Map.of("actorId", actor, "rosterVersion", version))
                    .retrieve().toEntity(Receipt.class);
            Receipt receipt = result.getBody();
            if (result.getStatusCode().value() != 201 || receipt == null || !receipt.validFor(fund))
                throw new Failure(503);
            return receipt;
        } catch (RestClientResponseException e) {
            throw new Failure(switch (e.getStatusCode().value()) {
                case 404 -> 404;
                case 409 -> 409;
                case 422 -> 422;
                default -> 503;
            });
        } catch (RestClientException e) {
            throw new Failure(503);
        }
    }
}
