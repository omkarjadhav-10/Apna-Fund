package dev.apna.identity;

import java.security.KeyStore;
import java.time.Clock;
import java.time.ZoneId;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.Resource;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

@SpringBootApplication
public class Identity {
    public static void main(String[] args) {
        SpringApplication.run(Identity.class, args);
    }

    @Bean
    Clock clock() {
        return Clock.system(ZoneId.of("Asia/Kolkata"));
    }

    @Bean
    RSAKey signingKey(@Value("file:/app/signing.p12") Resource file,
                       @Value("${IDENTITY_KEYSTORE_PASSWORD}") char[] password) throws Exception {
        var store = KeyStore.getInstance("PKCS12");
        try (var stream = file.getInputStream()) {
            store.load(stream, password);
        }
        return RSAKey.load(store, "signing", password);
    }

    @Bean
    JwtDecoder decoder(RSAKey key) throws Exception {
        var decoder = NimbusJwtDecoder.withPublicKey(key.toRSAPublicKey()).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer("apna-identity"),
                new JwtClaimValidator<java.util.List<String>>("aud",
                        aud -> aud != null && aud.contains("apna-api"))));
        return decoder;
    }

    @Bean
    JwtEncoder encoder(RSAKey key) {
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));
    }
}
