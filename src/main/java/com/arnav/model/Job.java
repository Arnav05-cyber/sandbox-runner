package com.arnav.model;

import java.time.Instant;
import java.util.UUID;


public record Job(
        UUID id,
        String code,
        long memoryLimitMb,
        double cpuCores,
        long timeoutSeconds,
        STATUS status,
        String stdout,
        String stderr,
        Integer exitCode,
        Long durationMs,
        Instant createdAt,
        Instant startedAt,
        Instant finishedAt
) {}