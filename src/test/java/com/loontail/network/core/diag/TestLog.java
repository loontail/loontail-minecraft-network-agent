package com.loontail.network.core.diag;

/**
 * No-op {@link Log} for core tests: the relay/signaling/presence pins assert on
 * behavior, not log output, so a silent sink keeps them offline and quiet.
 */
public final class TestLog implements Log {

    public static final TestLog NOOP = new TestLog();

    private TestLog() {
    }

    @Override
    public void info(String message) {
    }

    @Override
    public void warn(String message, Throwable error) {
    }

    @Override
    public void debug(String message) {
    }

    @Override
    public void debug(String message, Throwable error) {
    }
}
