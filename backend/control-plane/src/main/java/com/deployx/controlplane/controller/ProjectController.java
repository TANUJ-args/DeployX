package com.deployx.controlplane.controller;

import com.deployx.controlplane.dto.CreateProjectRequest;
import com.deployx.controlplane.dto.DeploymentResponse;
import com.deployx.controlplane.dto.MaskedEnvVarResponse;
import com.deployx.controlplane.dto.ProjectResponse;
import com.deployx.controlplane.dto.ProjectRouteResponse;
import com.deployx.controlplane.dto.UpsertEnvVarsRequest;
import com.deployx.controlplane.service.DeploymentService;
import com.deployx.controlplane.service.ProjectEnvVarService;
import com.deployx.controlplane.service.ProjectRoutingService;
import com.deployx.controlplane.service.ProjectService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/projects")
public class ProjectController {

    private final ProjectService projectService;
    private final ProjectRoutingService projectRoutingService;
    private final DeploymentService deploymentService;
    private final ProjectEnvVarService projectEnvVarService;

    public ProjectController(
            ProjectService projectService,
            ProjectRoutingService projectRoutingService,
            DeploymentService deploymentService,
            ProjectEnvVarService projectEnvVarService) {
        this.projectService = projectService;
        this.projectRoutingService = projectRoutingService;
        this.deploymentService = deploymentService;
        this.projectEnvVarService = projectEnvVarService;
    }

    @PostMapping
    public ResponseEntity<ProjectResponse> createProject(@Valid @RequestBody CreateProjectRequest request) {
        ProjectResponse created = projectService.createProject(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping
    public ResponseEntity<List<ProjectResponse>> listProjects() {
        return ResponseEntity.ok(projectService.listProjects());
    }

    @GetMapping("/{id}/deployments")
    public ResponseEntity<List<DeploymentResponse>> listProjectDeployments(@PathVariable UUID id) {
        return ResponseEntity.ok(deploymentService.listProjectDeployments(id));
    }

    @GetMapping("/{id}/route")
    public ResponseEntity<ProjectRouteResponse> getProjectRoute(@PathVariable UUID id) {
        return ResponseEntity.ok(projectRoutingService.getProjectRoute(id));
    }

    @GetMapping("/{id}/env")
    public ResponseEntity<List<MaskedEnvVarResponse>> listProjectEnvVars(@PathVariable UUID id) {
        return ResponseEntity.ok(projectEnvVarService.listMasked(id));
    }

    @PutMapping("/{id}/env")
    public ResponseEntity<List<MaskedEnvVarResponse>> upsertProjectEnvVars(
            @PathVariable UUID id,
            @Valid @RequestBody UpsertEnvVarsRequest request) {
        return ResponseEntity.ok(projectEnvVarService.upsert(id, request));
    }

    @DeleteMapping("/{id}/env/{key}")
    public ResponseEntity<Void> deleteProjectEnvVar(
            @PathVariable UUID id,
            @PathVariable String key) {
        projectEnvVarService.delete(id, key);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteProject(@PathVariable UUID id) {
        projectService.deleteProject(id);
        return ResponseEntity.noContent().build();
    }
}
