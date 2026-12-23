package com.krikbuzz.live.auth;

import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
class AuthService {
    private final UserRepository users;
    private final PasswordEncoder passwords;
    private final Tokens tokens;
    private final String dummyHash;

    AuthService(UserRepository users, PasswordEncoder passwords, Tokens tokens) {
        this.users = users;
        this.passwords = passwords;
        this.tokens = tokens;
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }

    AuthResponse signup(AuthRequests.Signup request) {
        UUID id = UUID.randomUUID();
        if (users.insert(id, request.email(), request.name(),
                passwords.encode(request.password()), Role.FAN.name()) == 0) {
            throw new EmailConflictException();
        }
        return new AuthResponse(tokens.issue(id),
                new AuthResponse.Profile(id, request.email(), request.name(), Role.FAN));
    }

    AuthResponse login(AuthRequests.Login request) {
        var account = users.findByEmail(request.email());
        // Perform the same expensive password check for unknown addresses.
        if (!AuthRequests.fitsBcrypt(request.password())
                || !passwords.matches(request.password(), account.map(User::passwordHash).orElse(dummyHash))
                || account.isEmpty()) {
            throw new BadCredentialsException("Invalid credentials");
        }
        User user = account.get();
        return new AuthResponse(tokens.issue(user.id()),
                new AuthResponse.Profile(user.id(), user.email(), user.name(), user.role()));
    }
}
