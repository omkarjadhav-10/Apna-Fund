package dev.apna.fund;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class InvitationsTest {
    @Test
    void keepsAliasesDistinct() {
        assertThat(Invitations.normalize(" Test+one@Example.invalid ")).isEqualTo("test+one@example.invalid");
        assertThat(Invitations.normalize("t.est@example.invalid")).isNotEqualTo("test@example.invalid");
    }

    @Test
    void rejectsInvalidAddresses() {
        for (String input : new String[]{null, "", "a@b", "a b@example.invalid", "a@@example.invalid"}) {
            assertThatThrownBy(() -> Invitations.normalize(input)).isInstanceOf(Invitations.Invalid.class);
        }
    }
}
