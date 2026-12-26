package com.krikbuzz.live.chat;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.UUID;

@Configuration
class ChatConfig {
    @Bean
    WebMvcConfigurer chatLimits(ChatRateLimit limit) {
        var interceptor = new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                if ("POST".equals(request.getMethod()) && request.getUserPrincipal() instanceof JwtAuthenticationToken jwt) {
                    int retry = limit.reserve(UUID.fromString(jwt.getToken().getSubject()));
                    if (retry > 0) {
                        response.setIntHeader("Retry-After", retry);
                        throw new ChatException.RateLimited();
                    }
                    if (request.getContentLengthLong() > 8192) throw new ChatException.Invalid();
                }
                return true;
            }
        };
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                registry.addInterceptor(interceptor).addPathPatterns("/api/matches/{id}/chat");
            }
        };
    }
}
