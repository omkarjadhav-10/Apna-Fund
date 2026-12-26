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
    JwtEncoder encoder(@Value("file:/app/signing.p12") Resource file,
                       @Value("${IDENTITY_KEYSTORE_PASSWORD}") char[] password) throws Exception {
        var store = KeyStore.getInstance("PKCS12");
        try (var stream = file.getInputStream()) {
            store.load(stream, password);
        }
        var key = RSAKey.load(store, "signing", password);
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));
    }
}
