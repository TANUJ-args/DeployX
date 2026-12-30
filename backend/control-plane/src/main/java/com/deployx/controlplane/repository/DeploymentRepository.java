package com.deployx.controlplane.repository;

import com.deployx.controlplane.entity.Deployment;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeploymentRepository extends JpaRepository<Deployment, UUID> {

    Optional<Deployment> findFirstByProjectIdAndActiveHostPortIsNotNullOrderByCreatedAtDesc(UUID projectId);

    List<Deployment> findByProjectIdOrderByCreatedAtDesc(UUID projectId);
}
