package com.deployx.controlplane.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record DeploymentStatusUpdateRequest(
        @NotBlank(message = "status is required")
        @Size(max = 30, message = "status must be at most 30 characters")
        String status,

        @Min(value = 1, message = "assignedPort must be between 1 and 65535")
        @Max(value = 65535, message = "assignedPort must be between 1 and 65535")
        Integer assignedPort,

        String imageDigest,
        String errorMessage
) {
}
