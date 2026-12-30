package com.deployx.controlplane.service;

import com.deployx.controlplane.dto.CreateProjectRequest;
import com.deployx.controlplane.dto.ProjectResponse;
import com.deployx.controlplane.entity.Project;
import com.deployx.controlplane.exception.DuplicateResourceException;
import com.deployx.controlplane.exception.ResourceNotFoundException;
import com.deployx.controlplane.repository.ProjectRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProjectService {

    private final ProjectRepository projectRepository;
    private final DeployxConfigParser deployxConfigParser;
    private final ProjectRoutingService projectRoutingService;

    public ProjectService(
            ProjectRepository projectRepository,
            DeployxConfigParser deployxConfigParser,
            ProjectRoutingService projectRoutingService) {
        this.projectRepository = projectRepository;
        this.deployxConfigParser = deployxConfigParser;
        this.projectRoutingService = projectRoutingService;
    }

    @Transactional
    public ProjectResponse createProject(CreateProjectRequest request) {
        String trimmedName = request.name().trim();
        String subdomain = Project.deriveSubdomain(trimmedName);

        if (projectRepository.existsByName(trimmedName)) {
            throw new DuplicateResourceException("Project with name '" + trimmedName + "' already exists");
        }
        if (projectRepository.existsBySubdomain(subdomain)) {
            throw new DuplicateResourceException("Project subdomain '" + subdomain + "' already exists");
        }

        String branch = (request.branch() == null || request.branch().isBlank())
                ? "main"
                : request.branch().trim();

        DeployxConfigParser.ParsedDeployxConfig parsedConfig = deployxConfigParser.parse(request.deployxYaml());

        String healthCheckPath;
        if (request.healthCheckPath() != null && !request.healthCheckPath().isBlank()) {
            healthCheckPath = request.healthCheckPath().trim();
        } else if (parsedConfig.healthCheckPath() != null) {
            healthCheckPath = parsedConfig.healthCheckPath();
        } else {
            healthCheckPath = "/";
        }

        Project project = new Project(
                UUID.randomUUID(),
                trimmedName,
                subdomain,
                request.repoUrl().trim(),
                branch,
                request.containerPort(),
                healthCheckPath,
                parsedConfig.json()
        );

        Project saved = projectRepository.saveAndFlush(project);
        return ProjectResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public List<ProjectResponse> listProjects() {
        return projectRepository.findAll(Sort.by(Sort.Direction.DESC, "createdAt"))
                .stream()
                .map(ProjectResponse::from)
                .toList();
    }

    @Transactional
    public void deleteProject(UUID projectId) {
        Project project = projectRepository.findById(projectId)
                .orElseThrow(() -> new ResourceNotFoundException("Project not found: " + projectId));
        projectRoutingService.removeRoute(project);
        projectRepository.delete(project);
        projectRepository.flush();
    }
}
