package com.deployx.controlplane.exception;

public class InvalidDeploymentStateException extends RuntimeException {

    public InvalidDeploymentStateException(String message) {
        super(message);
    }
}
