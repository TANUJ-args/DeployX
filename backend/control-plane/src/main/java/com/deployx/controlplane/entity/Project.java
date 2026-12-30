package com.deployx.controlplane.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.UUID;

@Entity
@Table(name = "projects")
public class Project {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "name", nullable = false, unique = true, length = 100)
    private String name;

    @Column(name = "subdomain", nullable = false, unique = true, length = 100)
    private String subdomain;

    @Column(name = "repo_url", nullable = false, length = 500)
    private String repoUrl;

    @Column(name = "branch", nullable = false, length = 100)
    private String branch = "main";

    @Column(name = "container_port", nullable = false)
    private Integer containerPort;

    @Column(name = "health_check_path", nullable = false, length = 255)
    private String healthCheckPath = "/";

    @Column(name = "deployx_config_json", columnDefinition = "TEXT")
    private String deployxConfigJson;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected Project() {
    }

    public Project(UUID id, String name, String repoUrl, String branch, Integer containerPort) {
        this(id, name, deriveSubdomain(name), repoUrl, branch, containerPort, "/", null);
    }

    public Project(
            UUID id,
            String name,
            String subdomain,
            String repoUrl,
            String branch,
            Integer containerPort,
            String healthCheckPath,
            String deployxConfigJson) {
        this.id = id;
        this.name = name;
        this.subdomain = subdomain;
        this.repoUrl = repoUrl;
        this.branch = branch;
        this.containerPort = containerPort;
        this.healthCheckPath = healthCheckPath;
        this.deployxConfigJson = deployxConfigJson;
    }

    public static String deriveSubdomain(String projectName) {
        if (projectName == null || projectName.isBlank()) {
            return "app";
        }
        String sanitized = projectName
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9-]+", "-")
                .replaceAll("^-+|-+$", "");
        return sanitized.isEmpty() ? "app" : sanitized;
    }

    @PrePersist
    void prePersist() {
        if (this.id == null) {
            this.id = UUID.randomUUID();
        }
        if (this.subdomain == null || this.subdomain.isBlank()) {
            this.subdomain = deriveSubdomain(this.name);
        }
        if (this.branch == null || this.branch.isBlank()) {
            this.branch = "main";
        }
        if (this.healthCheckPath == null || this.healthCheckPath.isBlank()) {
            this.healthCheckPath = "/";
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

    public String getSubdomain() {
        return subdomain;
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

    public String getHealthCheckPath() {
        return healthCheckPath;
    }

    public String getDeployxConfigJson() {
        return deployxConfigJson;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
