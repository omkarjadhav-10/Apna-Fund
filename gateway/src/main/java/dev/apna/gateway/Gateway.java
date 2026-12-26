package dev.apna.gateway;

import java.security.cert.CertificateFactory;
import java.security.interfaces.RSAPublicKey;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.server.SecurityWebFilterChain;

@SpringBootApplication
public class Gateway {
    public static void main(String[] args) {
        SpringApplication.run(Gateway.class, args);
    }

    @Bean
    ReactiveJwtDecoder decoder(@Value("file:/app/signing.pem") Resource certificate) throws Exception {
        try (var stream = certificate.getInputStream()) {
            var key = CertificateFactory.getInstance("X.509").generateCertificate(stream).getPublicKey();
            var decoder = NimbusReactiveJwtDecoder.withPublicKey((RSAPublicKey) key).build();
            decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                    JwtValidators.createDefaultWithIssuer("apna-identity"),
                    new JwtClaimValidator<java.util.List<String>>("aud",
                            aud -> aud != null && aud.contains("apna-api"))));
            return decoder;
        }
    }

    @Bean
    SecurityWebFilterChain security(ServerHttpSecurity http) {
        return http.csrf(ServerHttpSecurity.CsrfSpec::disable)
                .authorizeExchange(routes -> routes
                        .pathMatchers(HttpMethod.POST, "/api/v1/auth/google", "/api/v1/auth/refresh",
                                "/api/v1/auth/logout").permitAll()
                        .pathMatchers("/api/**").authenticated()
                        .anyExchange().permitAll())
                .oauth2ResourceServer(server -> server.jwt(jwt -> {}))
                .build();
    }
}
