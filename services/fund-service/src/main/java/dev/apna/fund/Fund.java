package dev.apna.fund;

import java.security.cert.CertificateFactory;
import java.security.interfaces.RSAPublicKey;
import java.time.*;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.Resource;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.*;

@SpringBootApplication
public class Fund {
    public static void main(String[] args) {
        SpringApplication.run(Fund.class, args);
    }

    @Bean
    @Profile("local")
    Clock demoClock() {
        return Clock.fixed(Instant.parse("2026-12-10T06:30:00Z"), ZoneId.of("Asia/Kolkata"));
    }

    @Bean
    @Profile("!local")
    Clock clock() {
        return Clock.system(ZoneId.of("Asia/Kolkata"));
    }

    @Bean
    JwtDecoder decoder(@Value("file:/app/signing.pem") Resource certificate) throws Exception {
        try (var stream = certificate.getInputStream()) {
            var key = CertificateFactory.getInstance("X.509").generateCertificate(stream).getPublicKey();
            var decoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) key).build();
            decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                    JwtValidators.createDefaultWithIssuer("apna-identity"),
                    new JwtClaimValidator<List<String>>("aud", aud -> aud != null && aud.contains("apna-api"))));
            return decoder;
        }
    }
}
