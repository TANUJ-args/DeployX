package com.deployx.controlplane.service;

import com.deployx.controlplane.dto.CreateProjectRequest;
import com.deployx.controlplane.dto.ProjectResponse;
import com.deployx.controlplane.entity.Project;
import com.deployx.controlplane.exception.DuplicateResourceException;
import com.deployx.controlplane.repository.ProjectRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProjectService {

    private final ProjectRepository projectRepository;

    public ProjectService(ProjectRepository projectRepository) {
        this.projectRepository = projectRepository;
    }

    @Transactional
    public ProjectResponse createProject(CreateProjectRequest request) {
        String trimmedName = request.name().trim();
        if (projectRepository.existsByName(trimmedName)) {
            throw new DuplicateResourceException("Project with name '" + trimmedName + "' already exists");
        }

        String branch = (request.branch() == null || request.branch().isBlank())
                ? "main"
                : request.branch().trim();

        Project project = new Project(
                UUID.randomUUID(),
                trimmedName,
                request.repoUrl().trim(),
                branch,
                request.containerPort()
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
}
