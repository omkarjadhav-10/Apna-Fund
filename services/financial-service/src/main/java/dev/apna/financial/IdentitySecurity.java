package dev.apna.financial;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.cert.CertificateFactory;
import java.security.interfaces.RSAPublicKey;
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
    SecurityFilterChain security(HttpSecurity http, ObjectMapper json) throws Exception {
        AuthenticationEntryPoint unauthorized = (request, response, error) -> {
            response.setStatus(401);
            response.setContentType("application/json");
            response.setHeader("WWW-Authenticate", "Bearer");
            json.writeValue(response.getOutputStream(), new PaymentController.Failure(
                "UNAUTHORIZED", "Authentication required.", UUID.randomUUID()));
        };
        return http.csrf(csrf -> csrf.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(r -> r.anyRequest().authenticated())
            .oauth2ResourceServer(s -> s.jwt(jwt -> {}).authenticationEntryPoint(unauthorized))
            .exceptionHandling(e -> e.authenticationEntryPoint(unauthorized))
            .build();
    }
}
