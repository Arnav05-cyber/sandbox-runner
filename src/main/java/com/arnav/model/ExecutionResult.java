package com.arnav.model;

public record ExecutionResult(
        int stdout,
        String sterr,
        String exitCode,
        boolean status,
        long durationMs,
        STATUS status
)  {}
