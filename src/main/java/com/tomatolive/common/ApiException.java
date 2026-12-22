package com.tomatolive.common;

import java.util.Map;

/** Carries an HTTP status plus the machine-readable code of the error envelope. */
public class ApiException extends RuntimeException {
    private final int status;
    private final String code;
    private final transient Map<String, Object> details;

    public ApiException(int status, String code, String message) {
        this(status, code, message, Map.of());
    }

    public ApiException(int status, String code, String message, Map<String, Object> details) {
        super(message);
        this.status = status;
        this.code = code;
        this.details = details;
    }

    public int status() { return status; }
    public String code() { return code; }
    public Map<String, Object> details() { return details == null ? Map.of() : details; }

    public static ApiException badRequest(String message) { return new ApiException(400, "VALIDATION_ERROR", message); }
    public static ApiException unauthorized(String code, String message) { return new ApiException(401, code, message); }
    public static ApiException forbidden() { return new ApiException(403, "FORBIDDEN", "You do not have access to this resource"); }
    public static ApiException notFound(String what) { return new ApiException(404, "NOT_FOUND", what + " not found"); }
    public static ApiException conflict(String code, String message) { return new ApiException(409, code, message); }
}
