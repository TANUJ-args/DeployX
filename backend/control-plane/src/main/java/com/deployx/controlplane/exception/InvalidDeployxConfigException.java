package com.deployx.controlplane.exception;

public class InvalidDeployxConfigException extends RuntimeException {

    public InvalidDeployxConfigException(String message) {
        super(message);
    }

    public InvalidDeployxConfigException(String message, Throwable cause) {
        super(message, cause);
    }
}
