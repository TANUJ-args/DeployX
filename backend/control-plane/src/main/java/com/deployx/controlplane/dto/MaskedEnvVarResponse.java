package com.deployx.controlplane.dto;

import com.deployx.controlplane.entity.ProjectEnvVar;
import java.time.OffsetDateTime;

public record MaskedEnvVarResponse(
        String key,
        String value,
        OffsetDateTime updatedAt
) {
    public static final String MASK = "••••••";

    public static MaskedEnvVarResponse from(ProjectEnvVar envVar) {
        return new MaskedEnvVarResponse(envVar.getKey(), MASK, envVar.getUpdatedAt());
    }
}
