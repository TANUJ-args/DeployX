package com.deployx.controlplane.dto;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CreateProjectRequestTest {

    private static Validator validator;

    @BeforeAll
    static void setUpValidator() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            validator = factory.getValidator();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "app1", "my-portfolio", "web-app-2026"})
    void acceptsValidLowercaseHyphenProjectNames(String name) {
        CreateProjectRequest request = new CreateProjectRequest(
                name,
                "https://github.com/username/repo.git",
                "main",
                8080
        );

        assertThat(validator.validate(request)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "My-App",
            "my_app",
            "my.app",
            "my app",
            "my-app!",
            "-my-app",
            "my-app-",
            "my--app",
            " my-app",
            "my-app "
    })
    void rejectsInvalidProjectNames(String name) {
        CreateProjectRequest request = new CreateProjectRequest(
                name,
                "https://github.com/username/repo.git",
                "main",
                8080
        );

        assertThat(validator.validate(request))
                .extracting(v -> v.getPropertyPath().toString())
                .contains("name");
    }

    @Test
    void rejectsBlankProjectName() {
        CreateProjectRequest request = new CreateProjectRequest(
                "   ",
                "https://github.com/username/repo.git",
                "main",
                8080
        );

        assertThat(validator.validate(request))
                .extracting(v -> v.getPropertyPath().toString())
                .contains("name");
    }
}
