package com.krikbuzz.live.auth;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "users", schema = "krikbuzz")
class User {
    @Id
    private UUID id;
    private String email;
    private String name;
    @JsonIgnore
    private String passwordHash;
    @Enumerated(EnumType.STRING)
    private Role role;
    private Instant createdAt;

    protected User() {}

    UUID id() { return id; }
    String email() { return email; }
    String name() { return name; }
    String passwordHash() { return passwordHash; }
    Role role() { return role; }
}
