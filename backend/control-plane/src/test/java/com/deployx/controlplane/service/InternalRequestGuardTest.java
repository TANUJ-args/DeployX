package com.deployx.controlplane.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.deployx.controlplane.exception.UnauthorizedRequestException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class InternalRequestGuardTest {

    @Test
    void requiresMatchingTokenWhenConfigured() {
        InternalRequestGuard guard = new InternalRequestGuard("secret-token");

        MockHttpServletRequest missing = new MockHttpServletRequest();
        missing.setRemoteAddr("127.0.0.1");
        assertThatThrownBy(() -> guard.requireAuthorized(missing))
                .isInstanceOf(UnauthorizedRequestException.class);

        MockHttpServletRequest wrong = new MockHttpServletRequest();
        wrong.setRemoteAddr("127.0.0.1");
        wrong.addHeader(InternalRequestGuard.INTERNAL_TOKEN_HEADER, "wrong");
        assertThatThrownBy(() -> guard.requireAuthorized(wrong))
                .isInstanceOf(UnauthorizedRequestException.class);

        MockHttpServletRequest valid = new MockHttpServletRequest();
        valid.setRemoteAddr("172.18.0.5");
        valid.addHeader(InternalRequestGuard.INTERNAL_TOKEN_HEADER, "secret-token");
        assertThatCode(() -> guard.requireAuthorized(valid)).doesNotThrowAnyException();
    }

    @Test
    void allowsOnlyLoopbackWhenTokenNotConfigured() {
        InternalRequestGuard guard = new InternalRequestGuard("");

        MockHttpServletRequest loopback = new MockHttpServletRequest();
        loopback.setRemoteAddr("127.0.0.1");
        assertThatCode(() -> guard.requireAuthorized(loopback)).doesNotThrowAnyException();

        MockHttpServletRequest external = new MockHttpServletRequest();
        external.setRemoteAddr("203.0.113.10");
        assertThatThrownBy(() -> guard.requireAuthorized(external))
                .isInstanceOf(UnauthorizedRequestException.class);
    }
}
