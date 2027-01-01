package com.deployx.controlplane.controller;

import com.deployx.controlplane.service.InternalRequestGuard;
import com.deployx.controlplane.service.ProjectEnvVarService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/projects")
public class InternalProjectController {

    private final ProjectEnvVarService projectEnvVarService;
    private final InternalRequestGuard internalRequestGuard;

    public InternalProjectController(
            ProjectEnvVarService projectEnvVarService,
            InternalRequestGuard internalRequestGuard) {
        this.projectEnvVarService = projectEnvVarService;
        this.internalRequestGuard = internalRequestGuard;
    }

    @GetMapping("/{id}/env")
    public ResponseEntity<Map<String, String>> getDecryptedEnv(
            @PathVariable UUID id,
            HttpServletRequest servletRequest) {
        internalRequestGuard.requireAuthorized(servletRequest);
        return ResponseEntity.ok(projectEnvVarService.getDecryptedMap(id));
    }
}
