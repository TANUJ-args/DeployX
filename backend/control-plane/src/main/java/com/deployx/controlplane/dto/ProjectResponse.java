package com.deployx.controlplane.dto;

import com.deployx.controlplane.entity.Project;
import java.time.OffsetDateTime;
import java.util.UUID;

public record ProjectResponse(
        UUID id,
        String name,
        String repoUrl,
        String branch,
        Integer containerPort,
        OffsetDateTime createdAt
) {
    public static ProjectResponse from(Project project) {
        return new ProjectResponse(
                project.getId(),
                project.getName(),
                project.getRepoUrl(),
                project.getBranch(),
                project.getContainerPort(),
                project.getCreatedAt()
        );
    }
}
