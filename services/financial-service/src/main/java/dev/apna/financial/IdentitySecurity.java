package dev.apna.financial;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.cert.CertificateFactory;
import java.security.interfaces.RSAPublicKey;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.core.annotation.Order;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
class IdentitySecurity {
    @Bean
    RSAPublicKey identityKey(@Value("${SIGNING_CERTIFICATE:file:/app/signing.pem}") Resource certificate)
            throws Exception {
        try (var stream = certificate.getInputStream()) {
            return (RSAPublicKey) CertificateFactory.getInstance("X.509")
                .generateCertificate(stream).getPublicKey();
        }
    }

    @Bean
    JwtDecoder decoder(RSAPublicKey identityKey) {
        var decoder = NimbusJwtDecoder.withPublicKey(identityKey).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
            JwtValidators.createDefaultWithIssuer("apna-identity"),
            new JwtClaimValidator<List<String>>("aud", a -> a != null && a.contains("apna-api")),
            new JwtClaimValidator<Object>("exp", e -> e != null),
            new JwtClaimValidator<String>("sub", s -> s != null &&
                s.matches("(?i)[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"))));
        return decoder;
    }

    @Bean
    @Order(1)
    SecurityFilterChain privateFinancial(HttpSecurity http, ObjectMapper json,
            @Value("${financial.bootstrap-token:}") String expected) throws Exception {
        AuthenticationEntryPoint denied = (request, response, error) -> {
            response.setStatus(401);
            response.setContentType("application/json");
            response.setHeader("WWW-Authenticate", "Bearer");
            json.writeValue(response.getOutputStream(), new PaymentController.Failure(
                "UNAUTHENTICATED", "Authentication required.", UUID.randomUUID()));
        };
        return http.securityMatcher("/internal/**").csrf(csrf -> csrf.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(r -> r.anyRequest().authenticated())
            .oauth2ResourceServer(s -> s.opaqueToken(o -> o.introspector(token -> {
                if (expected.isBlank() || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                        token.getBytes(StandardCharsets.UTF_8))) throw new BadOpaqueTokenException("Invalid service");
                return new DefaultOAuth2AuthenticatedPrincipal("fund", Map.of("sub", "fund"), List.of());
            })).authenticationEntryPoint(denied))
            .exceptionHandling(e -> e.authenticationEntryPoint(denied))
            .build();
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http, ObjectMapper json) throws Exception {
        AuthenticationEntryPoint unauthorized = (request, response, error) -> {
            response.setStatus(401);
            response.setContentType("application/json");
            response.setHeader("WWW-Authenticate", "Bearer");
            json.writeValue(response.getOutputStream(), new PaymentController.Failure(
                request.getRequestURI().contains("/opening-balances") ? "UNAUTHENTICATED" : "UNAUTHORIZED",
                "Authentication required.", UUID.randomUUID()));
        };
        return http.csrf(csrf -> csrf.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(r -> r.anyRequest().authenticated())
            .oauth2ResourceServer(s -> s.jwt(jwt -> {}).authenticationEntryPoint(unauthorized))
            .exceptionHandling(e -> e.authenticationEntryPoint(unauthorized))
            .build();
    }
}
