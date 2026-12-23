package com.krikbuzz.live.auth;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import javax.crypto.spec.SecretKeySpec;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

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

    // Use the correct signing key to isolate each claim check from signature verification.
    private String signedWith(Consumer<JwtClaimsSet.Builder> change) {
        var secret = new SecretKeySpec(Base64.getDecoder().decode(key), "HmacSHA256");
        var encoder = new NimbusJwtEncoder(new ImmutableSecret<>(secret));
        var claims = JwtClaimsSet.builder()
                .issuer("krikbuzz-live").audience(List.of("krikbuzz-api"))
                .subject(UUID.randomUUID().toString())
                .issuedAt(NOW.instant()).expiresAt(NOW.instant().plus(LIFE));
        change.accept(claims);
        var header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
    }

    private void assertRejected(Consumer<JwtClaimsSet.Builder> change) {
        var verifier = new Tokens(key, LIFE, NOW);
        String token = signedWith(change);
        assertThatThrownBy(() -> verifier.decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsFutureIssueTime() {
        assertRejected(claims -> claims.issuedAt(NOW.instant().plusSeconds(1)));
    }

    @Test
    void rejectsFutureNotBefore() {
        assertRejected(claims -> claims.notBefore(NOW.instant().plusSeconds(1)));
    }

    @Test
    void rejectsWrongIssuer() {
        assertRejected(claims -> claims.issuer("other-issuer"));
    }

    @Test
    void rejectsWrongAudience() {
        assertRejected(claims -> claims.audience(List.of("another-api")));
    }

    @Test
    void acceptsExpectedAudienceAlongsideAnotherAudience() {
        String token = signedWith(claims -> claims.audience(List.of("another-api", "krikbuzz-api")));
        assertThat(new Tokens(key, LIFE, NOW).decode(token).getAudience()).contains("krikbuzz-api");
    }

    @Test
    void rejectsExcessiveLifetimeEvenWhenRemainingTimeIsWithinLimit() {
        assertRejected(claims -> claims.issuedAt(NOW.instant().minusSeconds(1)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"iss", "aud", "sub", "exp", "iat"})
    void requiresExplicitClaims(String claim) {
        assertRejected(claims -> {
            // Spring's default claim converter may infer iat one second before exp.
            claims.expiresAt(NOW.instant().plusSeconds(1));
            claims.claims(values -> values.remove(claim));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-uuid", "1-2-3-4-5"})
    void rejectsMalformedSubjects(String subject) {
        assertRejected(claims -> claims.subject(subject));
    }

    @Test
    void fractionalLifetimeNeverRoundsUpBeyondConfiguredLimit() {
        var clock = Clock.offset(NOW, Duration.ofMillis(750));
        var tokens = new Tokens(key, Duration.ofMillis(1500), clock);
        var jwt = tokens.decode(tokens.issue(UUID.randomUUID()));
        assertThat(jwt.getExpiresAt()).isEqualTo(NOW.instant().plusSeconds(1));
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
        for (Duration invalid : List.of(Duration.ZERO, Duration.ofDays(1).plusSeconds(1))) {
            assertThatThrownBy(() -> new Tokens(key, invalid, NOW)).isInstanceOf(IllegalStateException.class);
        }
    }
}
