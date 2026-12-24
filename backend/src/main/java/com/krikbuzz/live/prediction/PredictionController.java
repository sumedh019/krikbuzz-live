package com.krikbuzz.live.prediction;

import com.fasterxml.jackson.databind.JsonNode;
import com.krikbuzz.live.prediction.PredictionService.Pick;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/matches/{id}")
class PredictionController {
    // Preserve JSON number types so fractional innings and overs cannot be silently truncated.
    record Request(JsonNode innings, JsonNode over, @NotNull @Pattern(regexp = "0-5|6-10|11[+]") String bucket,
                   JsonNode matchCycleId) {
        private static boolean inRange(JsonNode number, long max) {
            return number != null && number.isIntegralNumber() && number.canConvertToLong()
                    && number.longValue() >= 1 && number.longValue() <= max;
        }

        @AssertTrue
        public boolean isValidWindow() {
            return inRange(innings, 2) && inRange(over, 20)
                    && (matchCycleId == null || inRange(matchCycleId, Long.MAX_VALUE));
        }

        Pick pick() {
            return new Pick(innings.intValue(), over.intValue(), bucket,
                    matchCycleId == null ? null : matchCycleId.longValue());
        }
    }

    private final PredictionService predictions;

    PredictionController(PredictionService predictions) {
        this.predictions = predictions;
    }

    @PostMapping("/predictions")
    PredictionService.Prediction submit(@PathVariable String id, @AuthenticationPrincipal Jwt jwt,
                                         @Valid @RequestBody Request request) {
        return predictions.submit(id, UUID.fromString(jwt.getSubject()), request.pick());
    }

    @GetMapping("/predictions")
    PredictionService.State state(@PathVariable String id, @AuthenticationPrincipal Jwt jwt) {
        return predictions.state(id, jwt == null ? null : UUID.fromString(jwt.getSubject()));
    }

    @GetMapping("/leaderboard")
    PredictionService.Board board(@PathVariable String id, @AuthenticationPrincipal Jwt jwt) {
        return predictions.leaderboard(id, jwt == null ? null : UUID.fromString(jwt.getSubject()));
    }
}
