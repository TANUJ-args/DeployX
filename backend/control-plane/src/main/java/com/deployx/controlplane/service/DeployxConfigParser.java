package com.deployx.controlplane.service;

import com.deployx.controlplane.exception.InvalidDeployxConfigException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

@Component
public class DeployxConfigParser {

    private static final Set<String> ALLOWED_KEYS = Set.of(
            "healthCheckPath",
            "containerPort",
            "buildTimeoutSeconds",
            "memoryLimit",
            "cpuQuota",
            "env"
    );

    private final ObjectMapper objectMapper;

    public DeployxConfigParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public ParsedDeployxConfig parse(String rawYaml) {
        if (rawYaml == null || rawYaml.isBlank()) {
            return new ParsedDeployxConfig(null, null);
        }

        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(20);
        options.setCodePointLimit(16_384);

        Object loaded;
        try {
            Yaml yaml = new Yaml(new SafeConstructor(options));
            loaded = yaml.load(rawYaml);
        } catch (YAMLException ex) {
            throw new InvalidDeployxConfigException("Invalid deployx.yaml syntax: " + ex.getMessage(), ex);
        }

        if (loaded == null) {
            return new ParsedDeployxConfig(null, null);
        }
        if (!(loaded instanceof Map<?, ?> rawMap)) {
            throw new InvalidDeployxConfigException("deployx.yaml must be a YAML mapping/object");
        }

        Map<String, Object> normalized = new LinkedHashMap<>();
        String healthCheckPath = null;

        for (Map.Entry<?, ?> entry : rawMap.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new InvalidDeployxConfigException("deployx.yaml keys must be strings");
            }
            if (!ALLOWED_KEYS.contains(key)) {
                throw new InvalidDeployxConfigException("Unsupported deployx.yaml key: " + key);
            }

            Object value = entry.getValue();
            switch (key) {
                case "healthCheckPath" -> {
                    if (!(value instanceof String path) || !path.startsWith("/") || path.length() > 255) {
                        throw new InvalidDeployxConfigException(
                                "deployx.yaml healthCheckPath must be a string starting with '/' (max 255 chars)");
                    }
                    healthCheckPath = path;
                    normalized.put(key, path);
                }
                case "containerPort" -> {
                    if (!(value instanceof Integer port) || port < 1 || port > 65535) {
                        throw new InvalidDeployxConfigException(
                                "deployx.yaml containerPort must be an integer between 1 and 65535");
                    }
                    normalized.put(key, port);
                }
                case "buildTimeoutSeconds" -> {
                    if (!(value instanceof Integer timeout) || timeout < 10 || timeout > 3600) {
                        throw new InvalidDeployxConfigException(
                                "deployx.yaml buildTimeoutSeconds must be an integer between 10 and 3600");
                    }
                    normalized.put(key, timeout);
                }
                case "memoryLimit" -> {
                    if (!(value instanceof String mem) || mem.isBlank()) {
                        throw new InvalidDeployxConfigException(
                                "deployx.yaml memoryLimit must be a non-empty string");
                    }
                    normalized.put(key, mem.trim());
                }
                case "cpuQuota" -> {
                    if (!(value instanceof Number cpu) || cpu.doubleValue() <= 0) {
                        throw new InvalidDeployxConfigException(
                                "deployx.yaml cpuQuota must be a positive number");
                    }
                    normalized.put(key, cpu.doubleValue());
                }
                case "env" -> {
                    if (!(value instanceof Map<?, ?> envMap)) {
                        throw new InvalidDeployxConfigException("deployx.yaml env must be a string map");
                    }
                    Map<String, String> normalizedEnv = new LinkedHashMap<>();
                    for (Map.Entry<?, ?> envEntry : envMap.entrySet()) {
                        if (!(envEntry.getKey() instanceof String envKey) || envKey.isBlank()) {
                            throw new InvalidDeployxConfigException("deployx.yaml env keys must be non-empty strings");
                        }
                        if (envEntry.getValue() == null) {
                            throw new InvalidDeployxConfigException("deployx.yaml env value for '" + envKey + "' cannot be null");
                        }
                        normalizedEnv.put(envKey, String.valueOf(envEntry.getValue()));
                    }
                    normalized.put(key, normalizedEnv);
                }
                default -> throw new InvalidDeployxConfigException("Unsupported deployx.yaml key: " + key);
            }
        }

        try {
            return new ParsedDeployxConfig(healthCheckPath, objectMapper.writeValueAsString(normalized));
        } catch (JsonProcessingException ex) {
            throw new InvalidDeployxConfigException("Failed to serialize validated deployx.yaml", ex);
        }
    }

    public record ParsedDeployxConfig(String healthCheckPath, String json) {
    }
}
