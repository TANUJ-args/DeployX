package com.deployx.controlplane.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.deployx.controlplane.dto.LogBatchRequest;
import com.deployx.controlplane.dto.LogBatchRequest.LogLineInput;
import com.deployx.controlplane.dto.LogIngestResponse;
import com.deployx.controlplane.entity.BuildLog;
import com.deployx.controlplane.entity.Deployment;
import com.deployx.controlplane.entity.Project;
import com.deployx.controlplane.exception.ResourceNotFoundException;
import com.deployx.controlplane.repository.BuildLogRepository;
import com.deployx.controlplane.repository.DeploymentRepository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@ExtendWith(MockitoExtension.class)
class DeploymentLogServiceTest {

    @Mock
    private DeploymentRepository deploymentRepository;

    @Mock
    private BuildLogRepository buildLogRepository;

    @Test
    @SuppressWarnings("unchecked")
    void ingestPersistsOnlyNewSequencesAndIsIdempotent() {
        DeploymentLogService service = new DeploymentLogService(deploymentRepository, buildLogRepository, 500, 60_000);
        UUID deploymentId = UUID.randomUUID();
        Project project = new Project(UUID.randomUUID(), "my-app", "https://github.com/u/r.git", "main", 3000);
        Deployment deployment = new Deployment(deploymentId, project, "BUILDING", "deployx/my-app:12345678");

        when(deploymentRepository.findById(deploymentId)).thenReturn(Optional.of(deployment));
        when(buildLogRepository.findExistingSequences(eq(deploymentId), eq(Set.of(1, 2, 3))))
                .thenReturn(Set.of(1));
        when(buildLogRepository.saveAll(anyList())).thenAnswer(invocation -> invocation.getArgument(0));

        LogBatchRequest batch = new LogBatchRequest(List.of(
                new LogLineInput(1, OffsetDateTime.now(), "already stored"),
                new LogLineInput(2, OffsetDateTime.now(), "line two"),
                new LogLineInput(2, OffsetDateTime.now(), "duplicate in same batch"),
                new LogLineInput(3, OffsetDateTime.now(), "line three")
        ), false);

        LogIngestResponse response = service.ingest(deploymentId, batch);

        assertThat(response.deploymentId()).isEqualTo(deploymentId);
        assertThat(response.acceptedCount()).isEqualTo(2);
        assertThat(response.done()).isFalse();

        ArgumentCaptor<List<BuildLog>> captor = ArgumentCaptor.forClass(List.class);
        verify(buildLogRepository).saveAll(captor.capture());
        assertThat(captor.getValue())
                .extracting(BuildLog::getSequence)
                .containsExactly(2, 3);
    }

    @Test
    void streamLogsReplaysPersistedLinesAndHandlesMissingDeployment() {
        DeploymentLogService service = new DeploymentLogService(deploymentRepository, buildLogRepository, 2000, 60_000);
        UUID deploymentId = UUID.randomUUID();
        Project project = new Project(UUID.randomUUID(), "my-app", "https://github.com/u/r.git", "main", 3000);
        Deployment deployment = new Deployment(deploymentId, project, "LIVE", "deployx/my-app:12345678");

        when(deploymentRepository.findById(deploymentId)).thenReturn(Optional.of(deployment));
        when(buildLogRepository.findByDeploymentIdAndSequenceGreaterThanOrderBySequenceDesc(
                eq(deploymentId), eq(-1), any(Pageable.class)))
                .thenReturn(List.of(
                        new BuildLog(deployment, 2, "live", OffsetDateTime.now()),
                        new BuildLog(deployment, 1, "hello", OffsetDateTime.now())
                ));

        SseEmitter emitter = service.streamLogs(deploymentId, -1);
        assertThat(emitter).isNotNull();
        verify(buildLogRepository).findByDeploymentIdAndSequenceGreaterThanOrderBySequenceDesc(
                eq(deploymentId), eq(-1), any(Pageable.class));

        when(buildLogRepository.findByDeploymentIdAndSequenceGreaterThanOrderBySequenceAsc(
                eq(deploymentId), eq(1), any(Pageable.class)))
                .thenReturn(List.of(new BuildLog(deployment, 2, "live", OffsetDateTime.now())));
        SseEmitter incremental = service.streamLogs(deploymentId, 1);
        assertThat(incremental).isNotNull();
        verify(buildLogRepository).findByDeploymentIdAndSequenceGreaterThanOrderBySequenceAsc(
                eq(deploymentId), eq(1), any(Pageable.class));

        UUID missingId = UUID.randomUUID();
        when(deploymentRepository.findById(missingId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.streamLogs(missingId, -1))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
