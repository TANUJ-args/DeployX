package com.deployx.controlplane.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record BuildJobMessage(
        String jobType,
        String deploymentId,
        String projectId,
        String projectName,
        String repoUrl,
        String branch,
        int containerPort,
        String imageTag,
        String subdomain,
        String healthCheckPath,
        String deployxYamlOverride
) {
}
