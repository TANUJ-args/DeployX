package com.deployx.controlplane.controller;

import com.deployx.controlplane.dto.DeploymentResponse;
import com.deployx.controlplane.dto.DeploymentStatusUpdateRequest;
import com.deployx.controlplane.service.DeploymentService;
import com.deployx.controlplane.service.InternalRequestGuard;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/deployments")
public class InternalDeploymentController {

    private final DeploymentService deploymentService;
    private final InternalRequestGuard internalRequestGuard;

    public InternalDeploymentController(
            DeploymentService deploymentService,
            InternalRequestGuard internalRequestGuard) {
        this.deploymentService = deploymentService;
        this.internalRequestGuard = internalRequestGuard;
    }

    @PatchMapping("/{deploymentId}/status")
    public ResponseEntity<DeploymentResponse> updateDeploymentStatus(
            @PathVariable UUID deploymentId,
            @Valid @RequestBody DeploymentStatusUpdateRequest request,
            HttpServletRequest servletRequest) {
        internalRequestGuard.requireAuthorized(servletRequest);
        return ResponseEntity.ok(deploymentService.updateStatus(deploymentId, request));
    }
}
