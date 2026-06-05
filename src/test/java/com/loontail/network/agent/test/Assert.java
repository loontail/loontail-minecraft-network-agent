package com.loontail.network.agent.test;

import java.util.Objects;

/** Minimal dependency-free assertions (so the suite runs with no JUnit on the classpath). */
public final class Assert {

    private Assert() {
    }

    public static void isTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    public static void isFalse(boolean condition, String message) {
        if (condition) {
            throw new AssertionError(message);
        }
    }

    public static void notNull(Object value, String message) {
        if (value == null) {
            throw new AssertionError(message + " — was null");
        }
    }

    public static void isNull(Object value, String message) {
        if (value != null) {
            throw new AssertionError(message + " — was <" + value + ">");
        }
    }

    public static void equals(Object expected, Object actual, String message) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(message + " — expected <" + expected + "> but was <" + actual + ">");
        }
    }

    public static void fail(String message) {
        throw new AssertionError(message);
    }
}
