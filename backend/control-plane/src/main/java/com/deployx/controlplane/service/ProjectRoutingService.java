package com.deployx.controlplane.service;

import com.deployx.controlplane.dto.ProjectRouteResponse;
import com.deployx.controlplane.entity.Deployment;
import com.deployx.controlplane.entity.Project;
import com.deployx.controlplane.exception.CaddyIntegrationException;
import com.deployx.controlplane.exception.ResourceNotFoundException;
import com.deployx.controlplane.repository.DeploymentRepository;
import com.deployx.controlplane.repository.ProjectRepository;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProjectRoutingService {

    private static final Logger log = LoggerFactory.getLogger(ProjectRoutingService.class);

    private final ProjectRepository projectRepository;
    private final DeploymentRepository deploymentRepository;
    private final CaddyAdminClient caddyAdminClient;
    private final String baseDomain;
    private final String targetHost;
    private final String publicScheme;

    public ProjectRoutingService(
            ProjectRepository projectRepository,
            DeploymentRepository deploymentRepository,
            CaddyAdminClient caddyAdminClient,
            @Value("${deployx.routing.base-domain:localhost}") String baseDomain,
            @Value("${deployx.routing.target-host:host.docker.internal}") String targetHost,
            @Value("${deployx.routing.public-scheme:http}") String publicScheme) {
        this.projectRepository = projectRepository;
        this.deploymentRepository = deploymentRepository;
        this.caddyAdminClient = caddyAdminClient;
        this.baseDomain = baseDomain;
        this.targetHost = targetHost;
        this.publicScheme = publicScheme;
    }

    public String routeIdFor(UUID projectId) {
        return "deployx-project-" + projectId;
    }

    public String hostnameFor(Project project) {
        return project.getSubdomain() + "." + baseDomain;
    }

    public String upstreamFor(int hostPort) {
        return targetHost + ":" + hostPort;
    }

    public void activateRoute(Project project, int hostPort) {
        String routeId = routeIdFor(project.getId());
        String hostname = hostnameFor(project);
        String upstream = upstreamFor(hostPort);
        caddyAdminClient.upsertRoute(routeId, hostname, upstream);
        log.info("Registered Caddy route {} -> {} ({})", hostname, upstream, routeId);
    }

    public void removeRoute(Project project) {
        caddyAdminClient.removeRoute(routeIdFor(project.getId()));
    }

    @Transactional(readOnly = true)
    public ProjectRouteResponse getProjectRoute(UUID projectId) {
        Project project = projectRepository.findById(projectId)
                .orElseThrow(() -> new ResourceNotFoundException("Project not found: " + projectId));

        Optional<Deployment> activeDeployment =
                deploymentRepository.findFirstByProjectIdAndActiveHostPortIsNotNullOrderByCreatedAtDesc(projectId);

        String routeId = routeIdFor(project.getId());
        String hostname = hostnameFor(project);
        String url = publicScheme + "://" + hostname;
        Integer activeHostPort = activeDeployment.map(Deployment::getActiveHostPort).orElse(null);
        String upstream = activeHostPort != null ? upstreamFor(activeHostPort) : null;

        boolean active = false;
        boolean caddySynced = false;
        String syncError = null;
        try {
            Optional<JsonNode> caddyRoute = caddyAdminClient.getRoute(routeId);
            caddySynced = true;
            active = caddyRoute.isPresent();
        } catch (CaddyIntegrationException ex) {
            syncError = ex.getMessage();
            log.warn("Could not query Caddy route {} for project {}: {}", routeId, projectId, ex.getMessage());
        }

        return new ProjectRouteResponse(
                project.getId(),
                project.getName(),
                project.getSubdomain(),
                hostname,
                url,
                activeHostPort,
                upstream,
                project.getHealthCheckPath(),
                routeId,
                active,
                caddySynced,
                syncError
        );
    }
}
