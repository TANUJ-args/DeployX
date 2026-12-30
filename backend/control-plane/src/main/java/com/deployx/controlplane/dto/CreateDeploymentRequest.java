package com.deployx.controlplane.dto;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record CreateDeploymentRequest(
        @NotNull(message = "projectId is required")
        UUID projectId
) {
}
