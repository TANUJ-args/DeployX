package com.deployx.controlplane.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.deployx.controlplane.entity.Project;
import com.deployx.controlplane.exception.CaddyIntegrationException;
import com.deployx.controlplane.exception.ResourceNotFoundException;
import com.deployx.controlplane.repository.ProjectRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ProjectServiceTest {

    @Mock
    private ProjectRepository projectRepository;

    @Mock
    private DeployxConfigParser deployxConfigParser;

    @Mock
    private ProjectRoutingService projectRoutingService;

    @InjectMocks
    private ProjectService projectService;

    @Test
    void deleteProjectRemovesCaddyRouteBeforeDeletingRecord() {
        UUID projectId = UUID.randomUUID();
        Project project = new Project(projectId, "my-app", "https://github.com/u/r.git", "main", 3000);
        when(projectRepository.findById(projectId)).thenReturn(Optional.of(project));

        projectService.deleteProject(projectId);

        InOrder order = inOrder(projectRoutingService, projectRepository);
        order.verify(projectRoutingService).removeRoute(project);
        order.verify(projectRepository).delete(project);
        order.verify(projectRepository).flush();
    }

    @Test
    void deleteProjectThrowsWhenProjectDoesNotExist() {
        UUID missingId = UUID.randomUUID();
        when(projectRepository.findById(missingId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> projectService.deleteProject(missingId))
                .isInstanceOf(ResourceNotFoundException.class);

        verifyNoInteractions(projectRoutingService);
        verify(projectRepository, never()).delete(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void deleteProjectAbortsDeleteWhenCaddyRemovalFails() {
        UUID projectId = UUID.randomUUID();
        Project project = new Project(projectId, "my-app", "https://github.com/u/r.git", "main", 3000);
        when(projectRepository.findById(projectId)).thenReturn(Optional.of(project));
        doThrow(new CaddyIntegrationException("Caddy down", new RuntimeException("down")))
                .when(projectRoutingService).removeRoute(project);

        assertThatThrownBy(() -> projectService.deleteProject(projectId))
                .isInstanceOf(CaddyIntegrationException.class);

        verify(projectRepository, never()).delete(project);
    }
}
