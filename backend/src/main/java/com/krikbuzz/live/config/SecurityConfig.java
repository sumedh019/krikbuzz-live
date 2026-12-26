package com.krikbuzz.live.config;

import com.krikbuzz.live.common.ApiErrors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;

import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;

@Configuration
public class SecurityConfig {
    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, ApiErrors errors, JwtAuthenticationConverter converter)
            throws Exception {
        AuthenticationEntryPoint unauthorized = (request, response, cause) -> errors.unauthorized(response);
        AccessDeniedHandler forbidden = (request, response, cause) -> errors.forbidden(response);
        return http
                // Only explicit Authorization headers authenticate requests. There are no login cookies.
                .csrf(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(rules -> rules
                        .requestMatchers(GET, "/api/health", "/internal/ready", "/api/matches", "/api/matches/{id}/balls",
                                "/api/matches/{id}/leaderboard", "/api/matches/{id}/predictions",
                                "/api/matches/{id}/chat", "/ws").permitAll()
                        .requestMatchers(POST, "/api/auth/signup", "/api/auth/login").permitAll()
                        .requestMatchers(POST, "/api/matches/{id}/predictions", "/api/matches/{id}/chat",
                                "/api/matches/{id}/ask").authenticated()
                        .requestMatchers(POST, "/api/matches/{id}/simulate").hasRole("ADMIN")
                        .anyRequest().denyAll())
                .exceptionHandling(e -> e.authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden))
                .oauth2ResourceServer(o -> o.authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden)
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(converter)))
                .build();
    }
}
