package com.uxagent.ai;

/** Test access to package-private helpers. */
public final class AiReflectorAccess {

    private AiReflectorAccess() {
    }

    public static String normalize(String s) {
        return AiReflector.normalize(s);
    }
}
