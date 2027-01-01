package com.deployx.controlplane.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

public record UpsertEnvVarsRequest(
        @NotNull(message = "vars is required")
        @Size(max = 200, message = "at most 200 environment variables can be upserted per request")
        @Valid
        List<EnvVarInput> vars
) {
    public record EnvVarInput(
            @NotBlank(message = "key is required")
            @Size(max = 255, message = "key must be at most 255 characters")
            @Pattern(
                    regexp = "^[A-Za-z_][A-Za-z0-9_]*$",
                    message = "key must start with a letter or underscore and contain only letters, digits, or underscores"
            )
            String key,

            @NotNull(message = "value is required")
            @Size(max = 8192, message = "value must be at most 8192 characters")
            String value
    ) {
    }
}
