package com.deployx.controlplane.service;

import com.deployx.controlplane.dto.BuildJobMessage;
import com.deployx.controlplane.dto.CreateDeploymentRequest;
import com.deployx.controlplane.dto.DeploymentResponse;
import com.deployx.controlplane.dto.DeploymentStatusUpdateRequest;
import com.deployx.controlplane.entity.Deployment;
import com.deployx.controlplane.entity.Project;
import com.deployx.controlplane.exception.InvalidDeploymentStateException;
import com.deployx.controlplane.exception.ResourceNotFoundException;
import com.deployx.controlplane.repository.DeploymentRepository;
import com.deployx.controlplane.repository.ProjectRepository;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DeploymentService {

    private static final String STATUS_QUEUED = "QUEUED";
    private static final String JOB_TYPE_ROLLBACK = "ROLLBACK";
    private static final Set<String> TERMINAL_STATUSES = Set.of("LIVE", "FAILED");

    private final ProjectRepository projectRepository;
    private final DeploymentRepository deploymentRepository;
    private final BuildJobPublisher buildJobPublisher;
    private final ProjectRoutingService projectRoutingService;
    private final DeploymentLogService deploymentLogService;

    public DeploymentService(
            ProjectRepository projectRepository,
            DeploymentRepository deploymentRepository,
            BuildJobPublisher buildJobPublisher,
            ProjectRoutingService projectRoutingService,
            DeploymentLogService deploymentLogService) {
        this.projectRepository = projectRepository;
        this.deploymentRepository = deploymentRepository;
        this.buildJobPublisher = buildJobPublisher;
        this.projectRoutingService = projectRoutingService;
        this.deploymentLogService = deploymentLogService;
    }

    @Transactional
    public DeploymentResponse createDeployment(CreateDeploymentRequest request) {
        Project project = projectRepository.findById(request.projectId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Project not found: " + request.projectId()));

        UUID deploymentId = UUID.randomUUID();
        String imageTag = buildImageTag(project.getName(), deploymentId);

        Deployment deployment = new Deployment(deploymentId, project, STATUS_QUEUED, imageTag);
        Deployment saved = deploymentRepository.saveAndFlush(deployment);

        BuildJobMessage jobMessage = new BuildJobMessage(
                null,
                saved.getId().toString(),
                project.getId().toString(),
                project.getName(),
                project.getRepoUrl(),
                project.getBranch(),
                project.getContainerPort(),
                saved.getImageTag(),
                project.getSubdomain(),
                project.getHealthCheckPath(),
                project.getDeployxConfigJson()
        );
        buildJobPublisher.publish(jobMessage);

        return DeploymentResponse.from(saved);
    }

    @Transactional
    public DeploymentResponse rollbackDeployment(UUID targetDeploymentId) {
        Deployment target = deploymentRepository.findById(targetDeploymentId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Deployment not found: " + targetDeploymentId));

        if (target.getImageTag() == null || target.getImageTag().isBlank()) {
            throw new InvalidDeploymentStateException(
                    "Deployment " + targetDeploymentId + " has no imageTag to roll back to");
        }
        boolean wasHealthy = "LIVE".equals(target.getStatus()) || target.getActiveHostPort() != null;
        if (!wasHealthy) {
            throw new InvalidDeploymentStateException(
                    "Deployment " + targetDeploymentId + " is not eligible for rollback (status: "
                            + target.getStatus() + ")");
        }

        Project project = target.getProject();
        UUID rollbackDeploymentId = UUID.randomUUID();
        Deployment rollback = new Deployment(
                rollbackDeploymentId,
                project,
                STATUS_QUEUED,
                target.getImageTag()
        );
        Deployment saved = deploymentRepository.saveAndFlush(rollback);

        BuildJobMessage jobMessage = new BuildJobMessage(
                JOB_TYPE_ROLLBACK,
                saved.getId().toString(),
                project.getId().toString(),
                project.getName(),
                project.getRepoUrl(),
                project.getBranch(),
                project.getContainerPort(),
                saved.getImageTag(),
                project.getSubdomain(),
                project.getHealthCheckPath(),
                project.getDeployxConfigJson()
        );
        buildJobPublisher.publish(jobMessage);

        return DeploymentResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public List<DeploymentResponse> listProjectDeployments(UUID projectId) {
        if (!projectRepository.existsById(projectId)) {
            throw new ResourceNotFoundException("Project not found: " + projectId);
        }
        return deploymentRepository.findByProjectIdOrderByCreatedAtDesc(projectId)
                .stream()
                .map(DeploymentResponse::from)
                .toList();
    }

    @Transactional
    public DeploymentResponse updateStatus(UUID deploymentId, DeploymentStatusUpdateRequest request) {
        Deployment deployment = deploymentRepository.findById(deploymentId)
                .orElseThrow(() -> new ResourceNotFoundException("Deployment not found: " + deploymentId));

        String normalizedStatus = request.status().trim().toUpperCase(Locale.ROOT);
        deployment.setStatus(normalizedStatus);
        if (request.assignedPort() != null) {
            deployment.setActiveHostPort(request.assignedPort());
        }
        if ("LIVE".equals(normalizedStatus) && request.errorMessage() == null) {
            deployment.setErrorMessage(null);
        } else if (request.errorMessage() != null) {
            deployment.setErrorMessage(request.errorMessage());
        }

        Deployment saved = deploymentRepository.saveAndFlush(deployment);

        if ("LIVE".equals(normalizedStatus) && saved.getActiveHostPort() != null) {
            projectRoutingService.activateRoute(saved.getProject(), saved.getActiveHostPort());
        }
        if (TERMINAL_STATUSES.contains(normalizedStatus)) {
            deploymentLogService.notifyComplete(saved.getId());
        }

        return DeploymentResponse.from(saved);
    }

    static String buildImageTag(String projectName, UUID deploymentId) {
        String sanitized = projectName
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9._-]+", "-")
                .replaceAll("^[-._]+|[-._]+$", "");
        if (sanitized.isEmpty()) {
            sanitized = "app";
        }
        String shortId = deploymentId.toString().substring(0, 8);
        return "deployx/" + sanitized + ":" + shortId;
    }
}
