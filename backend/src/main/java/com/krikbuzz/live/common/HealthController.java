package com.krikbuzz.live.common;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class HealthController {
    record HealthResponse(String status) {}

    @GetMapping("/api/health")
    HealthResponse health() {
        return new HealthResponse("ok");
    }
}
