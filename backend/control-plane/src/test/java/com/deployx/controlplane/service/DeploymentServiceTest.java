package com.deployx.controlplane.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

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
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DeploymentServiceTest {

    @Mock
    private ProjectRepository projectRepository;

    @Mock
    private DeploymentRepository deploymentRepository;

    @Mock
    private BuildJobPublisher buildJobPublisher;

    @Mock
    private ProjectRoutingService projectRoutingService;

    @Mock
    private DeploymentLogService deploymentLogService;

    @InjectMocks
    private DeploymentService deploymentService;

    @Test
    void createDeploymentSavesQueuedRecordAndPublishesPhase1AndPhase2Fields() {
        UUID projectId = UUID.randomUUID();
        Project project = new Project(
                projectId,
                "my-portfolio",
                "my-portfolio",
                "https://github.com/username/repo.git",
                "main",
                8080,
                "/healthz",
                "{\"healthCheckPath\":\"/healthz\"}"
        );

        when(projectRepository.findById(projectId)).thenReturn(Optional.of(project));
        when(deploymentRepository.saveAndFlush(any(Deployment.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        DeploymentResponse response = deploymentService.createDeployment(new CreateDeploymentRequest(projectId));

        assertThat(response.projectId()).isEqualTo(projectId);
        assertThat(response.status()).isEqualTo("QUEUED");
        assertThat(response.activeHostPort()).isNull();
        assertThat(response.imageTag()).isEqualTo(
                "deployx/my-portfolio:" + response.id().toString().substring(0, 8));

        ArgumentCaptor<BuildJobMessage> captor = ArgumentCaptor.forClass(BuildJobMessage.class);
        verify(buildJobPublisher).publish(captor.capture());

        BuildJobMessage published = captor.getValue();
        assertThat(published.jobType()).isNull();
        assertThat(published.deploymentId()).isEqualTo(response.id().toString());
        assertThat(published.projectId()).isEqualTo(projectId.toString());
        assertThat(published.projectName()).isEqualTo("my-portfolio");
        assertThat(published.repoUrl()).isEqualTo("https://github.com/username/repo.git");
        assertThat(published.branch()).isEqualTo("main");
        assertThat(published.containerPort()).isEqualTo(8080);
        assertThat(published.imageTag()).isEqualTo(response.imageTag());
        assertThat(published.subdomain()).isEqualTo("my-portfolio");
        assertThat(published.healthCheckPath()).isEqualTo("/healthz");
        assertThat(published.deployxYamlOverride()).isEqualTo("{\"healthCheckPath\":\"/healthz\"}");
    }

    @Test
    void createDeploymentThrowsWhenProjectDoesNotExist() {
        UUID missingProjectId = UUID.randomUUID();
        when(projectRepository.findById(missingProjectId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> deploymentService.createDeployment(new CreateDeploymentRequest(missingProjectId)))
                .isInstanceOf(ResourceNotFoundException.class);

        verifyNoInteractions(deploymentRepository, buildJobPublisher);
    }

    @Test
    void updateStatusLiveWithPortActivatesCaddyRouteAndCompletesLogs() {
        UUID projectId = UUID.randomUUID();
        UUID deploymentId = UUID.randomUUID();
        Project project = new Project(projectId, "my-app", "https://github.com/u/r.git", "main", 3000);
        Deployment deployment = new Deployment(deploymentId, project, "DEPLOYING", "deployx/my-app:12345678");

        when(deploymentRepository.findById(deploymentId)).thenReturn(Optional.of(deployment));
        when(deploymentRepository.saveAndFlush(deployment)).thenReturn(deployment);

        DeploymentResponse response = deploymentService.updateStatus(
                deploymentId,
                new DeploymentStatusUpdateRequest("live", 54321, null, null)
        );

        assertThat(response.status()).isEqualTo("LIVE");
        assertThat(response.activeHostPort()).isEqualTo(54321);
        verify(projectRoutingService).activateRoute(project, 54321);
        verify(deploymentLogService).notifyComplete(deploymentId);
    }

    @Test
    void updateStatusBuildingDoesNotActivateRouteOrCompleteLogs() {
        UUID projectId = UUID.randomUUID();
        UUID deploymentId = UUID.randomUUID();
        Project project = new Project(projectId, "my-app", "https://github.com/u/r.git", "main", 3000);
        Deployment deployment = new Deployment(deploymentId, project, "QUEUED", "deployx/my-app:12345678");

        when(deploymentRepository.findById(deploymentId)).thenReturn(Optional.of(deployment));
        when(deploymentRepository.saveAndFlush(deployment)).thenReturn(deployment);

        DeploymentResponse response = deploymentService.updateStatus(
                deploymentId,
                new DeploymentStatusUpdateRequest("BUILDING", null, null, null)
        );

        assertThat(response.status()).isEqualTo("BUILDING");
        verify(projectRoutingService, never()).activateRoute(any(), any(Integer.class));
        verify(deploymentLogService, never()).notifyComplete(any());
    }

    @Test
    void listProjectDeploymentsReturnsDeploymentsInRepositoryOrder() {
        UUID projectId = UUID.randomUUID();
        Project project = new Project(projectId, "my-app", "https://github.com/u/r.git", "main", 3000);
        Deployment newer = new Deployment(UUID.randomUUID(), project, "LIVE", "deployx/my-app:22222222");
        Deployment older = new Deployment(UUID.randomUUID(), project, "FAILED", "deployx/my-app:11111111");

        when(projectRepository.existsById(projectId)).thenReturn(true);
        when(deploymentRepository.findByProjectIdOrderByCreatedAtDesc(projectId))
                .thenReturn(List.of(newer, older));

        List<DeploymentResponse> results = deploymentService.listProjectDeployments(projectId);

        assertThat(results)
                .extracting(DeploymentResponse::id)
                .containsExactly(newer.getId(), older.getId());
    }

    @Test
    void listProjectDeploymentsThrowsWhenProjectDoesNotExist() {
        UUID missingProjectId = UUID.randomUUID();
        when(projectRepository.existsById(missingProjectId)).thenReturn(false);

        assertThatThrownBy(() -> deploymentService.listProjectDeployments(missingProjectId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void updateStatusFailedPersistsErrorMessageAndLiveClearsIt() {
        UUID projectId = UUID.randomUUID();
        UUID deploymentId = UUID.randomUUID();
        Project project = new Project(projectId, "my-app", "https://github.com/u/r.git", "main", 3000);
        Deployment deployment = new Deployment(deploymentId, project, "BUILDING", "deployx/my-app:12345678");

        when(deploymentRepository.findById(deploymentId)).thenReturn(Optional.of(deployment));
        when(deploymentRepository.saveAndFlush(deployment)).thenReturn(deployment);

        DeploymentResponse failed = deploymentService.updateStatus(
                deploymentId,
                new DeploymentStatusUpdateRequest("FAILED", null, null, "Docker build failed at step 3")
        );
        assertThat(failed.status()).isEqualTo("FAILED");
        assertThat(failed.errorMessage()).isEqualTo("Docker build failed at step 3");
        verify(deploymentLogService).notifyComplete(deploymentId);

        DeploymentResponse recovered = deploymentService.updateStatus(
                deploymentId,
                new DeploymentStatusUpdateRequest("LIVE", 54322, null, null)
        );
        assertThat(recovered.status()).isEqualTo("LIVE");
        assertThat(recovered.errorMessage()).isNull();
        assertThat(recovered.activeHostPort()).isEqualTo(54322);
    }

    @Test
    void rollbackDeploymentQueuesRollbackJobReusingTargetImageTag() {
        UUID projectId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        Project project = new Project(projectId, "my-app", "https://github.com/u/r.git", "main", 3000);
        Deployment target = new Deployment(targetId, project, "LIVE", "deployx/my-app:aaaa1111");
        target.setActiveHostPort(54321);

        when(deploymentRepository.findById(targetId)).thenReturn(Optional.of(target));
        when(deploymentRepository.saveAndFlush(any(Deployment.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        DeploymentResponse response = deploymentService.rollbackDeployment(targetId);

        assertThat(response.id()).isNotEqualTo(targetId);
        assertThat(response.projectId()).isEqualTo(projectId);
        assertThat(response.status()).isEqualTo("QUEUED");
        assertThat(response.imageTag()).isEqualTo("deployx/my-app:aaaa1111");

        ArgumentCaptor<BuildJobMessage> captor = ArgumentCaptor.forClass(BuildJobMessage.class);
        verify(buildJobPublisher).publish(captor.capture());
        BuildJobMessage published = captor.getValue();
        assertThat(published.jobType()).isEqualTo("ROLLBACK");
        assertThat(published.deploymentId()).isEqualTo(response.id().toString());
        assertThat(published.imageTag()).isEqualTo("deployx/my-app:aaaa1111");
    }

    @Test
    void rollbackDeploymentRejectsIneligibleOrMissingDeployment() {
        UUID failedId = UUID.randomUUID();
        Project project = new Project(UUID.randomUUID(), "my-app", "https://github.com/u/r.git", "main", 3000);
        Deployment failed = new Deployment(failedId, project, "FAILED", "deployx/my-app:bbbb2222");
        when(deploymentRepository.findById(failedId)).thenReturn(Optional.of(failed));

        assertThatThrownBy(() -> deploymentService.rollbackDeployment(failedId))
                .isInstanceOf(InvalidDeploymentStateException.class);
        verifyNoInteractions(buildJobPublisher);

        UUID missingId = UUID.randomUUID();
        when(deploymentRepository.findById(missingId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> deploymentService.rollbackDeployment(missingId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void buildImageTagSanitizesProjectNameAndUsesFirst8CharsOfUuid() {
        UUID deploymentId = UUID.fromString("a1b2c3d4-e5f6-7890-abcd-ef1234567890");
        assertThat(DeploymentService.buildImageTag("  My__Cool App!!  ", deploymentId))
                .isEqualTo("deployx/my__cool-app:a1b2c3d4");
        assertThat(DeploymentService.buildImageTag("!!!", deploymentId))
                .isEqualTo("deployx/app:a1b2c3d4");
    }
}
