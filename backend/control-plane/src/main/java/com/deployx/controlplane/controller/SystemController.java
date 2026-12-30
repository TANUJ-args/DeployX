package com.deployx.controlplane.controller;

import com.deployx.controlplane.dto.SystemHealthResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/system")
public class SystemController {

    private final String applicationName;
    private final String version;

    public SystemController(
            @Value("${deployx.app.name:DeployX}") String applicationName,
            @Value("${deployx.app.version:0.1.0}") String version) {
        this.applicationName = applicationName;
        this.version = version;
    }

    @GetMapping("/health")
    public ResponseEntity<SystemHealthResponse> health() {
        return ResponseEntity.ok(new SystemHealthResponse(applicationName, "UP", version));
    }
}
