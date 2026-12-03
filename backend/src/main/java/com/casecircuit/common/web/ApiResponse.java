package com.casecircuit.common.web;

public record ApiResponse<T>(T data, Meta meta) {

    public static <T> ApiResponse<T> of(T data, String requestId) {
        return new ApiResponse<>(data, new Meta(requestId));
    }

    public record Meta(String requestId) {}
}
