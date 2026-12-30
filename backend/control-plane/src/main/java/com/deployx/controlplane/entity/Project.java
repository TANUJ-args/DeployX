package com.deployx.controlplane.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "projects")
public class Project {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "name", nullable = false, unique = true, length = 100)
    private String name;

    @Column(name = "repo_url", nullable = false, length = 500)
    private String repoUrl;

    @Column(name = "branch", nullable = false, length = 100)
    private String branch = "main";

    @Column(name = "container_port", nullable = false)
    private Integer containerPort;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected Project() {
    }

    public Project(UUID id, String name, String repoUrl, String branch, Integer containerPort) {
        this.id = id;
        this.name = name;
        this.repoUrl = repoUrl;
        this.branch = branch;
        this.containerPort = containerPort;
    }

    @PrePersist
    void prePersist() {
        if (this.id == null) {
            this.id = UUID.randomUUID();
        }
        if (this.branch == null || this.branch.isBlank()) {
            this.branch = "main";
        }
        if (this.createdAt == null) {
            this.createdAt = OffsetDateTime.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getRepoUrl() {
        return repoUrl;
    }

    public String getBranch() {
        return branch;
    }

    public Integer getContainerPort() {
        return containerPort;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
