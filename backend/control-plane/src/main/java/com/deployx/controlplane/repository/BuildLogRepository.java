package com.deployx.controlplane.repository;

import com.deployx.controlplane.entity.BuildLog;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BuildLogRepository extends JpaRepository<BuildLog, Long> {

    @Query("SELECT b.sequence FROM BuildLog b WHERE b.deployment.id = :deploymentId AND b.sequence IN :sequences")
    Set<Integer> findExistingSequences(
            @Param("deploymentId") UUID deploymentId,
            @Param("sequences") Set<Integer> sequences);

    List<BuildLog> findByDeploymentIdAndSequenceGreaterThanOrderBySequenceAsc(
            UUID deploymentId,
            Integer sequence,
            Pageable pageable);

    List<BuildLog> findByDeploymentIdAndSequenceGreaterThanOrderBySequenceDesc(
            UUID deploymentId,
            Integer sequence,
            Pageable pageable);
}
