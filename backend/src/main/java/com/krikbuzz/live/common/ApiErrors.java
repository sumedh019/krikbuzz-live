package com.krikbuzz.live.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.live.auth.EmailConflictException;
import com.krikbuzz.live.ai.AiProvider;
import com.krikbuzz.live.chat.ChatException;
import com.krikbuzz.live.prediction.PredictionConflict;
import com.krikbuzz.live.match.MatchNotFoundException;
import com.krikbuzz.live.match.InvalidCursorException;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.io.IOException;

@RestControllerAdvice
public class ApiErrors {
    record ErrorBody(String error) {}

    private final ObjectMapper mapper;

    public ApiErrors(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
            InvalidCursorException.class})
    ResponseEntity<ErrorBody> invalidRequest() {
        return ResponseEntity.badRequest().body(new ErrorBody("Invalid request"));
    }

    @ExceptionHandler(ChatException.Invalid.class)
    ResponseEntity<ErrorBody> invalidChat() {
        return ResponseEntity.badRequest().body(new ErrorBody("Invalid chat message or pagination"));
    }

    @ExceptionHandler(ChatException.RateLimited.class)
    ResponseEntity<ErrorBody> rateLimit() {
        return ResponseEntity.status(429).body(new ErrorBody("Five chat attempts per ten seconds. Please wait."));
    }

    @ExceptionHandler(AiProvider.Blocked.class)
    ResponseEntity<ErrorBody> blocked() {
        return ResponseEntity.status(422).body(new ErrorBody("Message blocked by moderation. Please rephrase."));
    }

    @ExceptionHandler(AiProvider.Unavailable.class)
    ResponseEntity<ErrorBody> unavailable() {
        return ResponseEntity.status(503).body(new ErrorBody("Moderation unavailable. Message not sent."));
    }

    @ExceptionHandler(MatchNotFoundException.class)
    ResponseEntity<ErrorBody> unknownMatch() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new ErrorBody("Unknown match"));
    }

    @ExceptionHandler(PredictionConflict.class)
    ResponseEntity<ErrorBody> predictionConflict(PredictionConflict conflict) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new ErrorBody(conflict.getMessage()));
    }

    @ExceptionHandler(EmailConflictException.class)
    ResponseEntity<ErrorBody> duplicate() {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new ErrorBody("Email already registered"));
    }

    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<ErrorBody> invalidCredentials() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(new ErrorBody("Invalid email or password"));
    }

    public void unauthorized(HttpServletResponse response) throws IOException {
        response.setHeader("WWW-Authenticate", "Bearer");
        write(response, HttpStatus.UNAUTHORIZED, "Authentication required");
    }

    public void forbidden(HttpServletResponse response) throws IOException {
        write(response, HttpStatus.FORBIDDEN, "Access denied");
    }

    private void write(HttpServletResponse response, HttpStatus status, String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        mapper.writeValue(response.getOutputStream(), new ErrorBody(message));
    }
}
