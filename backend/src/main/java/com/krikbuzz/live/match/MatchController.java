package com.krikbuzz.live.match;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;

@RestController
@RequestMapping("/api/matches")
class MatchController {
    private final MatchService matches;
    private final ObjectMapper json;

    MatchController(MatchService matches, ObjectMapper json) {
        this.matches = matches;
        this.json = json;
    }

    @GetMapping
    List<MatchService.MatchView> list() {
        return matches.matches();
    }

    @GetMapping("/{id}/balls")
    void balls(@PathVariable String id, @RequestParam(required = false) String since,
               HttpServletResponse response) throws IOException {
        long cursor = parseCursor(since);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        var output = json.getFactory().createGenerator(response.getOutputStream());
        output.writeStartObject();
        output.writeArrayFieldStart("balls");
        matches.replay(id, cursor, payload -> {
            try {
                output.writeRawValue(payload);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        output.writeEndArray();
        output.writeEndObject();
        output.flush();
    }

    private long parseCursor(String value) {
        if (value == null) return 0;
        try {
            if (value.matches("[0-9]+")) return Long.parseLong(value);
        } catch (NumberFormatException overflow) {
            // Out-of-range cursors are rejected like negative and non-integer values.
        }
        throw new InvalidCursorException();
    }

    @PostMapping("/{id}/simulate")
    BallEvent simulate(@PathVariable String id) {
        return matches.advance(id, false);
    }
}
