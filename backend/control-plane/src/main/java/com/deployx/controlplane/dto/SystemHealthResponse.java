package com.deployx.controlplane.dto;

public record SystemHealthResponse(
        String application,
        String status,
        String version
) {
}
