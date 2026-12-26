package dev.apna.financial;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.*;

@Component
class FundAccess {
    record Snapshot(UUID membershipId, String role, String status, String fundStatus,
                    long rosterVersion, Set<UUID> effectiveRoster) {}

    private final RestClient client;

    FundAccess(@Value("${fund.url}") String base, @Value("${fund.token}") String token) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1000);
        factory.setReadTimeout(2000);
        client = RestClient.builder().baseUrl(base).requestFactory(factory)
            .defaultHeaders(h -> h.setBearerAuth(token)).build();
    }

    UUID payer(UUID fund, UUID actor, LocalDate date) {
        Snapshot access;
        try {
            access = client.get().uri("/internal/v1/funds/{fund}/access?actorId={actor}&on={date}",
                    fund, actor, date).retrieve().body(Snapshot.class);
        } catch (HttpClientErrorException.NotFound missing) {
            throw Problem.missing();
        } catch (RestClientException failure) {
            throw Problem.unavailable();
        }
        if (access == null || access.membershipId() == null || access.effectiveRoster() == null
                || access.rosterVersion() < 1 || access.role() == null) throw Problem.unavailable();
        if (!"ACTIVE".equals(access.status()) || !"LIVE".equals(access.fundStatus())
                || !Set.of("MEMBER", "ADMIN", "VICE_ADMIN").contains(access.role())
                || !access.effectiveRoster().contains(access.membershipId())) throw Problem.missing();
        return access.membershipId();
    }
}
