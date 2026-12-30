package com.deployx.controlplane.repository;

import com.deployx.controlplane.entity.Deployment;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeploymentRepository extends JpaRepository<Deployment, UUID> {
}
