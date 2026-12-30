package com.arnav.model;

public record ExecutionRequest (
    String code,
    long memoryLimitMb,
    double cpuCores,
    long timeoutSeconds
) {}


