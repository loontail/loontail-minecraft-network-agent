package com.loontail.network.agent.test;

/** Thrown by a test that cannot run in this environment (e.g. no local mappings). */
public final class SkipException extends RuntimeException {

    public SkipException(String reason) {
        super(reason);
    }
}
