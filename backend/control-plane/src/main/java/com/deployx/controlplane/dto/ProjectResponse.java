package com.deployx.controlplane.dto;

import com.deployx.controlplane.entity.Project;
import java.time.OffsetDateTime;
import java.util.UUID;

public record ProjectResponse(
        UUID id,
        String name,
        String subdomain,
        String repoUrl,
        String branch,
        Integer containerPort,
        String healthCheckPath,
        String deployxConfigJson,
        OffsetDateTime createdAt
) {
    public static ProjectResponse from(Project project) {
        return new ProjectResponse(
                project.getId(),
                project.getName(),
                project.getSubdomain(),
                project.getRepoUrl(),
                project.getBranch(),
                project.getContainerPort(),
                project.getHealthCheckPath(),
                project.getDeployxConfigJson(),
                project.getCreatedAt()
        );
    }
}
