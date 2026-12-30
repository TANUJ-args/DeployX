package com.deployx.controlplane.dto;

public record BuildJobMessage(
        String deploymentId,
        String projectId,
        String projectName,
        String repoUrl,
        String branch,
        int containerPort,
        String imageTag
) {
}
