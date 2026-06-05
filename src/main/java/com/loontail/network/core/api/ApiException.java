package com.loontail.network.core.api;

/**
 * Raised when the network service returns a non-2xx response. Carries the HTTP
 * status (so the UI can react to {@link #isServiceUnavailable()}) and the service's
 * error message.
 */
public class ApiException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int statusCode;

    public ApiException(int statusCode, String message) {
        super(message);
        this.statusCode = statusCode;
    }

    public boolean isServiceUnavailable() {
        return statusCode == 503;
    }
}
