package com.krikbuzz.live.auth;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.JwtException;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TokensTest {
    private static final Clock NOW = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final Duration LIFE = Duration.ofMinutes(10);
    private final String key = randomSecret();

    private static String randomSecret() {
        return Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(32));
    }

    @Test
    void verifiesIdentityAndRejectsAtExpirationAndBeforeIssue() {
        var issuer = new Tokens(key, LIFE, NOW);
        UUID id = UUID.randomUUID();
        String encoded = issuer.issue(id);
        var verified = issuer.decode(encoded);
        assertThat(verified.getSubject()).isEqualTo(id.toString());
        assertThat(verified.getIssuedAt()).isEqualTo(NOW.instant());
        assertThat(verified.getExpiresAt()).isEqualTo(NOW.instant().plus(LIFE));
        for (Duration offset : new Duration[]{LIFE, Duration.ofSeconds(-1)}) {
            var verifier = new Tokens(key, LIFE, Clock.offset(NOW, offset));
            assertThatThrownBy(() -> verifier.decode(encoded)).isInstanceOf(JwtException.class);
        }
    }

    @Test
    void rejectsWrongKeyAndModifiedSignature() {
        var issuer = new Tokens(key, LIFE, NOW);
        String encoded = issuer.issue(UUID.randomUUID());
        var other = new Tokens(randomSecret(), LIFE, NOW);
        assertThatThrownBy(() -> other.decode(encoded)).isInstanceOf(JwtException.class);
        int signature = encoded.lastIndexOf('.') + 1;
        String tampered = encoded.substring(0, signature) + (encoded.charAt(signature) == 'A' ? 'B' : 'A')
                + encoded.substring(signature + 1);
        assertThatThrownBy(() -> issuer.decode(tampered)).isInstanceOf(JwtException.class);
    }

    @Test
    void failsClosedForMissingWeakOrMalformedKeysAndInvalidLifetime() {
        for (String weak : new String[]{"", "invalid!", "A".repeat(48), key.substring(0, 24)}) {
            assertThatThrownBy(() -> new Tokens(weak, LIFE, NOW)).isInstanceOf(IllegalStateException.class);
        }
        assertThatThrownBy(() -> new Tokens(key, Duration.ZERO, NOW)).isInstanceOf(IllegalStateException.class);
    }
}
