package dev.apna.financial;

import com.fasterxml.jackson.databind.JsonNode;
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

    record DailyRoster(String fundStatus, LocalDate firstFinancialDate, LocalDate on,
                       long rosterVersion, Set<UUID> effectiveRoster) {}

    DailyRoster dailyRoster(UUID fund, LocalDate date) {
        DailyRoster roster;
        try {
            roster = client.get().uri("/internal/v1/funds/{fund}/daily-roster?on={date}", fund, date)
                .headers(h -> h.setBearerAuth(serviceToken)).retrieve().body(DailyRoster.class);
        } catch (HttpClientErrorException.NotFound unavailableOrMissing) {
            throw Problem.missing();
        } catch (RestClientException failure) {
            throw Problem.unavailable();
        }
        if (roster == null || roster.rosterVersion() < 1 || roster.effectiveRoster() == null
                || roster.effectiveRoster().stream().anyMatch(java.util.Objects::isNull) || roster.firstFinancialDate() == null
                || !date.equals(roster.on())) throw Problem.unavailable();
        if (!"LIVE".equals(roster.fundStatus())) throw Problem.missing();
        return roster;
    }

    record CatchUpMembership(UUID fundId, UUID actorId, UUID membershipId, String status,
                             String fundStatus, LocalDate joinedOn) {}

    CatchUpMembership catchUpMembership(UUID fund, Jwt principal) {
        UUID actor = UUID.fromString(principal.getSubject());
        CatchUpMembership membership;
        try {
            membership = client.get().uri("/internal/v1/funds/{fund}/catch-up-access?actorId={actor}", fund, actor)
                .headers(h -> h.setBearerAuth(serviceToken))
                .header("X-Actor-Token", principal.getTokenValue())
                .retrieve().body(CatchUpMembership.class);
        } catch (HttpClientErrorException.NotFound | HttpClientErrorException.Forbidden denied) {
            throw Problem.missing();
        } catch (RestClientException failure) {
            throw Problem.unavailable();
        }
        if (membership == null || !fund.equals(membership.fundId()) || !actor.equals(membership.actorId())
                || membership.status() == null || membership.fundStatus() == null)
            throw Problem.unavailable();
        if (!"LIVE".equals(membership.fundStatus()) || !"CATCH_UP_DUE".equals(membership.status()))
            throw Problem.missing();
        if (membership.membershipId() == null || membership.joinedOn() == null) throw Problem.unavailable();
        return membership;
    }

    record CashPayer(UUID fundId, UUID membershipId, LocalDate on, Boolean offline, String status,
                     String fundStatus, Set<UUID> effectiveRoster) {}

    CashPayer cashPayer(UUID fund, UUID membership, Jwt principal, LocalDate date) {
        CashPayer payer;
        try {
            payer = client.get().uri("/internal/v1/funds/{fund}/cash-payer?actorId={actor}&membershipId={member}&on={date}",
                    fund, principal.getSubject(), membership, date)
                .headers(h -> h.setBearerAuth(serviceToken))
                .header("X-Actor-Token", principal.getTokenValue())
                .retrieve().body(CashPayer.class);
        } catch (HttpClientErrorException.NotFound | HttpClientErrorException.Forbidden denied) {
            throw Problem.missing();
        } catch (RestClientException failure) {
            throw Problem.unavailable();
        }
        if (payer == null || !fund.equals(payer.fundId()) || !membership.equals(payer.membershipId())
                || !date.equals(payer.on()) || payer.offline() == null || payer.status() == null
                || payer.fundStatus() == null || payer.effectiveRoster() == null
                || payer.effectiveRoster().stream().anyMatch(java.util.Objects::isNull))
            throw Problem.unavailable();
        if (!"LIVE".equals(payer.fundStatus()) || !"ACTIVE".equals(payer.status())
                || !payer.effectiveRoster().contains(membership)) throw Problem.missing();
        return payer;
    }

    record WaiverMember(UUID fundId, UUID membershipId, LocalDate on, String role, String status,
                        String fundStatus, long rosterVersion) {}

    void requireAdminWaiverTarget(UUID fund, UUID membership, Jwt principal, LocalDate date, long version) {
        WaiverMember member;
        try {
            member = client.get().uri("/internal/v1/funds/{fund}/waiver-member?actorId={actor}&membershipId={member}&on={date}",
                    fund, principal.getSubject(), membership, date)
                .headers(h -> h.setBearerAuth(serviceToken))
                .header("X-Actor-Token", principal.getTokenValue())
                .retrieve().body(WaiverMember.class);
        } catch (HttpClientErrorException.NotFound | HttpClientErrorException.Forbidden denied) {
            throw Problem.missing();
        } catch (RestClientException failure) {
            throw Problem.unavailable();
        }
        if (member == null || !fund.equals(member.fundId()) || !membership.equals(member.membershipId())
                || !date.equals(member.on()) || member.role() == null || member.status() == null
                || member.fundStatus() == null || member.rosterVersion() < 1)
            throw Problem.unavailable();
        if (member.rosterVersion() != version)
            throw new Problem(409, "STALE_VERSION", "Refresh the Fund roster before approving this waiver.");
        if (!"LIVE".equals(member.fundStatus()) || !"ACTIVE".equals(member.status())
                || !"ADMIN".equals(member.role()))
            throw new Problem(403, "FORBIDDEN", "The Vice Admin may waive only the Admin's penalty.");
    }

    private final RestClient client;
    private final String serviceToken;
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
        serviceToken = token;
        client = RestClient.builder().baseUrl(base).requestFactory(factory).build();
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

    // Fund exposes the creator's original Setup only on its actor-authenticated list.
    // Never forward the service credential to that public route.
    JsonNode savedSetup(UUID fund, Jwt actor) {
        JsonNode list;
        try {
            list = client.get().uri("/api/v1/funds?includeSetup=true")
                .headers(h -> h.setBearerAuth(actor.getTokenValue())).retrieve().body(JsonNode.class);
        } catch (HttpClientErrorException.NotFound | HttpClientErrorException.Forbidden denied) {
            throw Problem.missing();
        } catch (HttpClientErrorException.Unauthorized expired) {
            throw new Problem(401, "UNAUTHENTICATED", "Authentication required.");
        } catch (RestClientException failure) {
            throw Problem.unavailable();
        }
        if (list == null || !list.path("items").isArray()) throw Problem.unavailable();
        JsonNode saved = null;
        for (var item : list.get("items")) {
            if (!fund.toString().equals(item.path("id").textValue())) continue;
            if (saved != null) throw Problem.unavailable();
            if (!"ADMIN".equals(item.path("role").textValue()) || !item.path("setup").isObject())
                throw Problem.missing();
            saved = item.get("setup");
        }
        if (saved == null) throw Problem.missing();
        return saved;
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
                    .headers(h -> h.setBearerAuth(serviceToken))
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
