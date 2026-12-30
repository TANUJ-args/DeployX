package com.deployx.controlplane.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.deployx.controlplane.exception.InvalidDeployxConfigException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class DeployxConfigParserTest {

    private final DeployxConfigParser parser = new DeployxConfigParser(new ObjectMapper());

    @Test
    void returnsNullsWhenYamlIsBlank() {
        DeployxConfigParser.ParsedDeployxConfig parsed = parser.parse("   ");
        assertThat(parsed.healthCheckPath()).isNull();
        assertThat(parsed.json()).isNull();
    }

    @Test
    void parsesAndValidatesAllowedFields() {
        String yaml = """
                healthCheckPath: /healthz
                containerPort: 3000
                buildTimeoutSeconds: 180
                memoryLimit: 512m
                cpuQuota: 1.5
                env:
                  NODE_ENV: production
                """;

        DeployxConfigParser.ParsedDeployxConfig parsed = parser.parse(yaml);
        assertThat(parsed.healthCheckPath()).isEqualTo("/healthz");
        assertThat(parsed.json())
                .contains("\"healthCheckPath\":\"/healthz\"")
                .contains("\"containerPort\":3000")
                .contains("\"NODE_ENV\":\"production\"");
    }

    @Test
    void rejectsUnsupportedKey() {
        assertThatThrownBy(() -> parser.parse("unknownField: true"))
                .isInstanceOf(InvalidDeployxConfigException.class)
                .hasMessageContaining("Unsupported deployx.yaml key");
    }

    @Test
    void rejectsInvalidHealthCheckPath() {
        assertThatThrownBy(() -> parser.parse("healthCheckPath: health"))
                .isInstanceOf(InvalidDeployxConfigException.class)
                .hasMessageContaining("starting with '/'");
    }

    @Test
    void rejectsInvalidYamlSyntax() {
        assertThatThrownBy(() -> parser.parse("healthCheckPath: [unterminated"))
                .isInstanceOf(InvalidDeployxConfigException.class)
                .hasMessageContaining("Invalid deployx.yaml syntax");
    }
}
