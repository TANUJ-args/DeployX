package com.deployx.controlplane.dto;

import java.util.UUID;

public record ProjectRouteResponse(
        UUID projectId,
        String projectName,
        String subdomain,
        String hostname,
        String url,
        Integer activeHostPort,
        String upstream,
        String healthCheckPath,
        String routeId,
        boolean active,
        boolean caddySynced,
        String syncError
) {
}
