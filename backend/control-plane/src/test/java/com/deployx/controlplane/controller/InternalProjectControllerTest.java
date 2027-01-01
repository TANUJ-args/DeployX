package com.deployx.controlplane.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.deployx.controlplane.exception.UnauthorizedRequestException;
import com.deployx.controlplane.service.InternalRequestGuard;
import com.deployx.controlplane.service.ProjectEnvVarService;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

@ExtendWith(MockitoExtension.class)
class InternalProjectControllerTest {

    @Mock
    private ProjectEnvVarService projectEnvVarService;

    @Test
    void rejectsUnauthorizedRequestsWithoutCallingEnvService() {
        InternalRequestGuard guard = new InternalRequestGuard("worker-secret");
        InternalProjectController controller = new InternalProjectController(projectEnvVarService, guard);
        UUID projectId = UUID.randomUUID();

        MockHttpServletRequest missing = new MockHttpServletRequest();
        missing.setRemoteAddr("127.0.0.1");
        assertThatThrownBy(() -> controller.getDecryptedEnv(projectId, missing))
                .isInstanceOf(UnauthorizedRequestException.class);

        MockHttpServletRequest wrong = new MockHttpServletRequest();
        wrong.setRemoteAddr("172.18.0.5");
        wrong.addHeader(InternalRequestGuard.INTERNAL_TOKEN_HEADER, "wrong");
        assertThatThrownBy(() -> controller.getDecryptedEnv(projectId, wrong))
                .isInstanceOf(UnauthorizedRequestException.class);

        verifyNoInteractions(projectEnvVarService);
    }

    @Test
    void returnsDecryptedMapWhenAuthorizedWithInternalToken() {
        InternalRequestGuard guard = new InternalRequestGuard("worker-secret");
        InternalProjectController controller = new InternalProjectController(projectEnvVarService, guard);
        UUID projectId = UUID.randomUUID();
        when(projectEnvVarService.getDecryptedMap(projectId)).thenReturn(Map.of("API_KEY", "plain-value"));

        MockHttpServletRequest valid = new MockHttpServletRequest();
        valid.setRemoteAddr("172.18.0.5");
        valid.addHeader(InternalRequestGuard.INTERNAL_TOKEN_HEADER, "worker-secret");

        ResponseEntity<Map<String, String>> response = controller.getDecryptedEnv(projectId, valid);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).containsEntry("API_KEY", "plain-value");
    }

    @Test
    void rejectsNonLoopbackWhenNoTokenConfigured() {
        InternalRequestGuard guard = new InternalRequestGuard("");
        InternalProjectController controller = new InternalProjectController(projectEnvVarService, guard);
        UUID projectId = UUID.randomUUID();

        MockHttpServletRequest external = new MockHttpServletRequest();
        external.setRemoteAddr("203.0.113.10");
        assertThatThrownBy(() -> controller.getDecryptedEnv(projectId, external))
                .isInstanceOf(UnauthorizedRequestException.class);

        verifyNoInteractions(projectEnvVarService);
    }
}
