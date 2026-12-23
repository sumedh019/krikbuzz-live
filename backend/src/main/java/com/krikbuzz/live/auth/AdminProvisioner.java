package com.krikbuzz.live.auth;

import jakarta.validation.Validator;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
class AdminProvisioner implements ApplicationRunner {
    private final Environment environment;
    private final UserRepository users;
    private final PasswordEncoder passwords;
    private final Validator validator;

    AdminProvisioner(Environment environment, UserRepository users, PasswordEncoder passwords, Validator validator) {
        this.environment = environment;
        this.users = users;
        this.passwords = passwords;
        this.validator = validator;
    }

    @Override
    public void run(ApplicationArguments args) {
        provision(environment.getProperty("ADMIN_EMAIL", ""), environment.getProperty("ADMIN_PASSWORD", ""),
                environment.getProperty("ADMIN_NAME", ""));
    }

    void provision(String email, String password, String name) {
        if (email.isEmpty() && password.isEmpty() && name.isEmpty()) {
            return;
        }
        var request = new AuthRequests.Signup(email, password, name);
        if (!validator.validate(request).isEmpty()) {
            throw new IllegalStateException("Supply valid ADMIN_EMAIL, ADMIN_PASSWORD and ADMIN_NAME together");
        }
        // Never reset a password or change an existing role, even if two nodes start together.
        if (users.insert(UUID.randomUUID(), request.email(), request.name(),
                passwords.encode(password), Role.ADMIN.name()) == 0
                && users.findByEmail(request.email()).orElseThrow().role() != Role.ADMIN) {
            throw new IllegalStateException("Cannot provision administrator over an existing fan");
        }
    }
}
