package com.deployx.controlplane.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.deployx.controlplane.dto.BuildJobMessage;
import com.deployx.controlplane.dto.CreateDeploymentRequest;
import com.deployx.controlplane.dto.DeploymentResponse;
import com.deployx.controlplane.entity.Deployment;
import com.deployx.controlplane.entity.Project;
import com.deployx.controlplane.exception.ResourceNotFoundException;
import com.deployx.controlplane.repository.DeploymentRepository;
import com.deployx.controlplane.repository.ProjectRepository;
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

    @InjectMocks
    private DeploymentService deploymentService;

    @Test
    void createDeploymentSavesQueuedRecordAndPublishesExactJobPayload() {
        UUID projectId = UUID.randomUUID();
        Project project = new Project(
                projectId,
                "my-portfolio",
                "https://github.com/username/repo.git",
                "main",
                8080
        );

        when(projectRepository.findById(projectId)).thenReturn(Optional.of(project));
        when(deploymentRepository.saveAndFlush(any(Deployment.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        DeploymentResponse response = deploymentService.createDeployment(new CreateDeploymentRequest(projectId));

        assertThat(response.projectId()).isEqualTo(projectId);
        assertThat(response.status()).isEqualTo("QUEUED");
        assertThat(response.imageTag()).isEqualTo(
                "deployx/my-portfolio:" + response.id().toString().substring(0, 8));

        ArgumentCaptor<BuildJobMessage> captor = ArgumentCaptor.forClass(BuildJobMessage.class);
        verify(buildJobPublisher).publish(captor.capture());

        BuildJobMessage published = captor.getValue();
        assertThat(published.deploymentId()).isEqualTo(response.id().toString());
        assertThat(published.projectId()).isEqualTo(projectId.toString());
        assertThat(published.projectName()).isEqualTo("my-portfolio");
        assertThat(published.repoUrl()).isEqualTo("https://github.com/username/repo.git");
        assertThat(published.branch()).isEqualTo("main");
        assertThat(published.containerPort()).isEqualTo(8080);
        assertThat(published.imageTag()).isEqualTo(response.imageTag());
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
    void buildImageTagSanitizesProjectNameAndUsesFirst8CharsOfUuid() {
        UUID deploymentId = UUID.fromString("a1b2c3d4-e5f6-7890-abcd-ef1234567890");
        assertThat(DeploymentService.buildImageTag("  My__Cool App!!  ", deploymentId))
                .isEqualTo("deployx/my__cool-app:a1b2c3d4");
        assertThat(DeploymentService.buildImageTag("!!!", deploymentId))
                .isEqualTo("deployx/app:a1b2c3d4");
    }
}
