package com.deployx.controlplane.service;

import com.deployx.controlplane.dto.MaskedEnvVarResponse;
import com.deployx.controlplane.dto.UpsertEnvVarsRequest;
import com.deployx.controlplane.entity.Project;
import com.deployx.controlplane.entity.ProjectEnvVar;
import com.deployx.controlplane.exception.ResourceNotFoundException;
import com.deployx.controlplane.repository.ProjectEnvVarRepository;
import com.deployx.controlplane.repository.ProjectRepository;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProjectEnvVarService {

    private final ProjectRepository projectRepository;
    private final ProjectEnvVarRepository envVarRepository;
    private final SecretsCryptoService secretsCryptoService;

    public ProjectEnvVarService(
            ProjectRepository projectRepository,
            ProjectEnvVarRepository envVarRepository,
            SecretsCryptoService secretsCryptoService) {
        this.projectRepository = projectRepository;
        this.envVarRepository = envVarRepository;
        this.secretsCryptoService = secretsCryptoService;
    }

    @Transactional(readOnly = true)
    public List<MaskedEnvVarResponse> listMasked(UUID projectId) {
        requireProjectExists(projectId);
        return envVarRepository.findByProjectIdOrderByKeyAsc(projectId)
                .stream()
                .map(MaskedEnvVarResponse::from)
                .toList();
    }

    @Transactional
    public List<MaskedEnvVarResponse> upsert(UUID projectId, UpsertEnvVarsRequest request) {
        Project project = projectRepository.findById(projectId)
                .orElseThrow(() -> new ResourceNotFoundException("Project not found: " + projectId));

        Set<String> seenKeys = new HashSet<>();
        for (UpsertEnvVarsRequest.EnvVarInput input : request.vars()) {
            String key = input.key().trim();
            if (!seenKeys.add(key)) {
                throw new IllegalArgumentException("Duplicate environment variable key in request: " + key);
            }
        }

        for (UpsertEnvVarsRequest.EnvVarInput input : request.vars()) {
            String key = input.key().trim();
            String encrypted = secretsCryptoService.encrypt(input.value(), buildAad(projectId, key));
            ProjectEnvVar envVar = envVarRepository.findByProjectIdAndKey(projectId, key)
                    .map(existing -> {
                        existing.setEncryptedValue(encrypted);
                        return existing;
                    })
                    .orElseGet(() -> new ProjectEnvVar(UUID.randomUUID(), project, key, encrypted));
            envVarRepository.save(envVar);
        }
        envVarRepository.flush();

        return envVarRepository.findByProjectIdOrderByKeyAsc(projectId)
                .stream()
                .map(MaskedEnvVarResponse::from)
                .toList();
    }

    @Transactional
    public void delete(UUID projectId, String key) {
        requireProjectExists(projectId);
        ProjectEnvVar existing = envVarRepository.findByProjectIdAndKey(projectId, key)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Environment variable '" + key + "' not found for project: " + projectId));
        envVarRepository.delete(existing);
        envVarRepository.flush();
    }

    @Transactional(readOnly = true)
    public Map<String, String> getDecryptedMap(UUID projectId) {
        requireProjectExists(projectId);
        Map<String, String> decrypted = new LinkedHashMap<>();
        for (ProjectEnvVar envVar : envVarRepository.findByProjectIdOrderByKeyAsc(projectId)) {
            String value = secretsCryptoService.decrypt(
                    envVar.getEncryptedValue(),
                    buildAad(projectId, envVar.getKey())
            );
            decrypted.put(envVar.getKey(), value);
        }
        return decrypted;
    }

    private void requireProjectExists(UUID projectId) {
        if (!projectRepository.existsById(projectId)) {
            throw new ResourceNotFoundException("Project not found: " + projectId);
        }
    }

    static String buildAad(UUID projectId, String key) {
        return projectId + ":" + key;
    }
}
