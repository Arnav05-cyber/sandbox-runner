package com.arnav.model;

public record ExecutionResult(
        int exitCode,
        String stdout,
        String stderr,
        boolean timedOut,
        long durationMs,
        STATUS status
)  {}
