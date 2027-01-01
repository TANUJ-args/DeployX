package com.deployx.controlplane.repository;

import com.deployx.controlplane.entity.ProjectEnvVar;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProjectEnvVarRepository extends JpaRepository<ProjectEnvVar, UUID> {

    List<ProjectEnvVar> findByProjectIdOrderByKeyAsc(UUID projectId);

    Optional<ProjectEnvVar> findByProjectIdAndKey(UUID projectId, String key);
}
