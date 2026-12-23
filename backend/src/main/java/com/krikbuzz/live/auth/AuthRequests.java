package com.krikbuzz.live.auth;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

final class AuthRequests {
    private AuthRequests() {}

    private static String normalize(String email) {
        return email == null ? null : email.strip().toLowerCase(Locale.ROOT);
    }

    static boolean fitsBcrypt(String password) {
        return password.length() <= 72 && password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    record Signup(@NotBlank @Email @Pattern(regexp = "[^\\p{Cntrl}]+") @Size(max = 254) String email,
                  @NotBlank String password,
                  @NotBlank @Size(max = 100) @Pattern(regexp = "[^\\p{Cntrl}]+") String name) {
        Signup {
            email = normalize(email);
            name = name == null ? null : name.strip();
        }

        @AssertTrue
        @JsonIgnore
        public boolean isPasswordValid() {
            return password != null && fitsBcrypt(password)
                    && password.codePointCount(0, password.length()) >= 8;
        }

        @Override
        public String toString() { return "Signup[redacted]"; }
    }

    record Login(@NotBlank @Email @Pattern(regexp = "[^\\p{Cntrl}]+") @Size(max = 254) String email,
                 @NotBlank String password) {
        Login {
            email = normalize(email);
        }

        @Override
        public String toString() { return "Login[redacted]"; }
    }
}
