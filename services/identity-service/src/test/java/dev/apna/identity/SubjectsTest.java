package dev.apna.identity;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

import static org.assertj.core.api.Assertions.*;

class SubjectsTest {
    private Subjects.Subject verify(String audience, boolean verified) {
        var jwt = Jwt.withTokenValue("fixture").header("alg", "RS256")
                .issuer("https://accounts.google.com").audience(List.of(audience))
                .subject("stable-google-sub").expiresAt(Instant.now().plusSeconds(60))
                .claim("email_verified", verified).claim("name", " Test Member ")
                .claim("email", "fixture@example.invalid").build();
        return Subjects.verifiedGoogle("web-client", token -> jwt).verify("fixture");
    }

    @Test
    void usesStableSubjectAndVerifiedProfile() {
        var result = verify("web-client", true);
        assertThat(result.googleSub()).isEqualTo("stable-google-sub");
        assertThat(result.name()).isEqualTo("Test Member");
        assertThat(result.email()).isEqualTo("fixture@example.invalid");
    }

    @Test
    void rejectsWrongAudienceOrUnverifiedEmail() {
        assertThatThrownBy(() -> verify("another-client", true)).isInstanceOf(Subjects.InvalidCredential.class);
        assertThatThrownBy(() -> verify("web-client", false)).isInstanceOf(Subjects.InvalidCredential.class);
    }
}
