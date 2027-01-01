package com.deployx.controlplane.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.deployx.controlplane.dto.MaskedEnvVarResponse;
import com.deployx.controlplane.dto.UpsertEnvVarsRequest;
import com.deployx.controlplane.dto.UpsertEnvVarsRequest.EnvVarInput;
import com.deployx.controlplane.entity.Project;
import com.deployx.controlplane.entity.ProjectEnvVar;
import com.deployx.controlplane.exception.ResourceNotFoundException;
import com.deployx.controlplane.repository.ProjectEnvVarRepository;
import com.deployx.controlplane.repository.ProjectRepository;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ProjectEnvVarServiceTest {

    @Mock
    private ProjectRepository projectRepository;

    @Mock
    private ProjectEnvVarRepository envVarRepository;

    private SecretsCryptoService cryptoService;
    private ProjectEnvVarService envVarService;

    @BeforeEach
    void setUp() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        cryptoService = new SecretsCryptoService(Base64.getEncoder().encodeToString(key), false);
        envVarService = new ProjectEnvVarService(projectRepository, envVarRepository, cryptoService);
    }

    @Test
    void listMaskedReturnsKeysWithMaskAndNeverPlaintext() {
        UUID projectId = UUID.randomUUID();
        Project project = new Project(projectId, "my-app", "https://github.com/u/r.git", "main", 3000);
        String encrypted = cryptoService.encrypt("top-secret", ProjectEnvVarService.buildAad(projectId, "API_KEY"));
        ProjectEnvVar stored = new ProjectEnvVar(UUID.randomUUID(), project, "API_KEY", encrypted);

        when(projectRepository.existsById(projectId)).thenReturn(true);
        when(envVarRepository.findByProjectIdOrderByKeyAsc(projectId)).thenReturn(List.of(stored));

        List<MaskedEnvVarResponse> response = envVarService.listMasked(projectId);

        assertThat(response).hasSize(1);
        assertThat(response.get(0).key()).isEqualTo("API_KEY");
        assertThat(response.get(0).value()).isEqualTo(MaskedEnvVarResponse.MASK);
        assertThat(response.get(0).value()).doesNotContain("top-secret").doesNotStartWith("v1:");
    }

    @Test
    void upsertEncryptsWithProjectAndKeyAadAndReturnsMaskedList() {
        UUID projectId = UUID.randomUUID();
        Project project = new Project(projectId, "my-app", "https://github.com/u/r.git", "main", 3000);
        ProjectEnvVar existing = new ProjectEnvVar(
                UUID.randomUUID(),
                project,
                "EXISTING_KEY",
                cryptoService.encrypt("old", ProjectEnvVarService.buildAad(projectId, "EXISTING_KEY"))
        );

        when(projectRepository.findById(projectId)).thenReturn(Optional.of(project));
        when(envVarRepository.findByProjectIdAndKey(projectId, "EXISTING_KEY")).thenReturn(Optional.of(existing));
        when(envVarRepository.findByProjectIdAndKey(projectId, "NEW_KEY")).thenReturn(Optional.empty());
        when(envVarRepository.findByProjectIdOrderByKeyAsc(projectId))
                .thenReturn(List.of(
                        existing,
                        new ProjectEnvVar(UUID.randomUUID(), project, "NEW_KEY", "v1:placeholder")
                ));

        List<MaskedEnvVarResponse> result = envVarService.upsert(projectId, new UpsertEnvVarsRequest(List.of(
                new EnvVarInput("EXISTING_KEY", "updated-secret"),
                new EnvVarInput("NEW_KEY", "new-secret")
        )));

        assertThat(result).extracting(MaskedEnvVarResponse::key).containsExactly("EXISTING_KEY", "NEW_KEY");
        assertThat(result).extracting(MaskedEnvVarResponse::value)
                .containsExactly(MaskedEnvVarResponse.MASK, MaskedEnvVarResponse.MASK);

        ArgumentCaptor<ProjectEnvVar> savedCaptor = ArgumentCaptor.forClass(ProjectEnvVar.class);
        verify(envVarRepository, org.mockito.Mockito.times(2)).save(savedCaptor.capture());

        List<ProjectEnvVar> saved = savedCaptor.getAllValues();
        assertThat(cryptoService.decrypt(saved.get(0).getEncryptedValue(), projectId + ":EXISTING_KEY"))
                .isEqualTo("updated-secret");
        assertThat(cryptoService.decrypt(saved.get(1).getEncryptedValue(), projectId + ":NEW_KEY"))
                .isEqualTo("new-secret");
    }

    @Test
    void upsertRejectsDuplicateKeysInBatch() {
        UUID projectId = UUID.randomUUID();
        Project project = new Project(projectId, "my-app", "https://github.com/u/r.git", "main", 3000);
        when(projectRepository.findById(projectId)).thenReturn(Optional.of(project));

        UpsertEnvVarsRequest request = new UpsertEnvVarsRequest(List.of(
                new EnvVarInput("DB_URL", "postgres://a"),
                new EnvVarInput("DB_URL", "postgres://b")
        ));

        assertThatThrownBy(() -> envVarService.upsert(projectId, request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Duplicate environment variable key");
    }

    @Test
    void getDecryptedMapReturnsPlaintextValuesOrderedByKey() {
        UUID projectId = UUID.randomUUID();
        Project project = new Project(projectId, "my-app", "https://github.com/u/r.git", "main", 3000);
        ProjectEnvVar first = new ProjectEnvVar(
                UUID.randomUUID(),
                project,
                "API_KEY",
                cryptoService.encrypt("alpha", projectId + ":API_KEY")
        );
        ProjectEnvVar second = new ProjectEnvVar(
                UUID.randomUUID(),
                project,
                "DB_URL",
                cryptoService.encrypt("postgres://secret", projectId + ":DB_URL")
        );

        when(projectRepository.existsById(projectId)).thenReturn(true);
        when(envVarRepository.findByProjectIdOrderByKeyAsc(projectId)).thenReturn(List.of(first, second));

        Map<String, String> decrypted = envVarService.getDecryptedMap(projectId);

        assertThat(decrypted)
                .containsEntry("API_KEY", "alpha")
                .containsEntry("DB_URL", "postgres://secret");
    }

    @Test
    void deleteRemovesExistingKeyAndThrowsWhenMissing() {
        UUID projectId = UUID.randomUUID();
        Project project = new Project(projectId, "my-app", "https://github.com/u/r.git", "main", 3000);
        ProjectEnvVar stored = new ProjectEnvVar(UUID.randomUUID(), project, "OLD_KEY", "v1:abc");

        when(projectRepository.existsById(projectId)).thenReturn(true);
        when(envVarRepository.findByProjectIdAndKey(projectId, "OLD_KEY")).thenReturn(Optional.of(stored));

        envVarService.delete(projectId, "OLD_KEY");
        verify(envVarRepository).delete(stored);
        verify(envVarRepository).flush();

        when(envVarRepository.findByProjectIdAndKey(projectId, "MISSING")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> envVarService.delete(projectId, "MISSING"))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(envVarRepository, org.mockito.Mockito.times(1)).delete(any());
    }
}
