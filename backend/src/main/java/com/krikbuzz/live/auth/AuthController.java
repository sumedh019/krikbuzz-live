package com.krikbuzz.live.auth;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
class AuthController {
    private final AuthService auth;

    AuthController(AuthService auth) {
        this.auth = auth;
    }

    @PostMapping("/signup")
    AuthResponse signup(@Valid @RequestBody AuthRequests.Signup request) {
        return auth.signup(request);
    }

    @PostMapping("/login")
    AuthResponse login(@Valid @RequestBody AuthRequests.Login request) {
        return auth.login(request);
    }
}
