package com.casecircuit.common.web;

import org.springframework.http.HttpStatus;

public class ApiFailure extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    public ApiFailure(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }

    public static ApiFailure invalid(String detail) {
        return new ApiFailure(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", detail);
    }

    public static ApiFailure missing() {
        return new ApiFailure(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "The requested resource is unavailable.");
    }

    public static ApiFailure denied() {
        return new ApiFailure(HttpStatus.FORBIDDEN, "FORBIDDEN", "Access is denied.");
    }

    public static ApiFailure conflict(String code, String message) {
        return new ApiFailure(HttpStatus.CONFLICT, code, message);
    }
}
