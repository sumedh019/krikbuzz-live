package com.krikbuzz.live.auth;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.MappedJwtClaimSetConverter;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;

import javax.crypto.spec.SecretKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

@Component
class Tokens implements JwtDecoder {
    private static final String ISSUER = "krikbuzz-live";
    private static final String AUDIENCE = "krikbuzz-api";
    private static final Pattern UUID_SUBJECT = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private final Clock clock;
    private final Duration lifetime;
    private final JwtEncoder encoder;
    private final NimbusJwtDecoder decoder;

    Tokens(@Value("${auth.jwt-secret}") String secret,
           @Value("${auth.token-lifetime}") Duration lifetime, Clock clock) {
        if (lifetime.compareTo(Duration.ofSeconds(1)) < 0 || lifetime.compareTo(Duration.ofDays(1)) > 0) {
            throw new IllegalStateException("JWT_LIFETIME must be between one second and one day");
        }
        this.clock = clock;
        this.lifetime = lifetime;
        var key = new SecretKeySpec(decodeKey(secret), "HmacSHA256");
        encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        var converter = MappedJwtClaimSetConverter.withDefaults(Map.of());
        decoder.setClaimSetConverter(claims -> {
            // Spring otherwise infers a missing iat from exp, bypassing the lifetime check.
            if (claims.get(JwtClaimNames.IAT) == null) {
                throw new BadJwtException("Missing issue time");
            }
            return converter.convert(claims);
        });
        var timestamps = new JwtTimestampValidator(Duration.ZERO);
        timestamps.setClock(clock);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(timestamps,
                new JwtIssuerValidator(ISSUER), this::validateClaims));
    }

    private static byte[] decodeKey(String secret) {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(secret);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalStateException("JWT_SECRET must be Base64");
        }
        if (bytes.length < 32 || secret.chars().distinct().count() < 12) {
            throw new IllegalStateException("JWT_SECRET requires at least 32 random bytes encoded as Base64");
        }
        return bytes;
    }

    String issue(UUID id) {
        // Nimbus serializes NumericDate in whole seconds. Use the same precision for both claims.
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        var claims = JwtClaimsSet.builder().issuer(ISSUER).audience(List.of(AUDIENCE))
                .subject(id.toString()).issuedAt(now).expiresAt(now.plusSeconds(lifetime.toSeconds())).build();
        var header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    @Override
    public Jwt decode(String token) {
        return decoder.decode(token);
    }

    private OAuth2TokenValidatorResult validateClaims(Jwt jwt) {
        Instant now = clock.instant();
        Instant issued = jwt.getIssuedAt();
        Instant expires = jwt.getExpiresAt();
        if (issued != null && !issued.isAfter(now) && expires != null && expires.isAfter(now)
                && Duration.between(issued, expires).compareTo(lifetime) <= 0
                && jwt.getAudience() != null && jwt.getAudience().contains(AUDIENCE)
                && jwt.getSubject() != null && UUID_SUBJECT.matcher(jwt.getSubject()).matches()) {
            return OAuth2TokenValidatorResult.success();
        }
        return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
    }
}
