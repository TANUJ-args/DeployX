package com.deployx.controlplane.exception;

public class SecretsCryptoException extends RuntimeException {

    public SecretsCryptoException(String message) {
        super(message);
    }

    public SecretsCryptoException(String message, Throwable cause) {
        super(message, cause);
    }
}
