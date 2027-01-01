package com.deployx.controlplane.dto;

import com.deployx.controlplane.entity.Deployment;
import java.time.OffsetDateTime;
import java.util.UUID;

public record DeploymentResponse(
        UUID id,
        UUID projectId,
        String status,
        String imageTag,
        Integer activeHostPort,
        String errorMessage,
        OffsetDateTime createdAt
) {
    public static DeploymentResponse from(Deployment deployment) {
        return new DeploymentResponse(
                deployment.getId(),
                deployment.getProject().getId(),
                deployment.getStatus(),
                deployment.getImageTag(),
                deployment.getActiveHostPort(),
                deployment.getErrorMessage(),
                deployment.getCreatedAt()
        );
    }
}
