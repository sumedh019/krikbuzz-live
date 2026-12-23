package com.krikbuzz.live.auth;

import java.util.UUID;

record AuthResponse(String token, Profile user) {
    record Profile(UUID id, String email, String name, Role role) {}

    @Override
    public String toString() { return "AuthResponse[redacted]"; }
}
