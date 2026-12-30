package com.deployx.controlplane.repository;

import com.deployx.controlplane.entity.Project;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProjectRepository extends JpaRepository<Project, UUID> {

    boolean existsByName(String name);

    boolean existsBySubdomain(String subdomain);
}
