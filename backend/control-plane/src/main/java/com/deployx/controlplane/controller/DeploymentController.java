package com.deployx.controlplane.controller;

import com.deployx.controlplane.dto.CreateDeploymentRequest;
import com.deployx.controlplane.dto.DeploymentResponse;
import com.deployx.controlplane.service.DeploymentService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/deployments")
public class DeploymentController {

    private final DeploymentService deploymentService;

    public DeploymentController(DeploymentService deploymentService) {
        this.deploymentService = deploymentService;
    }

    @PostMapping
    public ResponseEntity<DeploymentResponse> createDeployment(
            @Valid @RequestBody CreateDeploymentRequest request) {
        DeploymentResponse created = deploymentService.createDeployment(request);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(created);
    }
}
