package dev.apna.identity;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
class AuthController {
    record Login(String idToken) {}
    record Refresh(String refreshToken) {}
    record Failure(String code, String message, UUID traceId) {}

    private final Subjects.Verifier verifier;
    private final Sessions sessions;

    AuthController(Subjects.Verifier verifier, Sessions sessions) {
        this.verifier = verifier;
        this.sessions = sessions;
    }

    @PostMapping("/google")
    Sessions.Tokens login(@RequestBody Login body) {
        return sessions.signIn(verifier.verify(required(body.idToken())));
    }

    @PostMapping("/refresh")
    Sessions.Tokens refresh(@RequestBody Refresh body) {
        return sessions.rotate(required(body.refreshToken()));
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(@RequestBody Refresh body) {
        sessions.logout(required(body.refreshToken()));
    }

    private String required(String token) {
        if (token == null || token.isBlank() || token.length() > 8192) {
            throw new Subjects.InvalidCredential();
        }
        return token;
    }

    @ExceptionHandler(Subjects.InvalidCredential.class)
    @ResponseStatus(HttpStatus.UNAUTHORIZED)
    Failure denied() {
        return new Failure("INVALID_CREDENTIAL", "Sign in again.", UUID.randomUUID());
    }
}
