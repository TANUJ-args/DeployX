package com.deployx.controlplane.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;

public record LogBatchRequest(
        @NotNull(message = "lines is required")
        @Size(max = 1000, message = "lines batch must contain at most 1000 items")
        @Valid
        List<LogLineInput> lines,
        boolean done
) {
    public record LogLineInput(
            @NotNull(message = "sequence is required")
            @Min(value = 0, message = "sequence must be non-negative")
            Integer sequence,
            OffsetDateTime timestamp,
            @NotNull(message = "line is required")
            String line
    ) {
    }
}
