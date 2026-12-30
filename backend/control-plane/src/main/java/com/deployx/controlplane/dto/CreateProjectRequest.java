package com.deployx.controlplane.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateProjectRequest(
        @NotBlank(message = "name is required")
        @Size(max = 100, message = "name must be at most 100 characters")
        @Pattern(
                regexp = "^[a-z0-9]+(?:-[a-z0-9]+)*$",
                message = "name must use only lowercase letters, digits, and single hyphens (no leading/trailing hyphens)"
        )
        String name,

        @NotBlank(message = "repoUrl is required")
        @Size(max = 500, message = "repoUrl must be at most 500 characters")
        @Pattern(regexp = "^https?://.+", message = "repoUrl must start with http:// or https://")
        String repoUrl,

        @Size(max = 100, message = "branch must be at most 100 characters")
        String branch,

        @NotNull(message = "containerPort is required")
        @Min(value = 1, message = "containerPort must be between 1 and 65535")
        @Max(value = 65535, message = "containerPort must be between 1 and 65535")
        Integer containerPort
) {
}
