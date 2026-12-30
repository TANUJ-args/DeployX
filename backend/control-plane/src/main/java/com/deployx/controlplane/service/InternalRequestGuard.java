package com.deployx.controlplane.service;

import com.deployx.controlplane.exception.UnauthorizedRequestException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class InternalRequestGuard {

    public static final String INTERNAL_TOKEN_HEADER = "X-Internal-Token";

    private final byte[] expectedTokenBytes;
    private final boolean tokenConfigured;

    public InternalRequestGuard(@Value("${deployx.security.internal-service-token:}") String expectedToken) {
        if (expectedToken != null && !expectedToken.isBlank()) {
            this.expectedTokenBytes = expectedToken.trim().getBytes(StandardCharsets.UTF_8);
            this.tokenConfigured = true;
        } else {
            this.expectedTokenBytes = new byte[0];
            this.tokenConfigured = false;
        }
    }

    public void requireAuthorized(HttpServletRequest request) {
        if (tokenConfigured) {
            String supplied = request.getHeader(INTERNAL_TOKEN_HEADER);
            if (supplied == null || supplied.isBlank()) {
                throw new UnauthorizedRequestException("Missing " + INTERNAL_TOKEN_HEADER + " header");
            }
            byte[] suppliedBytes = supplied.trim().getBytes(StandardCharsets.UTF_8);
            if (!MessageDigest.isEqual(expectedTokenBytes, suppliedBytes)) {
                throw new UnauthorizedRequestException("Invalid " + INTERNAL_TOKEN_HEADER + " header");
            }
            return;
        }

        if (!isLoopback(request.getRemoteAddr())) {
            throw new UnauthorizedRequestException(
                    "Internal endpoint requires " + INTERNAL_TOKEN_HEADER + " or loopback access");
        }
    }

    private boolean isLoopback(String remoteAddr) {
        if (remoteAddr == null || remoteAddr.isBlank()) {
            return false;
        }
        try {
            return InetAddress.getByName(remoteAddr).isLoopbackAddress();
        } catch (UnknownHostException ex) {
            return false;
        }
    }
}
