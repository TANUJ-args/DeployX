package com.deployx.controlplane.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.UUID;

public record LogIngestResponse(
        UUID deploymentId,
        int acceptedCount,
        boolean done
) {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LogStreamEvent(
            int sequence,
            String timestamp,
            String line,
            Boolean done
    ) {
        public static LogStreamEvent line(int sequence, String timestamp, String line) {
            return new LogStreamEvent(sequence, timestamp, line, null);
        }

        public static LogStreamEvent completed() {
            return new LogStreamEvent(-1, null, null, true);
        }
    }
}
