package dev.apna.identity;

import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

@Configuration
class Subjects {
    record Subject(UUID initialId, String googleSub, String email) {}

    interface Verifier {
        Subject verify(String token);
    }

    static class InvalidCredential extends RuntimeException {}

    @Bean
    @Profile("local")
    Verifier fixtures() {
        return token -> {
            int suffix = switch (token) {
                case "local-member" -> 2;
                case "local-admin" -> 3;
                case "local-outsider" -> 4;
                default -> throw new InvalidCredential();
            };
            return new Subject(new UUID(0, suffix), token, token + "@example.invalid");
        };
    }

    @Bean
    @Profile("!local")
    Verifier google(@Value("${GOOGLE_CLIENT_ID}") String clientId) {
        if (clientId.isBlank()) throw new IllegalArgumentException("Google client ID required");
        var decoder = NimbusJwtDecoder.withJwkSetUri("https://www.googleapis.com/oauth2/v3/certs").build();
        return token -> {
            try {
                var jwt = decoder.decode(token);
                String issuer = jwt.getClaimAsString("iss");
                String email = jwt.getClaimAsString("email");
                if (!("https://accounts.google.com".equals(issuer) || "accounts.google.com".equals(issuer))
                        || jwt.getAudience() == null || !jwt.getAudience().contains(clientId)
                        || jwt.getExpiresAt() == null || jwt.getSubject() == null || jwt.getSubject().isBlank()
                        || !Boolean.TRUE.equals(jwt.getClaims().get("email_verified"))
                        || email == null || email.isBlank()) {
                    throw new InvalidCredential();
                }
                return new Subject(UUID.randomUUID(), jwt.getSubject(), email);
            } catch (JwtException ex) {
                throw new InvalidCredential();
            }
        };
    }
}
