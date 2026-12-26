package dev.apna.financial;

import java.time.LocalDate;
import java.time.Duration;
import java.net.http.HttpClient;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.security.oauth2.jwt.Jwt;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.client.*;

@Component
class FundAccess {
    record Snapshot(UUID membershipId, String role, String status, String fundStatus,
                    long rosterVersion, Set<UUID> effectiveRoster) {}

    private final RestClient client;
    private final JdbcTemplate db;

    FundAccess(@Value("${fund.url}") String base, @Value("${fund.token}") String token,
               SslBundles bundles, @Value("${fund.ssl-bundle:}") String trustBundle, JdbcTemplate db) {
        this.db = db;
        var builder = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1))
            .followRedirects(HttpClient.Redirect.NEVER);
        if (!trustBundle.isBlank()) builder.sslContext(bundles.getBundle(trustBundle).createSslContext());
        var http = builder.build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(2000);
        client = RestClient.builder().baseUrl(base).requestFactory(factory)
            .defaultHeaders(h -> h.setBearerAuth(token)).build();
    }

    Snapshot lookup(UUID fund, Jwt principal, LocalDate date) {
        var snapshot = lookup(fund, principal, date, "LIVE");
        // Pre-bootstrap Live accounts have no batch. New accounts need both gates.
        if (db.queryForObject("""
            SELECT EXISTS (
                SELECT FROM opening_batches b WHERE b.fund_id=? AND NOT EXISTS (
                    SELECT FROM opening_seals s WHERE s.fund_id=b.fund_id AND s.batch_id=b.id
                        AND s.batch_version=b.version AND s.roster_version=b.roster_version
                )
            )
            """, Boolean.class, fund)) throw Problem.missing();
        return snapshot;
    }

    Snapshot setupMember(UUID fund, Jwt principal, LocalDate date) {
        return lookup(fund, principal, date, "SETUP");
    }

    Snapshot setupAdmin(UUID fund, Jwt principal, LocalDate date) {
        Snapshot access = setupMember(fund, principal, date);
        if (!"ADMIN".equals(access.role()))
            throw new Problem(403, "FORBIDDEN", "Setup Admin required.");
        return access;
    }

    private Snapshot lookup(UUID fund, Jwt principal, LocalDate date, String phase) {
        Snapshot access;
        try {
            access = client.get().uri("/internal/v1/funds/{fund}/access?actorId={actor}&on={date}",
                    fund, principal.getSubject(), date)
                    .header("X-Actor-Token", principal.getTokenValue()).retrieve().body(Snapshot.class);
        } catch (HttpClientErrorException.NotFound missing) {
            throw Problem.missing();
        } catch (RestClientException failure) {
            throw Problem.unavailable();
        }
        if (access == null || access.membershipId() == null || access.effectiveRoster() == null
                || access.rosterVersion() < 1 || access.role() == null) throw Problem.unavailable();
        if (!"ACTIVE".equals(access.status()) || !phase.equals(access.fundStatus())
                || !Set.of("MEMBER", "ADMIN", "VICE_ADMIN").contains(access.role())
                || !access.effectiveRoster().contains(access.membershipId())) throw Problem.missing();
        return access;
    }
}
