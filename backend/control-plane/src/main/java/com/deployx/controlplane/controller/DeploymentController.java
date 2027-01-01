package com.deployx.controlplane.controller;

import com.deployx.controlplane.dto.CreateDeploymentRequest;
import com.deployx.controlplane.dto.DeploymentResponse;
import com.deployx.controlplane.dto.LogBatchRequest;
import com.deployx.controlplane.dto.LogIngestResponse;
import com.deployx.controlplane.service.DeploymentLogService;
import com.deployx.controlplane.service.DeploymentService;
import com.deployx.controlplane.service.InternalRequestGuard;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/v1/deployments")
public class DeploymentController {

    private final DeploymentService deploymentService;
    private final DeploymentLogService deploymentLogService;
    private final InternalRequestGuard internalRequestGuard;

    public DeploymentController(
            DeploymentService deploymentService,
            DeploymentLogService deploymentLogService,
            InternalRequestGuard internalRequestGuard) {
        this.deploymentService = deploymentService;
        this.deploymentLogService = deploymentLogService;
        this.internalRequestGuard = internalRequestGuard;
    }

    @PostMapping
    public ResponseEntity<DeploymentResponse> createDeployment(
            @Valid @RequestBody CreateDeploymentRequest request) {
        DeploymentResponse created = deploymentService.createDeployment(request);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(created);
    }

    @PostMapping("/{deploymentId}/rollback")
    public ResponseEntity<DeploymentResponse> rollbackDeployment(@PathVariable UUID deploymentId) {
        DeploymentResponse queued = deploymentService.rollbackDeployment(deploymentId);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(queued);
    }

    @PostMapping("/{id}/logs")
    public ResponseEntity<LogIngestResponse> ingestLogs(
            @PathVariable UUID id,
            @Valid @RequestBody LogBatchRequest request,
            HttpServletRequest servletRequest) {
        internalRequestGuard.requireAuthorized(servletRequest);
        LogIngestResponse response = deploymentLogService.ingest(id, request);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(response);
    }

    @GetMapping(value = "/{id}/logs/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamLogs(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "-1") int fromSequence) {
        return deploymentLogService.streamLogs(id, fromSequence);
    }
}
