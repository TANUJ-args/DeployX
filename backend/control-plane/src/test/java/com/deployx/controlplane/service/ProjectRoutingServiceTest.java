package com.deployx.controlplane.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.deployx.controlplane.dto.ProjectRouteResponse;
import com.deployx.controlplane.entity.Deployment;
import com.deployx.controlplane.entity.Project;
import com.deployx.controlplane.exception.CaddyIntegrationException;
import com.deployx.controlplane.exception.ResourceNotFoundException;
import com.deployx.controlplane.repository.DeploymentRepository;
import com.deployx.controlplane.repository.ProjectRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ProjectRoutingServiceTest {

    @Mock
    private ProjectRepository projectRepository;

    @Mock
    private DeploymentRepository deploymentRepository;

    @Mock
    private CaddyAdminClient caddyAdminClient;

    @Test
    void returnsActiveRouteWhenSyncedWithCaddy() throws Exception {
        ProjectRoutingService service = new ProjectRoutingService(
                projectRepository, deploymentRepository, caddyAdminClient, "localhost", "host.docker.internal", "http");

        UUID projectId = UUID.randomUUID();
        Project project = new Project(projectId, "my-app", "https://github.com/u/r.git", "main", 3000);
        Deployment deployment = new Deployment(UUID.randomUUID(), project, "LIVE", "deployx/my-app:12345678");
        deployment.setActiveHostPort(49152);

        when(projectRepository.findById(projectId)).thenReturn(Optional.of(project));
        when(deploymentRepository.findFirstByProjectIdAndActiveHostPortIsNotNullOrderByCreatedAtDesc(projectId))
                .thenReturn(Optional.of(deployment));
        when(caddyAdminClient.getRoute("deployx-project-" + projectId))
                .thenReturn(Optional.of(new ObjectMapper().readTree("{\"@id\":\"deployx-project-" + projectId + "\"}")));

        ProjectRouteResponse response = service.getProjectRoute(projectId);

        assertThat(response.subdomain()).isEqualTo("my-app");
        assertThat(response.hostname()).isEqualTo("my-app.localhost");
        assertThat(response.url()).isEqualTo("http://my-app.localhost");
        assertThat(response.activeHostPort()).isEqualTo(49152);
        assertThat(response.upstream()).isEqualTo("host.docker.internal:49152");
        assertThat(response.active()).isTrue();
        assertThat(response.caddySynced()).isTrue();
        assertThat(response.syncError()).isNull();
    }

    @Test
    void degradesGracefullyWhenCaddyIsUnreachable() {
        ProjectRoutingService service = new ProjectRoutingService(
                projectRepository, deploymentRepository, caddyAdminClient, "localhost", "host.docker.internal", "http");

        UUID projectId = UUID.randomUUID();
        Project project = new Project(projectId, "my-app", "https://github.com/u/r.git", "main", 3000);

        when(projectRepository.findById(projectId)).thenReturn(Optional.of(project));
        when(deploymentRepository.findFirstByProjectIdAndActiveHostPortIsNotNullOrderByCreatedAtDesc(projectId))
                .thenReturn(Optional.empty());
        when(caddyAdminClient.getRoute("deployx-project-" + projectId))
                .thenThrow(new CaddyIntegrationException("Connection refused", new RuntimeException("refused")));

        ProjectRouteResponse response = service.getProjectRoute(projectId);

        assertThat(response.active()).isFalse();
        assertThat(response.caddySynced()).isFalse();
        assertThat(response.syncError()).isEqualTo("Connection refused");
    }

    @Test
    void throwsWhenProjectDoesNotExist() {
        ProjectRoutingService service = new ProjectRoutingService(
                projectRepository, deploymentRepository, caddyAdminClient, "localhost", "host.docker.internal", "http");

        UUID missingId = UUID.randomUUID();
        when(projectRepository.findById(missingId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getProjectRoute(missingId))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
