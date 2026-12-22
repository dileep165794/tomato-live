package com.tomatolive.common;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;

public record ErrorResponse(Body error) {
    public record Body(String code, String message, Map<String, Object> details, String timestamp) {}

    public static ErrorResponse of(String code, String message, Map<String, Object> details) {
        return new ErrorResponse(new Body(code, message, details,
                Instant.now().truncatedTo(ChronoUnit.SECONDS).toString()));
    }
}
